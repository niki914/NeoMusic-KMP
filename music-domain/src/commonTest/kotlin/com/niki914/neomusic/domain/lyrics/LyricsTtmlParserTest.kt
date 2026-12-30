package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.LyricWord
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LyricsTtmlParserTest {
    private fun assertApprox(expected: Double, actual: Double, tolerance: Double = 0.001) {
        assertTrue(abs(expected - actual) <= tolerance, "Expected $expected +- $tolerance, got $actual")
    }

    @Test
    fun parsesWordTimingsSpacesTranslationsAndSkipsBackgroundVocals() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" itunes:timing="Word">
              <body dur="0:30.000">
                <div begin="1.000" end="25.000">
                  <p begin="00:01.000" end="00:02.500" itunes:key="L1">
                    <span begin="00:01.000" end="00:01.500">Come</span> <span begin="00:01.500" end="00:02.500">on</span><span ttm:role="x-bg" begin="00:01.600" end="00:02.400"><span begin="00:01.600" end="00:02.400">(yeah)</span></span><span ttm:role="x-roman">kam on</span><span ttm:role="x-translation" xml:lang="en">Let's go</span><span ttm:role="x-translation" xml:lang="zh-CN">来吧</span>
                  </p>
                  <p begin="8.500" end="10.200" itunes:key="L2">
                    <span begin="8.500" end="9.100">春</span><span begin="9.050" end="10.200">风</span>
                  </p>
                  <p begin="11.000" end="12.500" itunes:key="L3" xmlns:tts="http://www.w3.org/ns/ttml#styling">
                    <span begin="11.000" end="12.500"><span tts:ruby="base">桜</span><span tts:ruby="text">さくら</span></span>
                  </p>
                  <p begin="12.000" end="13.000" ttm:role="x-bg"><span begin="12.000" end="13.000">(bg)</span></p>
                </div>
              </body>
            </tt>
        """.trimIndent()
        val doc = LyricsTtmlParser.parse(ttml)
        assertTrue(doc.hasWordTimings)
        assertEquals("AMLL 逐词库", doc.source)
        assertEquals(4, doc.lines.size)
        assertEquals("Come on", doc.lines[0].text)
        assertEquals("来吧", doc.lines[0].translation)
        assertEquals(
            listOf(
                LyricWord("Come", 1.0, 1.5),
                LyricWord(" on", 1.5, 2.5),
            ),
            doc.lines[0].words,
        )
        assertEquals("", doc.lines[1].text)
        assertApprox(2.5, doc.lines[1].timeSeconds)
        assertEquals("春风", doc.lines[2].text)
        assertEquals(2, doc.lines[2].words.size)
        assertEquals(LyricWord("春", 8.5, 9.05), doc.lines[2].words[0])
        assertEquals(LyricWord("风", 9.05, 10.2), doc.lines[2].words[1])
        assertEquals("桜", doc.lines[3].text)
        assertEquals(listOf(LyricWord("桜", 11.0, 12.5)), doc.lines[3].words)
    }

    @Test
    fun degradesInvertedWordLineToLineTimedWithoutDroppingText() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="Word">
              <body>
                <div>
                  <p begin="00:01.000" end="00:02.000">
                    <span begin="00:01.000" end="00:01.500">春</span><span begin="00:01.500" end="00:02.000">风</span>
                    <span ttm:role="x-translation" xml:lang="zh-CN">第一句</span>
                  </p>
                  <p begin="00:03.000" end="00:04.500">
                    <span begin="00:03.800" end="00:04.100">吹</span><span begin="00:03.100" end="00:04.500">又生</span>
                    <span ttm:role="x-translation" xml:lang="zh-CN">倒挂行仍保留</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()
        val doc = LyricsTtmlParser.parse(ttml)
        assertTrue(doc.hasWordTimings)
        assertEquals(2, doc.lines.size)
        assertEquals("春风", doc.lines[0].text)
        assertEquals(2, doc.lines[0].words.size)
        assertEquals("吹又生", doc.lines[1].text)
        assertEquals("倒挂行仍保留", doc.lines[1].translation)
        assertApprox(3.0, doc.lines[1].timeSeconds)
        assertEquals(emptyList(), doc.lines[1].words)
    }

    @Test
    fun supportsHeadTranslationsEntitiesCdataAndRejectsMalformedXml() {
        val ttml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- sample comment -->
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head>
                <metadata>
                  <translations>
                    <translation xml:lang="en"><text for="L1">Sun &amp; Moon</text></translation>
                    <translation xml:lang="zh-Hant"><text for="L1">日與月</text></translation>
                    <translation xml:lang="zh-CN"><text for="L1">日与月</text></translation>
                  </translations>
                </metadata>
              </head>
              <body><div>
                <p begin="1500ms" end="3s" itunes:key="L1">
                  <span begin="1500ms" end="2000ms"><![CDATA[A & B]]></span> <span begin="2s" end="3s">&#x1F3B5; &apos;ok&apos;</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val result = LyricsTtmlParser.parseResult(ttml)
        assertTrue(result.isValidTtml)
        assertEquals(1, result.document.lines.size)
        assertEquals("A & B 🎵 'ok'", result.document.lines[0].text)
        assertEquals("日与月", result.document.lines[0].translation)

        assertFalse(LyricsTtmlParser.parseResult("").isValidTtml)
        assertFalse(LyricsTtmlParser.parseResult("<html><body>Login Required</body></html>").isValidTtml)
        assertFalse(LyricsTtmlParser.parseResult("<tt><body><p begin=\"1s\">unclosed").isValidTtml)
        assertFalse(LyricsTtmlParser.parseResult("<tt><body></p></body></tt>").isValidTtml)
    }
}
