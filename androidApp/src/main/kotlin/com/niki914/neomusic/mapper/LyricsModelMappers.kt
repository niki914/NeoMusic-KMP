package com.niki914.neomusic.mapper

import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.LyricLine as DomainLyricLine
import com.niki914.neomusic.lyrics.model.LyricLine
import com.niki914.neomusic.lyrics.model.LyricSyllable
import com.niki914.neomusic.lyrics.model.LyricTranslatedText
import com.niki914.neomusic.lyrics.model.Lyrics
import com.niki914.neomusic.lyrics.model.LyricsSource
import com.niki914.neomusic.lyrics.model.SyncLevel
import kotlin.math.roundToLong

fun LyricDocument.toCirroLyrics(
    defaultSource: LyricsSource = LyricsSource.NETEASE,
): Lyrics {
    val source = if (this.source.contains("amll", ignoreCase = true)) {
        LyricsSource.AMLL_TTML_DB
    } else {
        defaultSource
    }
    val timedLines = lines.filter {
        it.text.isNotBlank() || it.translation.isNotBlank()
    }
    if (timedLines.isEmpty()) {
        val plainLines = plainText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map {
                LyricLine(
                    startMs = 0L,
                    endMs = Lyrics.MAX_TIMESTAMP_MS,
                    text = it,
                )
            }
            .toList()
        return Lyrics(
            source = source,
            lines = plainLines,
            syncLevel = SyncLevel.PLAIN,
        )
    }

    val mapped = timedLines.mapIndexed { index, line ->
        val startMs = line.startMs()
        val nextStartMs = timedLines.getOrNull(index + 1)?.startMs()
        val syllables = line.words.map { word ->
            val wordStartMs = word.startSeconds.toMs()
            LyricSyllable(
                text = word.text,
                startMs = wordStartMs,
                endMs = word.endSeconds.toMs().coerceAtLeast(wordStartMs),
            )
        }
        val lastSyllableEndMs = syllables.maxOfOrNull { it.endMs }
        val candidateEndMs = nextStartMs ?: Lyrics.MAX_TIMESTAMP_MS
        val extendedEndMs = maxOf(candidateEndMs, lastSyllableEndMs ?: candidateEndMs)
        val endMs = if (nextStartMs != null) {
            extendedEndMs.coerceAtMost(nextStartMs).coerceAtLeast(startMs)
        } else {
            extendedEndMs.coerceAtLeast(startMs)
        }
        LyricLine(
            startMs = startMs,
            endMs = endMs,
            text = line.text.trim(),
            syllables = syllables,
            translations = listOfNotNull(
                line.translation.trim().takeIf { it.isNotEmpty() }?.let {
                    LyricTranslatedText(it)
                },
            ),
            romanizations = emptyList(),
        )
    }
    val syncLevel = when {
        mapped.any { it.syllables.isNotEmpty() } -> SyncLevel.SYLLABLE
        else -> SyncLevel.LINE
    }
    return Lyrics(
        source = source,
        lines = mapped,
        syncLevel = syncLevel,
    )
}

private fun DomainLyricLine.startMs(): Long = timeSeconds.toMs()

private fun Double.toMs(): Long = (this * 1000.0).roundToLong().coerceAtLeast(0L)
