package com.niki914.neomusic.home

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeArtistBadge
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeQuickActionResult
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.home.HomeEffect
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.home.hero.RadarPlaylistTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeHeroProjectionTest {

    private class Harness {
        val homeState = MutableStateFlow(HomeState())
        val accountState = MutableStateFlow(AccountState())
        val effects = MutableSharedFlow<HomeEffect>(extraBufferCapacity = 16)

        fun viewModel(scope: CoroutineScope) = HomeViewModel(
            homeStateFlow = homeState,
            accountStateFlow = accountState,
            dispatchHome = {},
            homeEffects = effects,
            performQuickActionRequest = { HomeQuickActionResult.Tracks(emptyList()) },
            performSimilarArtistStationRequest = { _, _ -> emptyList() },
            performSimilarSongStationRequest = { _, _ -> emptyList() },
            playlistTracksRequest = { emptyList() },
            playSongsRequest = { _, _, _ -> },
            scope = scope,
        )
    }

    private fun track(id: Long) = Track(
        id = id,
        title = "Song$id",
        artist = "Artist$id",
        album = "Album",
        artworkUrl = "https://img/$id.jpg",
        durationSeconds = 180.0,
    )

    private fun radarHero() = HomeHeroCard(
        id = "hero-radar",
        kind = HomeHeroCardKind.PLAYLIST,
        eyebrow = "私人雷达",
        title = "私人雷达",
        subtitle = "",
        resourceId = "3136952023",
        artworkUrl = "https://img/radar.jpg",
    )

    private fun heartHero() = HomeHeroCard(
        id = "hero-heart",
        kind = HomeHeroCardKind.HEART_MODE,
        eyebrow = "心动模式",
        title = "每日心动",
        subtitle = "",
        resourceId = "",
        seedTrack = track(7L),
    )

@Test
    fun feedHeroCardsMapToHeroVisuals() = runTest {
        val harness = Harness()
        harness.homeState.value = HomeState(
            restored = true,
            daily = DailySnapshot(date = "2026-01-01", tracks = listOf(track(1L))),
            styleDaily = StyleDailySnapshot(
                date = "2026-01-01",
                activeTags = listOf(StyleTag(tagId = 1L, tagName = "摇滚", categoryId = 1L, categoryName = "风格")),
                tracks = listOf(track(2L)),
            ),
            feed = HomeFeed(
                blocks = emptyList(),
                heroCards = listOf(
                    HomeHeroCard(
                        id = "hero-daily",
                        kind = HomeHeroCardKind.DAILY_SONGS,
                        eyebrow = "",
                        title = "",
                        subtitle = "",
                        resourceId = "",
                        artworkUrl = "https://img/daily-card.jpg",
                    ),
                    HomeHeroCard(
                        id = "hero-style",
                        kind = HomeHeroCardKind.STYLE_DAILY_SONGS,
                        eyebrow = "",
                        title = "",
                        subtitle = "",
                        resourceId = "",
                        artworkUrl = "https://img/style-card.jpg",
                    ),
                    heartHero(),
                    HomeHeroCard(
                        id = "hero-roaming",
                        kind = HomeHeroCardKind.PRIVATE_ROAMING,
                        eyebrow = "",
                        title = "",
                        subtitle = "",
                        resourceId = "",
                    ),
                    radarHero(),
                    HomeHeroCard(
                        id = "hero-playlist",
                        kind = HomeHeroCardKind.PLAYLIST,
                        eyebrow = "精选歌单",
                        title = "好歌单",
                        subtitle = "为你精选",
                        resourceId = "555",
                        artworkUrl = "https://img/555.jpg",
                    ),
                    HomeHeroCard(
                        id = "hero-similar-artist",
                        kind = HomeHeroCardKind.SIMILAR_ARTIST,
                        eyebrow = "",
                        title = "ignored",
                        subtitle = "",
                        resourceId = "",
                        artists = listOf(
                            HomeArtistBadge(11L, "歌手A", "https://img/a.jpg"),
                            HomeArtistBadge(12L, "歌手B", "https://img/b.jpg"),
                            HomeArtistBadge(13L, "歌手C", "https://img/c.jpg"),
                        ),
                    ),
                    HomeHeroCard(
                        id = "hero-similar-song",
                        kind = HomeHeroCardKind.SIMILAR_SONG,
                        eyebrow = "",
                        title = "ignored",
                        subtitle = "",
                        resourceId = "777",
                        artworkUrl = "https://img/seed.jpg",
                    ),
                    HomeHeroCard(
                        id = "hero-placeholder",
                        kind = HomeHeroCardKind.PLACEHOLDER,
                        eyebrow = "",
                        title = "占位",
                        subtitle = "",
                        resourceId = "",
                    ),
                ),
            ),
        )
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val heroes = viewModel.uiState.value.heroCards
        assertEquals(8, heroes.size)

        val daily = heroes[0].visual as HeroVisual.Ribbon
        assertEquals(HomeQuickAction.DAILY_SONGS, daily.action)
        assertEquals("https://img/1.jpg", daily.artworkUrl)
        assertEquals(listOf("Artist1"), daily.artistNames)
        assertEquals("", daily.prefix)

        val style = heroes[1].visual as HeroVisual.Ribbon
        assertEquals(HomeQuickAction.STYLE_DAILY_SONGS, style.action)
        assertEquals("https://img/2.jpg", style.artworkUrl)
        assertEquals(listOf("Artist2"), style.artistNames)
        assertEquals("摇滚 · ", style.prefix)

        assertTrue(heroes[2].visual is HeroVisual.HeartMode)
        assertEquals(
            HomeCardAction.QuickAction("quick:HEART_MODE", "心动模式"),
            heroes[2].action,
        )
        assertTrue(heroes[3].visual is HeroVisual.PrivateRoaming)

        val radar = heroes[4].visual as HeroVisual.Radar
        assertEquals(RadarPlaylistTheme.PRIVATE_RADAR, radar.theme)
        assertEquals("私人雷达", radar.resolvedTitle)
        assertEquals(
            HomeCardAction.Collection(CollectionKind.PLAYLIST, 3136952023L, "私人雷达"),
            heroes[4].action,
        )

        val playlist = heroes[5].visual as HeroVisual.FeaturedCover
        assertEquals("精选歌单", playlist.eyebrow)
        assertEquals("好歌单", playlist.title)
        assertEquals("为你精选", playlist.subtitle)
        assertEquals(listOf("https://img/555.jpg"), playlist.covers)

        val similarArtists = heroes[6].visual as HeroVisual.SimilarArtists
        assertEquals(
            listOf("https://img/a.jpg", "https://img/b.jpg", "https://img/c.jpg"),
            similarArtists.portraits,
        )
        assertEquals("歌手A 与类似艺人", similarArtists.resolvedTitle)
        assertEquals(
            HomeCardAction.QuickAction(
                "similarArtist:hero-similar-artist:11,12,13",
                "歌手A 与类似艺人",
            ),
            heroes[6].action,
        )

        val similarSong = heroes[7].visual as HeroVisual.FeaturedCover
        assertEquals("从你喜欢的歌听起", similarSong.eyebrow)
        assertEquals("相似歌曲", similarSong.title)
        assertEquals("", similarSong.subtitle)
        assertEquals(listOf("https://img/seed.jpg"), similarSong.covers)
        assertEquals(
            HomeCardAction.QuickAction("similarSong:hero-similar-song:777", "相似歌曲"),
            heroes[7].action,
        )
    }
}
