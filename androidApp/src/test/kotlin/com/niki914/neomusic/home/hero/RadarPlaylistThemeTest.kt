package com.niki914.neomusic.home.hero

import androidx.compose.ui.graphics.Color
import com.niki914.neomusic.domain.model.HomeCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarPlaylistThemeTest {

    @Test
    fun matchesRadarTitles() {
        assertEquals(RadarPlaylistTheme.PRIVATE_RADAR, RadarPlaylistTheme.match("私人雷达"))
        assertEquals(RadarPlaylistTheme.PRIVATE_RADAR, RadarPlaylistTheme.match("云音乐私人雷达"))
        assertEquals(RadarPlaylistTheme.MANDOPOP_RADAR, RadarPlaylistTheme.match("华语私人雷达"))
        assertEquals(RadarPlaylistTheme.WESTERN_RADAR, RadarPlaylistTheme.match("欧美私人雷达"))
        assertEquals(RadarPlaylistTheme.JPOP_RADAR, RadarPlaylistTheme.match("日系私人雷达"))
        assertEquals(RadarPlaylistTheme.KPOP_RADAR, RadarPlaylistTheme.match("韩系私人雷达"))
        assertEquals(RadarPlaylistTheme.VIP_RADAR, RadarPlaylistTheme.match("黑胶雷达"))
        assertEquals(RadarPlaylistTheme.VIP_RADAR, RadarPlaylistTheme.match("会员雷达"))
        assertEquals(RadarPlaylistTheme.NEW_SONG_RADAR, RadarPlaylistTheme.match("新歌雷达"))
        assertEquals(RadarPlaylistTheme.TIME_RADAR, RadarPlaylistTheme.match("时光雷达"))
        assertEquals(RadarPlaylistTheme.TREASURE_RADAR, RadarPlaylistTheme.match("宝藏雷达"))
        assertEquals(RadarPlaylistTheme.FAN_RADAR, RadarPlaylistTheme.match("乐迷雷达"))
        assertEquals(RadarPlaylistTheme.MYSTERY_RADAR, RadarPlaylistTheme.match("神秘雷达"))
        assertEquals(RadarPlaylistTheme.HOT_RADAR, RadarPlaylistTheme.match("热点雷达"))
        assertEquals(RadarPlaylistTheme.NOSTALGIA_RADAR, RadarPlaylistTheme.match("怀旧雷达"))
        assertEquals(RadarPlaylistTheme.PRIVATE_RADAR, RadarPlaylistTheme.match("听·私人雷达"))
    }

    @Test
    fun matchesRadarCategoryDerivatives() {
        val category = HomeCategory.RADAR_PLAYLISTS
        assertEquals(RadarPlaylistTheme.YOUTH_ECHO, RadarPlaylistTheme.match("青春回声", category = category))
        assertEquals(RadarPlaylistTheme.HOT_COMMENTS, RadarPlaylistTheme.match("热评好歌", category = category))
        assertEquals(RadarPlaylistTheme.HOT_FAVORITES, RadarPlaylistTheme.match("热门红心", category = category))
        assertEquals(RadarPlaylistTheme.PAST_FAVORITES, RadarPlaylistTheme.match("你曾经听过", category = category))
        assertEquals(RadarPlaylistTheme.WEEKLY_PICKS, RadarPlaylistTheme.match("本周为你精选", category = category))
        assertEquals(RadarPlaylistTheme.GENERIC_RADAR, RadarPlaylistTheme.match("某个歌单", category = category))
        assertNull(RadarPlaylistTheme.match("普通歌单"))
        assertNull(RadarPlaylistTheme.match("青春回声"))
    }

    @Test
    fun heroThemeResolvesPrimaryAndGenericRadar() {
        assertEquals(
            RadarPlaylistTheme.PRIVATE_RADAR,
            RadarPlaylistTheme.heroTheme(
                playlistId = RadarPlaylistTheme.PRIMARY_PRIVATE_RADAR_ID,
                cardTitle = "每日更新",
                cardEyebrow = "雷达歌单",
                detailTitle = "某个内部雷达",
                detailCreator = null,
                category = null,
            ),
        )
        assertEquals(
            RadarPlaylistTheme.PRIVATE_RADAR,
            RadarPlaylistTheme.heroTheme(
                playlistId = 42L,
                cardTitle = "每日更新",
                cardEyebrow = "私人雷达",
                detailTitle = null,
                detailCreator = null,
                category = null,
            ),
        )
        assertEquals(
            RadarPlaylistTheme.JPOP_RADAR,
            RadarPlaylistTheme.heroTheme(
                playlistId = 42L,
                cardTitle = "日系私人雷达",
                cardEyebrow = "雷达",
                detailTitle = null,
                detailCreator = null,
                category = null,
            ),
        )
        assertNull(
            RadarPlaylistTheme.heroTheme(
                playlistId = 42L,
                cardTitle = "普通歌单",
                cardEyebrow = "每日推荐",
                detailTitle = null,
                detailCreator = null,
                category = null,
            ),
        )
    }

    @Test
    fun themeColorsAndScrimFlag() {
        assertEquals(Color(0xFFEDE0BC), RadarPlaylistTheme.VIP_RADAR.strokeColor)
        assertEquals(Color(0xFFF5E9C8), RadarPlaylistTheme.VIP_RADAR.brandColor)
        assertEquals(Color.White, RadarPlaylistTheme.PRIVATE_RADAR.brandColor)
        assertFalse(RadarPlaylistTheme.VIP_RADAR.needsDarkTextScrim)
        assertTrue(RadarPlaylistTheme.YOUTH_ECHO.needsDarkTextScrim)
        assertTrue(RadarPlaylistTheme.WEEKLY_PICKS.isDerivativePlaylist)
        assertFalse(RadarPlaylistTheme.PRIVATE_RADAR.isDerivativePlaylist)
        assertEquals("黑胶雷达", RadarPlaylistTheme.VIP_RADAR.defaultHeroTitle)
        assertEquals("华语私人雷达", RadarPlaylistTheme.MANDOPOP_RADAR.defaultHeroTitle)
    }

    @Test
    fun waveGeometryRingsAndOpacity() {
        val rings = RadarHeroWaveGeometry.rings(elapsed = 0.0, width = 248.0, reduceMotion = false)
        assertEquals(RadarHeroWaveGeometry.RING_SLOTS, rings.size)
        for (ring in rings) {
            assertTrue(ring.opacity in 0.0..1.0)
            assertTrue(ring.radius >= 0.0)
        }
        assertEquals(0.0, RadarHeroWaveGeometry.opacity(0.0), 0.0)
        assertEquals(1.0, RadarHeroWaveGeometry.opacity(0.2), 1e-9)
        assertEquals(0.0, RadarHeroWaveGeometry.opacity(0.455), 1e-9)
        assertEquals(0.0, RadarHeroWaveGeometry.opacity(0.9), 0.0)

        val staticRings = RadarHeroWaveGeometry.rings(elapsed = 5.0, width = 248.0, reduceMotion = true)
        assertEquals(3, staticRings.size)
        assertTrue(staticRings.all { it.opacity == 1.0 })

        assertTrue(RadarHeroWaveGeometry.rings(elapsed = 1.0, width = 0.0, reduceMotion = false).isEmpty())

        val spacing = rings[1].radius - rings[0].radius
        assertEquals(248.0 * RadarHeroWaveGeometry.RING_SPACING_FRACTION, spacing, 1e-9)
    }
}
