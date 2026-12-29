package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.HomeCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeteaseMemoryAndTitleTest {
    @Test
    fun memoryPlaylistTitleAndDescriptorFormatting() {
        assertEquals(
            "八月歌单",
            NeteasePlaylistTitle.display("2026年 | 八月歌单", creator = "云村听歌足迹", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "七月歌单",
            NeteasePlaylistTitle.display("2026年|七月歌单", creator = "云村听歌足迹", category = null),
        )
        assertEquals(
            "六月歌单",
            NeteasePlaylistTitle.display("2026年｜六月歌单", creator = "云村听歌足迹", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "2024年度报告歌单",
            NeteasePlaylistTitle.display("2024年度报告歌单", creator = "云村听歌足迹", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "私人雷达",
            NeteasePlaylistTitle.display("私人雷达 | 根据你的红心歌曲每日更新", creator = "云音乐私人雷达", category = HomeCategory.RADAR_PLAYLISTS),
        )
    }

    @Test
    fun artistPlaylistTitleStripsListeningDotPrefixAndNormalizesBrandText() {
        assertEquals(
            "ヰ世界情緒热门精选",
            NeteasePlaylistTitle.display("听·ヰ世界情緒热门精选", creator = "", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "初音ミク的百变曲风",
            NeteasePlaylistTitle.display("听・初音ミク的百变曲风", creator = "云音乐官方歌单", category = null),
        )
        assertEquals(
            "周杰伦",
            NeteasePlaylistTitle.display("听 · 周杰伦 | 华语流行代表作", creator = "网易云音乐", category = null),
        )
        assertEquals(
            "陈奕迅",
            NeteasePlaylistTitle.display("华语流行代表作 | 听·陈奕迅", creator = "网易云音乐", category = null),
        )
        assertEquals(
            "听海的声音",
            NeteasePlaylistTitle.display("听海的声音", creator = "云音乐官方歌单", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertFalse(NeteasePlaylistTitle.hasListeningDotPrefix("听海的声音"))
        assertTrue(NeteasePlaylistTitle.hasListeningDotPrefix("聽·经典"))

        assertEquals("NeoMusic 艺人精选", NeteaseBrandText.display("云音乐艺人精选"))
        assertEquals("NeoMusic 官方歌单", NeteaseBrandText.display("云音乐官方歌单"))
        assertEquals("NeoMusic VIP", NeteaseBrandText.display("云音乐VIP"))
        assertEquals(
            "NeoMusic 热歌榜",
            NeteasePlaylistTitle.display("云音乐热歌榜", creator = "云音乐官方歌单", category = HomeCategory.CHARTS),
        )
        assertEquals("NeoMusic", NeteaseBrandText.display("网易云音乐"))
        assertEquals("NeoMusic 热歌榜", NeteaseBrandText.display("网易云音乐热歌榜"))
        assertEquals("NeoMusic 私人定制", NeteaseBrandText.display("网易云音乐私人定制"))

        val monthly = NeteaseMemoryPlaylist.parseDescriptor(
            rawTitle = "2026年 | 八月歌单",
            creator = "云村听歌足迹",
            description = "8月听歌5时12分，基于你的月度听歌数据生成专属歌单",
            artistsFallback = listOf("nerdneko", "ヰ世界情緒", "V.A."),
        )
        assertEquals("八月歌单", monthly?.title)
        assertEquals(2026, monthly?.year)
        assertEquals(8, monthly?.month)
        assertEquals("08", monthly?.primaryBadge)
        assertEquals("Aug", monthly?.monthAbbreviation)
        assertEquals("2026年 · 云村听歌足迹", monthly?.byline)
        assertEquals("8月听歌5时12分", monthly?.updateCaption)
        assertEquals("nerdneko、ヰ世界情緒、V.A.", monthly?.artistsText)

        val withFrequency = NeteaseMemoryPlaylist.parseDescriptor(
            rawTitle = "2026年 | 八月歌单",
            creator = "云村听歌足迹",
            description = "8月听歌5时12分，基于你的月度听歌数据生成专属歌单",
            updateFrequency = "每月3号更新",
        )
        assertEquals("8月听歌5时12分 · 每月3号更新", withFrequency?.updateCaption)

        val historical = NeteaseMemoryPlaylist.parseDescriptor(
            rawTitle = "2025年 | 八月歌单",
            creator = "云村听歌足迹",
        )
        assertEquals("2025年8月听歌足迹", historical?.updateCaption)

        val annual = NeteaseMemoryPlaylist.parseDescriptor(
            rawTitle = "2024年度报告歌单",
            creator = "云村听歌足迹",
            artistsFallback = listOf("ヰ世界情緒", "ユリイ・カノン", "Wonder-K"),
        )
        assertEquals("2024年度报告歌单", annual?.title)
        assertEquals(true, annual?.isAnnual)
        assertEquals("2024", annual?.primaryBadge)
        assertEquals("云村听歌足迹", annual?.byline)
        assertEquals("2024年度听歌足迹", annual?.updateCaption)
    }

    @Test
    fun extractYearAndMonthRespectBoundaries() {
        assertEquals(2025, NeteaseMemoryPlaylist.extractYear("2025回忆"))
        assertNull(NeteaseMemoryPlaylist.extractYear("12025"))
        assertEquals(2024, NeteaseMemoryPlaylist.extractYear("24年歌单"))
        assertNull(NeteaseMemoryPlaylist.extractYear("近24年经典"))
        assertNull(NeteaseMemoryPlaylist.extractYear("20年代老歌"))

        assertEquals(12, NeteaseMemoryPlaylist.extractMonth("十二月精选"))
        assertEquals(9, NeteaseMemoryPlaylist.extractMonth("9 月听歌"))
        assertEquals(3, NeteaseMemoryPlaylist.extractMonth("2026-03"))
        assertNull(NeteaseMemoryPlaylist.extractMonth("https://example.com/oct/cover.jpg"))
        assertNull(NeteaseMemoryPlaylist.extractMonth("you may like this"))
        assertEquals(5, NeteaseMemoryPlaylist.extractMonth("May 2026"))
        assertEquals(5, NeteaseMemoryPlaylist.extractMonth("May"))
        assertNull(NeteaseMemoryPlaylist.extractMonth("August", allowEnglish = false))
    }
}
