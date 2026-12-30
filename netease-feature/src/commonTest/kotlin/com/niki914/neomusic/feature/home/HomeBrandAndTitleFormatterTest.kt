package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HomeBrandAndTitleFormatterTest {
    @Test
    fun brandTextNormalizationMatchesUpstream() {
        assertEquals("NeoMusic 艺人精选", HomeBrandText.normalize("云音乐艺人精选"))
        assertEquals("NeoMusic 官方歌单", HomeBrandText.normalize("云音乐官方歌单"))
        assertEquals("NeoMusic VIP", HomeBrandText.normalize("云音乐VIP"))
        assertEquals("NeoMusic", HomeBrandText.normalize("网易云音乐"))
        assertEquals("NeoMusic 热歌榜", HomeBrandText.normalize("网易云音乐热歌榜"))
        assertEquals("ABC NeoMusic 123", HomeBrandText.normalize("ABC云音乐123"))
        assertEquals("纯文本标题", HomeBrandText.normalize("纯文本标题"))
    }

    @Test
    fun memoryPlaylistTitleAndDescriptorFormatting() {
        assertEquals(
            "八月歌单",
            HomePlaylistTitle.display("2026年 | 八月歌单", creator = "云村听歌足迹", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "七月歌单",
            HomePlaylistTitle.display("2026年|七月歌单", creator = "云村听歌足迹", category = null),
        )
        assertEquals(
            "六月歌单",
            HomePlaylistTitle.display("2026年｜六月歌单", creator = "云村听歌足迹", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "2024年度报告歌单",
            HomePlaylistTitle.display("2024年度报告歌单", creator = "云村听歌足迹", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "私人雷达",
            HomePlaylistTitle.display(
                "私人雷达 | 根据你的红心歌曲每日更新",
                creator = "云音乐私人雷达",
                category = HomeCategory.RADAR_PLAYLISTS,
            ),
        )

        val monthly = HomeMemoryPlaylist.parseDescriptor(
            rawTitle = "2026年 | 八月歌单",
            creator = "云村听歌足迹",
            description = "8月听歌5时12分，基于你的月度听歌数据生成专属歌单",
            artistsFallback = listOf("nerdneko", "ヰ世界情緒", "V.A."),
        )
        assertNotNull(monthly)
        assertEquals("八月歌单", monthly.title)
        assertEquals(2026, monthly.year)
        assertEquals(8, monthly.month)
        assertEquals("08", monthly.primaryBadge)
        assertEquals("Aug", monthly.monthAbbreviation)
        assertEquals("2026年 · 云村听歌足迹", monthly.byline)
        assertEquals("8月听歌5时12分", monthly.updateCaption)
        assertEquals("nerdneko、ヰ世界情緒、V.A.", monthly.artistsText)

        val monthlyWithCadence = HomeMemoryPlaylist.parseDescriptor(
            rawTitle = "2026年 | 八月歌单",
            creator = "云村听歌足迹",
            description = "8月听歌5时12分，基于你的月度听歌数据生成专属歌单",
            updateFrequency = "每月3号更新",
        )
        assertEquals("8月听歌5时12分 · 每月3号更新", monthlyWithCadence?.updateCaption)

        val historical = HomeMemoryPlaylist.parseDescriptor(
            rawTitle = "2025年 | 八月歌单",
            creator = "云村听歌足迹",
        )
        assertEquals("2025年8月听歌足迹", historical?.updateCaption)

        val annual = HomeMemoryPlaylist.parseDescriptor(
            rawTitle = "2024年度报告歌单",
            creator = "云村听歌足迹",
            artistsFallback = listOf("ヰ世界情緒", "ユリイ・カノン", "Wonder-K"),
        )
        assertNotNull(annual)
        assertEquals("2024年度报告歌单", annual.title)
        assertEquals(true, annual.isAnnual)
        assertEquals("2024", annual.primaryBadge)
        assertEquals("云村听歌足迹", annual.byline)
        assertEquals("2024年度听歌足迹", annual.updateCaption)
    }

    @Test
    fun playlistTitleStripsListeningDotPrefixAndResolvesPipe() {
        assertEquals(
            "ヰ世界情緒热门精选",
            HomePlaylistTitle.display("听·ヰ世界情緒热门精选", creator = "", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "初音ミク的百变曲风",
            HomePlaylistTitle.display("听・初音ミク的百变曲风", creator = "云音乐官方歌单", category = null),
        )
        assertEquals(
            "周杰伦",
            HomePlaylistTitle.display("听 · 周杰伦 | 华语流行代表作", creator = "网易云音乐", category = null),
        )
        assertEquals(
            "陈奕迅",
            HomePlaylistTitle.display("华语流行代表作 | 听·陈奕迅", creator = "网易云音乐", category = null),
        )
        assertEquals(
            "听海的声音",
            HomePlaylistTitle.display("听海的声音", creator = "云音乐官方歌单", category = HomeCategory.SCENE_PLAYLISTS),
        )
        assertEquals(
            "NeoMusic 热歌榜",
            HomePlaylistTitle.display("云音乐热歌榜", creator = "云音乐官方歌单", category = HomeCategory.CHARTS),
        )
    }

    @Test
    fun annualMemoryPlaylistIgnoresEnglishMonthWordsAndMayWithoutYear() {
        val meta = MemoryPlaylistMeta(year = 2024, month = null, isAnnual = true)
        val descriptor = HomeMemoryPlaylist.parseDescriptor(
            rawTitle = "2024年度报告歌单",
            creator = HomeMemoryPlaylist.CREATOR_NAME,
            blockCode = HomeMemoryPlaylist.BLOCK_CODE,
            meta = meta,
            description = "记录你在 April、August、Jun 与 oct 的年度听歌回忆",
        )
        assertNotNull(descriptor)
        assertEquals(HomeMemoryPlaylist.Period.Annual(2024), descriptor.period)
        assertEquals("2024年度报告歌单", descriptor.title)

        assertNull(HomeMemoryPlaylist.extractMonth("April August Jun", allowEnglish = false))
        assertNull(HomeMemoryPlaylist.extractMonth("Songs you may like"))
        assertEquals(5, HomeMemoryPlaylist.extractMonth("May 2025"))
        assertEquals(5, HomeMemoryPlaylist.extractMonth("May"))
        assertNull(HomeMemoryPlaylist.extractMonth("https://example.com/oct/list"))
    }

    @Test
    fun radarArtistSubtitleCapsAtSevenUniqueArtists() {
        fun songWithArtists(id: Long, names: List<String>) = testTrack(
            id = id,
            artist = names.joinToString(" / "),
            artists = names.mapIndexed { index, name -> ArtistRef(index.toLong() + 1L, name) },
        )
        val tracks = listOf(
            songWithArtists(1, listOf("ELECTROCUTICA", "Haruno")),
            songWithArtists(2, listOf("Haruno", "ASU")),
            songWithArtists(3, listOf("Maigo Hanyuu")),
            songWithArtists(4, listOf("Michael Azusa")),
            songWithArtists(5, listOf("Milkoi")),
            songWithArtists(6, listOf("wotaku")),
            songWithArtists(7, listOf("syudou")),
            songWithArtists(8, listOf("DECO*27")),
        )
        assertEquals(
            "ELECTROCUTICA、Haruno、ASU、Maigo Hanyuu、Michael Azusa、Milkoi、wotaku",
            HomeSelectors.radarArtistSubtitle(tracks),
        )
        assertEquals("", HomeSelectors.radarArtistSubtitle(emptyList()))
    }
}
