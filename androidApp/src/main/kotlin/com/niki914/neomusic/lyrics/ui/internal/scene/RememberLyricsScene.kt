package com.niki914.neomusic.lyrics.ui.internal.scene

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import com.niki914.neomusic.lyrics.ui.internal.rendering.LocalLyricsRenderCache
import com.niki914.neomusic.lyrics.ui.internal.rendering.LyricsRenderCache
import com.niki914.neomusic.lyrics.ui.internal.rendering.LyricsRenderResources
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
internal fun rememberLyricsScene(
    request: LyricsLayoutRequest,
    color: Color,
    currentPosition: () -> Int,
    preparedLyrics: PreparedLyrics? = null,
    waitForBackgroundVocals: Boolean = false,
    playbackDiscontinuity: () -> Long = { 0L },
    isSeeking: Boolean = false,
): LyricsScene? {
    val position by rememberUpdatedState(currentPosition)
    val revision by rememberUpdatedState(playbackDiscontinuity)
    val waiting by rememberUpdatedState(waitForBackgroundVocals)
    val seeking by rememberUpdatedState(isSeeking)
    val layoutState = remember(request, preparedLyrics) { mutableStateOf<LyricsSession?>(null) }
    LaunchedEffect(layoutState) {
        while (isActive) {
            val prepared = preparedLyrics ?: request.prepareAsync()
            val session = withContext(Dispatchers.Default) {
                LyricsSession(request.lyrics, prepared)
            }
            layoutState.value = session

            if (preparedLyrics != null) return@LaunchedEffect
            snapshotFlow { session.lyrics.hasStaleFonts() }.first { it }
        }
    }
    val session = layoutState.value ?: return null
    val prepared = session.lyrics
    val timeline = session.timeline
    val items = session.items
    LaunchedEffect(timeline) {
        var previousRevision = revision()
        snapshotFlow { Triple(position(), revision(), waiting) to seeking }.collect { (tick, preview) ->
            timeline.update(tick.first, preview || tick.second != previousRevision, tick.third)
            previousRevision = tick.second
        }
    }
    val sceneState = remember(prepared, timeline) {
        mutableStateOf<LyricsScene?>(null)
    }

    val renderCache = LocalLyricsRenderCache.current

    LaunchedEffect(sceneState, color, request.density, request.direction, renderCache) {
        timeline.update(position(), waitForBackgroundVocals = waiting)
        val anchorIndex = timeline.focus.value.followIndex
        val key = LyricsRenderCache.Key(prepared, color, request.density, request.direction)
        val resources = withContext(Dispatchers.Default) {
            renderCache?.getOrCreate(key) {
                LyricsRenderResources(prepared, color, request.density, request.direction)
            } ?: LyricsRenderResources(prepared, color, request.density, request.direction)
        }
        resources.prewarmWindowAsync(prepared.lines, anchorIndex)
        sceneState.value = LyricsScene(prepared, timeline, resources, items)
    }
    return sceneState.value
}
