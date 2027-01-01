package com.niki914.neomusic.lyrics.ui.internal.rendering

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import com.niki914.neomusic.lyrics.ui.composable.list.LyricsLazyListState
import com.niki914.neomusic.lyrics.ui.internal.diagnostics.traceLyrics
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

@Composable
internal fun LyricsTexturePrefetch(
    lines: List<PreparedLine?>,
    resources: LyricsRenderResources,
    state: LyricsLazyListState,
    focusedItem: () -> Int,
) {
    val focus by rememberUpdatedState(focusedItem)
    LaunchedEffect(lines, resources, state) {
        val requested = mutableSetOf<ImageBitmap>()
        snapshotFlow {
                if (state.isManualScrolling) state.firstVisibleItemIndex
                else maxOf(state.firstVisibleItemIndex, focus())
            }
            .collectLatest { anchor ->
                if (lines.isEmpty()) return@collectLatest
                val from = (anchor - 2).coerceAtLeast(0)
                val to = (anchor + 8).coerceAtMost(lines.lastIndex)
                val windowLines = buildList {
                    for (index in from..to) {
                        lines[index]?.let(::add)
                    }
                }
                val builtCount = withContext(Dispatchers.Default) {
                    var count = 0
                    for (line in windowLines) {
                        count += resources.ensureLineTree(line)
                    }
                    count
                }
                if (builtCount > 0) {
                    resources.notifyRastersUpdated()
                }
                val pages = linkedSetOf<ImageBitmap>()
                fun add(line: PreparedLine) {
                    line.before.forEach(::add)
                    resources.peekRaster(line)?.rows?.forEach { pages.addAll(it.pages) }
                    line.after.forEach(::add)
                }
                for (line in windowLines) add(line)
                requested.retainAll(pages)
                for (page in pages) if (page !in requested) {
                    withFrameNanos {}
                    traceLyrics("Lyrics.prefetchTexture") { page.prepareToDraw() }
                    requested.add(page)
                }
            }
    }
}
