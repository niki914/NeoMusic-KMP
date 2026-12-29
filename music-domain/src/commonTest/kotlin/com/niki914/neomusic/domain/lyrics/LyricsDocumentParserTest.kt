package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.LyricWord
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LyricsDocumentParserTest {
    private fun assertApprox(expected: Double, actual: Double, tolerance: Double = 0.001) {
        assertTrue(abs(expected - actual) <= tolerance, "Expected $expected +- $tolerance, got $actual")
    }

    @Test
    fun yrcThroughDownloadAndPlayer() {
        val original = "[00:01.00]春风\n[00:02.00]无时间"
        val yrc = "[1010,950](1010,210,0)春(1500,460,0)风"
        val tagged = LyricsDocumentParser.augment(original, yrc)
        val saved = LyricsDocumentParser.storedText(tagged, "[00:01.00]Wind")
        val document = LyricsDocumentParser.decodeStored(saved)
        val lines = document.lines
        assertEquals(2, lines.size)
        val first = lines[0]
        assertEquals(1.0, first.timeSeconds)
        assertEquals("春风", first.text)
        assertEquals("Wind", first.translation)
        assertEquals(
            listOf(
                LyricWord("春", 1.01, 1.22),
                LyricWord("风", 1.5, 1.96),
            ),
            first.words,
        )
        assertEquals(emptyList(), lines[1].words)
    }

    @Test
    fun enhancedLrcOffsetAndInvalidTiming() {
        val doc = LyricsDocumentParser.decodeStored(
            """
            [offset:100]
            [00:01]<00:01>慢<00:01.50>走<00:02>
            [00:03]<00:03>反<00:02>向<00:04>
            """.trimIndent(),
        )
        assertApprox(0.9, doc.lines.first().words.first().startSeconds)
        assertApprox(1.9, doc.lines.first().words.last().endSeconds)
        assertEquals("反向", doc.lines.last().text)
        assertEquals(emptyList(), doc.lines.last().words)
    }

    @Test
    fun yrcRepairsOverlapsZeroDurationAndPunctuationDifferences() {
        val original = """
            [00:01.00]春风，吹
            [00:03.20]I'm fine!
            [00:06.00]坏掉的行
        """.trimIndent()
        val yrc = """
            [1000,1000](1000,300,0)春(1200,300,0)风(1500,0,0)，(1550,0,0)吹(1950,0,0)
            [4000,900](4000,400,0)I’m (4400,500,0)fine
            [6000,900](6500,200,0)坏(6100,200,0)掉的行
        """.trimIndent()
        val tagged = LyricsDocumentParser.augment(original, yrc)
        val doc = LyricsDocumentParser.parse(tagged)
        assertEquals(3, doc.lines.size)

        val line1 = doc.lines[0]
        assertEquals("春风，吹", line1.text)
        assertEquals(line1.text, line1.words.joinToString("") { it.text })
        assertEquals(3, line1.words.size)
        assertEquals(LyricWord("春", 1.0, 1.2), line1.words[0])
        assertEquals(LyricWord("风，", 1.2, 1.5), line1.words[1])
        assertEquals("吹", line1.words[2].text)
        assertApprox(1.55, line1.words[2].startSeconds)
        assertTrue(line1.words[2].endSeconds > line1.words[2].startSeconds)
        assertTrue(line1.words[2].endSeconds <= 1.95)

        val line2 = doc.lines[1]
        assertEquals("I'm fine!", line2.text)
        assertEquals(line2.text, line2.words.joinToString("") { it.text })
        assertEquals(
            listOf(
                LyricWord("I'm", 4.0, 4.4),
                LyricWord(" fine!", 4.4, 4.9),
            ),
            line2.words,
        )

        val line3 = doc.lines[2]
        assertEquals("坏掉的行", line3.text)
        assertEquals(emptyList(), line3.words)
    }

    @Test
    fun yrcFallsBackToStandaloneStreamWhenLrcIsCompressedOrSplitDifferently() {
        val original = """
            [01:53.21][00:17.23]泪 有点咸 有点甜 你的胸膛吻着我的侧脸
            [02:01.16][00:25.12]回头看踏过的雪 慢慢融化成草原
        """.trimIndent()
        val yrc = """
            [17210,2897](17210,130,0)泪(17340,635,0)有(17975,245,0)点(18220,375,0)咸(18595,380,0)有(18975,255,0)点(19230,877,0)甜
            [20710,1010](20710,250,0)你(20960,125,0)的(21085,380,0)胸(21465,255,0)膛
            [21720,2765](21720,260,0)吻(21980,130,0)着(22240,490,0)我(22730,255,0)的(22985,630,0)侧(23615,870,0)脸
            [25210,3270](25210,500,0)回(25710,260,0)头(25970,260,0)看(26230,500,0)踏(26730,255,0)过(26985,500,0)的(27485,995,0)雪
        """.trimIndent()
        val tagged = LyricsDocumentParser.augment(original, yrc)
        val doc = LyricsDocumentParser.parse(tagged)
        assertTrue(doc.hasWordTimings)
        assertEquals(listOf("泪有点咸有点甜", "你的胸膛", "吻着我的侧脸", "回头看踏过的雪"), doc.lines.map { it.text })
        assertEquals(LyricWord("泪", 17.21, 17.34), doc.lines.first().words.first())
        assertEquals(LyricWord("雪", 27.485, 28.48), doc.lines.last().words.last())
    }

    @Test
    fun enhancedLrcSupportsImplicitOpeningAndOpenFinalWord() {
        val doc = LyricsDocumentParser.parse(
            """
            [00:01.00]春<00:01.50>风<00:02.00>
            [00:02.50]<00:02.50>慢<00:02.85>走
            [00:03.00]<00:03.00>吹
            """.trimIndent(),
        )
        assertEquals(3, doc.lines.size)
        assertEquals(
            listOf(
                LyricWord("春", 1.0, 1.5),
                LyricWord("风", 1.5, 2.0),
            ),
            doc.lines[0].words,
        )
        assertEquals(2, doc.lines[1].words.size)
        assertEquals(LyricWord("慢", 2.5, 2.85), doc.lines[1].words[0])
        assertEquals("走", doc.lines[1].words[1].text)
        assertApprox(2.85, doc.lines[1].words[1].startSeconds)
        assertApprox(3.0, doc.lines[1].words[1].endSeconds)
        assertEquals(1, doc.lines[2].words.size)
        assertApprox(3.0, doc.lines[2].words[0].startSeconds)
        assertTrue(doc.lines[2].words[0].endSeconds > 3.0)
    }

    @Test
    fun plainTextLyricsPreservesStanzaBreaksAndCredits() {
        val raw = "[ar:浜田省吾]\n\n夕日のひと滴\n作詞・作曲: 浜田省吾・中嶋ユキノ\n\n\n飛べる気がした 両手ひろげ 屋上の上 青空の下 遠く\n今日は昨日より少し楽だな 息をするのが\n\n創作者: Shogo Hamada、Yukino Nakajima\n"
        val doc = LyricsDocumentParser.decodeStored(raw)
        assertTrue(doc.lines.isEmpty())
        assertEquals(
            "夕日のひと滴\n作詞・作曲: 浜田省吾・中嶋ユキノ\n\n飛べる気がした 両手ひろげ 屋上の上 青空の下 遠く\n今日は昨日より少し楽だな 息をするのが\n\n創作者: Shogo Hamada、Yukino Nakajima",
            doc.plainText,
        )
        assertTrue(LyricsDocumentParser.decodeStored("\n  \n[ti:Title]\n").isEmpty)
    }

    @Test
    fun plainTextFlattensNeteaseJsonCreditsWithoutTimestamp() {
        val raw = """
            {"c":[{"tx":"作词: "},{"tx":"Rockflos123","li":"http://p1.music.126.net/example.jpg","or":"orpheus://nm/artist/home?id=53284123&type=artist"}]}
            {"c":[{"tx":"作曲: "},{"tx":"Rockflos123"}]}
            {"t":0,"c":[{"tx":"带时间戳的元数据"}]}
            {"c":[]}
            潮濕的四季
            賭博的音響
        """.trimIndent()
        val doc = LyricsDocumentParser.decodeStored(raw)
        assertTrue(doc.lines.isEmpty())
        assertEquals("作词: Rockflos123\n作曲: Rockflos123\n潮濕的四季\n賭博的音響", doc.plainText)
    }

    @Test
    fun lyricsTimestampParsesColonCentisecondsAndExplicitHours() {
        val lrc = """
            [00:01:25]Intro
            [01:02:45]Verse
            [01:05:75]Chorus
            [02:15:30]Bridge
            [01:02:125]Millis
            [01:03,45]CommaMinute
            [01:02:03.45]HourDot
            [01:02:04,45]HourComma
            [01:02:05:45]HourColon
        """.trimIndent()
        val doc = LyricsDocumentParser.parse(lrc)
        val byText = doc.lines.associate { it.text to it.timeSeconds }
        assertApprox(1.25, byText["Intro"] ?: -1.0)
        assertApprox(62.125, byText["Millis"] ?: -1.0)
        assertApprox(62.45, byText["Verse"] ?: -1.0)
        assertApprox(63.45, byText["CommaMinute"] ?: -1.0)
        assertApprox(65.75, byText["Chorus"] ?: -1.0)
        assertApprox(135.30, byText["Bridge"] ?: -1.0)
        assertApprox(3723.45, byText["HourDot"] ?: -1.0)
        assertApprox(3724.45, byText["HourComma"] ?: -1.0)
        assertApprox(3725.45, byText["HourColon"] ?: -1.0)
        assertEquals(
            listOf("Intro", "Millis", "Verse", "CommaMinute", "Chorus", "Bridge", "HourDot", "HourComma", "HourColon"),
            doc.lines.map { it.text },
        )
    }

    @Test
    fun stackedAndInterleavedTranslationsDecodeCleanly() {
        val stacked = """
            [00:01.00]Hello
            [00:02.00]World
            [00:01.00]你好
            [00:02.00]世界
        """.trimIndent()
        val stackedDoc = LyricsDocumentParser.decodeStored(stacked)
        assertEquals(listOf("Hello", "World"), stackedDoc.lines.map { it.text })
        assertEquals(listOf("你好", "世界"), stackedDoc.lines.map { it.translation })

        val interleaved = """
            [00:01.00]Hello
            [00:01.00]你好
            [00:02.00]World
            [00:02.00]世界
        """.trimIndent()
        val interleavedDoc = LyricsDocumentParser.decodeStored(interleaved)
        assertEquals(listOf("Hello", "World"), interleavedDoc.lines.map { it.text })
        assertEquals(listOf("你好", "世界"), interleavedDoc.lines.map { it.translation })
    }
}
