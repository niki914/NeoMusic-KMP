package com.niki914.neomusic.lyrics.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.lyrics.core.model.ISyncedLine
import com.niki914.neomusic.lyrics.core.model.SyncedLyrics
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeAlignment
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeLine
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.model.LyricBackground
import com.niki914.neomusic.lyrics.model.LyricLine
import com.niki914.neomusic.lyrics.model.LyricSyllable
import com.niki914.neomusic.lyrics.model.Lyrics
import com.niki914.neomusic.lyrics.ui.composable.list.LyricsScrollChain
import com.niki914.neomusic.lyrics.ui.composable.list.rememberLyricsLazyListState
import com.niki914.neomusic.lyrics.ui.composable.lyrics.KaraokeLyricsView
import com.niki914.neomusic.lyrics.ui.composable.lyrics.LyricsAnchor
import com.niki914.neomusic.lyrics.ui.composable.lyrics.LyricsFade
import com.niki914.neomusic.data.PlayerUiPreferences
import com.niki914.neomusic.playback.PlaybackConnection
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration.Companion.milliseconds

private const val ColorSettleMs = 120L

private val LyricsScrollSpring =
    LyricsScrollChain.of(durationMillis = 300f, bounce = 0.3f)
        .copy(distanceFalloff = 0.15f)

@Composable
fun LyricsPanel(
    songId: Long,
    lyrics: Lyrics,
    connection: PlaybackConnection,
    seekPreviewPosition: State<Long?>,
    isSeeking: State<Boolean>,
    uiPreferences: PlayerUiPreferences,
    modifier: Modifier = Modifier,
    panelAlpha: () -> Float = { 1f },
    panelScale: () -> Float = { 1f },
    onContentReady: () -> Unit = {},
    inputEnabled: Boolean = true,
    blurEnabled: Boolean = true,
    anchor: LyricsAnchor = LyricsAnchor.Fraction(0.3f),
) {
    val listState = key(songId) { rememberLyricsLazyListState() }
    val position = rememberLyricsPosition(connection)
    val seeking by isSeeking
    val fontScale by uiPreferences.lyricsFontScale.collectAsStateWithLifecycle()
    val typeface by uiPreferences.lyricsTypeface.collectAsStateWithLifecycle()
    val waitForBackgroundVocals by uiPreferences.lyricsWaitForBackgroundVocals.collectAsStateWithLifecycle()
    val lyricsTranslationEnabled by uiPreferences.lyricsTranslationEnabled.collectAsStateWithLifecycle()
    val playbackDiscontinuity = remember(position) { { position.discontinuity } }

    val latestReady = rememberUpdatedState(onContentReady)

    val reported = remember(songId, lyrics) { booleanArrayOf(false) }
    val lyricsContentReady = remember(reported) {
        {
            if (!reported[0]) {
                reported[0] = true
                latestReady.value()
            }
        }
    }

    val currentPosition = remember(position, seekPreviewPosition) {
        {
            seekPreviewPosition.value?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
                ?: position.intValue
        }
    }
    val onLineClicked =
        remember(connection) { { line: ISyncedLine -> connection.seekTo(line.start.toLong()) } }
    val onLinePressed = remember { { _: ISyncedLine -> } }

    val textColor = Color.White

    Box(modifier = modifier) {
        val model = remember(lyrics, songId, lyricsTranslationEnabled) {
            lyrics.toSyncedLyrics(songId, includeTranslation = lyricsTranslationEnabled)
        }
        KaraokeLyricsView(
            listState = listState,
            lyrics = model,
            currentPosition = currentPosition,
            waitForBackgroundVocals = waitForBackgroundVocals,
            playbackDiscontinuity = playbackDiscontinuity,
            isSeeking = seeking,
            inputEnabled = inputEnabled,
            useBlurEffect = blurEnabled,
            onLineClicked = onLineClicked,
            onLinePressed = onLinePressed,
            textColor = textColor,
            fontScale = fontScale,
            fontFamily = typeface.fontFamily,
            anchor = anchor,
            bottomFade = LyricsFade.Fraction(0.2f),
            scrollChain = LyricsScrollSpring,
            panelAlpha = panelAlpha,
            panelScale = panelScale,
            contentReady = lyricsContentReady,
            modifier = Modifier.fillMaxSize(),
        )

    }
}

