package com.niki914.neomusic.mapper

import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.LyricLine as DomainLyricLine
import com.niki914.neomusic.domain.model.LyricWord
import com.niki914.neomusic.lyrics.model.Lyrics
import com.niki914.neomusic.lyrics.model.LyricsSource
import com.niki914.neomusic.lyrics.model.SyncLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsModelMappersTest {

    @Test
    fun syllableTimedDocumentMapsToSyllableSync() {
        val document = LyricDocument(
            lines = listOf(
                DomainLyricLine(
                    id = 0,
                    timeSeconds = 1.0,
                    text = "Hello world",
                    translation = " 你好世界 ",
                    words = listOf(
                        LyricWord("Hello", 1.0, 1.4),
                        LyricWord(" world", 1.4, 2.0),
                    ),
                ),
                DomainLyricLine(
                    id = 1,
                    timeSeconds = 3.0,
                    text = "Second line",
                    words = listOf(LyricWord("Second", 3.0, 3.5)),
                ),
            ),
            source = "amll-ttml-db",
        )

        val lyrics = document.toCirroLyrics()

        assertEquals(LyricsSource.AMLL_TTML_DB, lyrics.source)
        assertEquals(SyncLevel.SYLLABLE, lyrics.syncLevel)
        assertEquals(2, lyrics.lines.size)
        val first = lyrics.lines[0]
        assertEquals(1_000L, first.startMs)
        assertEquals(3_000L, first.endMs)
        assertEquals("Hello world", first.text)
        assertEquals(listOf("Hello", " world"), first.syllables.map { it.text })
        assertEquals(1_000L, first.syllables[0].startMs)
        assertEquals(1_400L, first.syllables[0].endMs)
        assertEquals(listOf("你好世界"), first.translations.map { it.text })
        assertTrue(first.romanizations.isEmpty())
        assertEquals(Lyrics.MAX_TIMESTAMP_MS, lyrics.lines.last().endMs)
    }

    @Test
    fun syllableExtensionIsCappedBeforeNextLineStart() {
        val document = LyricDocument(
            lines = listOf(
                DomainLyricLine(
                    id = 0,
                    timeSeconds = 1.0,
                    text = "First",
                    words = listOf(LyricWord("First", 1.0, 5.0)),
                ),
                DomainLyricLine(id = 1, timeSeconds = 3.0, text = "Second"),
            ),
        )

        val lyrics = document.toCirroLyrics()

        assertEquals(3_000L, lyrics.lines[1].startMs)
        assertTrue(lyrics.lines[0].endMs <= lyrics.lines[1].startMs)
        assertEquals(3_000L, lyrics.lines[0].endMs)
        assertEquals(Lyrics.MAX_TIMESTAMP_MS, lyrics.lines[1].endMs)
    }

    @Test
    fun lineTimedDocumentMapsToLineSync() {
        val document = LyricDocument(
            lines = listOf(
                DomainLyricLine(id = 0, timeSeconds = 0.5, text = "  First  "),
                DomainLyricLine(id = 1, timeSeconds = 2.25, text = "Second", translation = "第二"),
            ),
            source = "netease",
        )

        val lyrics = document.toCirroLyrics()

        assertEquals(LyricsSource.NETEASE, lyrics.source)
        assertEquals(SyncLevel.LINE, lyrics.syncLevel)
        assertEquals("First", lyrics.lines[0].text)
        assertEquals(500L, lyrics.lines[0].startMs)
        assertEquals(2_250L, lyrics.lines[0].endMs)
        assertEquals(listOf("第二"), lyrics.lines[1].translations.map { it.text })
        assertEquals(Lyrics.MAX_TIMESTAMP_MS, lyrics.lines[1].endMs)
    }

    @Test
    fun defaultSourceIsUsedWhenDocumentSourceIsNotAmll() {
        val document = LyricDocument(
            lines = listOf(DomainLyricLine(id = 0, timeSeconds = 1.0, text = "Line")),
            source = "netease-yrc",
        )

        assertEquals(
            LyricsSource.NETEASE,
            document.toCirroLyrics().source,
        )
        assertEquals(
            LyricsSource.AMLL_TTML_DB,
            document.toCirroLyrics(LyricsSource.AMLL_TTML_DB).source,
        )
    }

    @Test
    fun plainTextOnlyDocumentFallsBackToPlainLines() {
        val document = LyricDocument(
            lines = emptyList(),
            plainText = "First plain\n\n  Second plain  \n",
            source = "netease",
        )

        val lyrics = document.toCirroLyrics()

        assertEquals(SyncLevel.PLAIN, lyrics.syncLevel)
        assertEquals(listOf("First plain", "Second plain"), lyrics.lines.map { it.text })
        assertTrue(lyrics.lines.all { it.endMs == Lyrics.MAX_TIMESTAMP_MS })
    }

    @Test
    fun blankTimedLinesAreDropped() {
        val document = LyricDocument(
            lines = listOf(
                DomainLyricLine(id = 0, timeSeconds = 1.0, text = "Kept"),
                DomainLyricLine(id = 1, timeSeconds = 2.0, text = "  ", translation = " "),
                DomainLyricLine(id = 2, timeSeconds = 4.0, text = "Next"),
            ),
        )

        val lyrics = document.toCirroLyrics()

        assertEquals(listOf("Kept", "Next"), lyrics.lines.map { it.text })
        assertEquals(4_000L, lyrics.lines[0].endMs)
    }

    @Test
    fun emptyDocumentProducesNoLines() {
        val lyrics = LyricDocument().toCirroLyrics()

        assertTrue(lyrics.lines.isEmpty())
        assertEquals(SyncLevel.PLAIN, lyrics.syncLevel)
        assertEquals(LyricsSource.NETEASE, lyrics.source)
    }
}