@Composable
private fun rememberSettledLyricsColor(color: ColorProducer): Color {
    var settled by remember(color) { mutableStateOf(color()) }
    LaunchedEffect(color) {
        snapshotFlow { color() }.collectLatest { value ->
            delay(ColorSettleMs.milliseconds)
            settled = value
        }
    }
    return settled
}

private fun Long.toLyricsMillis(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

private fun lineSyllables(line: LyricLine, start: Int, end: Int): List<KaraokeSyllable> =
    if (line.syllables.isEmpty()) listOf(KaraokeSyllable(line.text, start, end))
    else line.syllables.map { it.toKaraokeSyllable() }

private fun LyricSyllable.toKaraokeSyllable(): KaraokeSyllable {
    val from = startMs.toLyricsMillis()
    return KaraokeSyllable(
        content = text,
        start = from,
        end = endMs.toLyricsMillis().coerceAtLeast(from),
        phonetic = null,
    )
}

private fun LyricBackground.toAccompanimentLine(
    alignment: KaraokeAlignment,
    includeTranslation: Boolean = true,
): KaraokeLine.AccompanimentKaraokeLine {
    val from = (syllables.minOfOrNull { it.startMs } ?: startMs).toLyricsMillis()
    val to = (syllables.maxOfOrNull { it.endMs } ?: endMs)
        .toLyricsMillis().coerceAtLeast(from)
    val syllables =
        if (this.syllables.isEmpty()) listOf(KaraokeSyllable(text, from, to))
        else this.syllables.map { it.toKaraokeSyllable() }
    return KaraokeLine.AccompanimentKaraokeLine(
        syllables = syllables,
        translation = if (includeTranslation) translations.firstOrNull()?.text?.takeIf { it.isNotEmpty() } else null,
        alignment = alignment,
        start = from,
        end = to,
        phonetic = romanizations.firstOrNull()?.text?.takeIf { it.isNotEmpty() },
        hasSyllableTiming = this.syllables.isNotEmpty(),
    )
}

private fun LyricLine.toKaraokeLine(includeTranslation: Boolean = true): KaraokeLine {
    val from = startMs.toLyricsMillis()
    val to = endMs.toLyricsMillis().coerceAtLeast(from)
    val alignment = if (isDuet) KaraokeAlignment.End else KaraokeAlignment.Start
    val translation = if (includeTranslation) translations.firstOrNull()?.text?.takeIf { it.isNotEmpty() } else null
    val phonetic = romanizations.firstOrNull()?.text?.takeIf { it.isNotEmpty() }
    val syllables = lineSyllables(this, from, to)

    return if (isBackground) {
        KaraokeLine.AccompanimentKaraokeLine(
            syllables = syllables,
            translation = translation,
            alignment = alignment,
            start = from,
            end = to,
            phonetic = phonetic,
            hasSyllableTiming = this.syllables.isNotEmpty(),
        )
    } else {
        KaraokeLine.MainKaraokeLine(
            syllables = syllables,
            translation = translation,
            alignment = alignment,
            start = from,
            end = to,
            phonetic = phonetic,
            accompanimentLines = background?.let { listOf(it.toAccompanimentLine(alignment, includeTranslation)) },
            hasSyllableTiming = this.syllables.isNotEmpty(),
            primaryVocalsEnd = this.syllables.maxOfOrNull { it.endMs }?.toLyricsMillis() ?: to,
        )
    }
}

internal fun Lyrics.toSyncedLyrics(songId: Long, includeTranslation: Boolean = true): SyncedLyrics =
    SyncedLyrics(
        lines = lines.map { it.toKaraokeLine(includeTranslation) },
        title = metadata.title.orEmpty(),
        id = songId.toString(),
        language = metadata.language,
        predictiveTiming = lines.any { line ->
            line.syllables.any { it.text.isNotBlank() && it.endMs > it.startMs } ||
                line.background?.syllables.orEmpty().any { it.text.isNotBlank() && it.endMs > it.startMs }
        },
    )
