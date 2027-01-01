package com.niki914.neomusic.home

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeActionError
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeQuickActionResult
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.home.HomeEffect
import com.niki914.neomusic.feature.home.HomeIntent
import com.niki914.neomusic.feature.home.HomeRetrySource
import com.niki914.neomusic.feature.home.HomeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private class Harness {
        val homeState = MutableStateFlow(HomeState())
        val accountState = MutableStateFlow(AccountState())
        val effects = MutableSharedFlow<HomeEffect>(extraBufferCapacity = 16)
        val dispatched = mutableListOf<HomeIntent>()
        val played = mutableListOf<Triple<List<Song>, Int, QueueSource?>>()
        val similarArtistCalls = mutableListOf<Pair<String, List<Long>>>()
        val similarSongCalls = mutableListOf<Pair<String, List<Long>>>()
        var quickActionResult: HomeQuickActionResult = HomeQuickActionResult.Tracks(emptyList())
        var quickActionError: Throwable? = null
        var similarArtistTracks: List<Track> = emptyList()
        var similarSongTracks: List<Track> = emptyList()
        var playlistTracks: List<Track> = emptyList()

        fun viewModel(scope: CoroutineScope) = HomeViewModel(
            homeStateFlow = homeState,
            accountStateFlow = accountState,
            dispatchHome = { dispatched += it },
            homeEffects = effects,
            performQuickActionRequest = { action ->
                quickActionError?.let { throw it }
                quickActionResult
            },
            performSimilarArtistStationRequest = { cardId, ids ->
                similarArtistCalls += cardId to ids
                similarArtistTracks
            },
            performSimilarSongStationRequest = { cardId, ids ->
                similarSongCalls += cardId to ids
                similarSongTracks
            },
            playlistTracksRequest = { playlistTracks },
            playSongsRequest = { songs, index, source ->
                played += Triple(songs, index, source)
            },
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

    private fun playlistBlock() = HomeBlock(
        blockCode = "HOMEPAGE_BLOCK_PLAYLIST_RCMD",
        uiElement = HomeElement(subTitle = HomeTextTitle("推荐歌单")),
        creatives = listOf(
            HomeCreative(
                resources = listOf(
                    HomeResource(
                        resourceType = "list",
                        resourceId = "123",
                        uiElement = HomeElement(mainTitle = HomeTextTitle("每日歌单")),
                    )
                )
            )
        ),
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

    private fun signedInAccount() = AccountState(
        profile = UserProfile(userId = 42L, nickname = "Neo"),
        validationState = AccountValidationState.VALID,
    )

    @Test
    fun coldStartRestoredProjection() = runTest {
        val harness = Harness()
        harness.homeState.value = HomeState(
            userId = 42L,
            restored = true,
            feed = HomeFeed(
                blocks = listOf(playlistBlock()),
                heroCards = listOf(radarHero(), heartHero()),
            ),
        )
        harness.accountState.value = signedInAccount()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val state = viewModel.uiState.value
        assertTrue(state.restored)
        assertFalse(state.isRefreshing)
        assertFalse(state.isEmpty)
        assertNull(state.error)
        val session = state.session as Session.LoggedIn
        assertEquals(42L, session.profile.userId)

        assertEquals(2, state.heroCards.size)
        val radar = state.heroCards[0]
        assertEquals(HomeCardAction.Collection(CollectionKind.PLAYLIST, 3136952023L, "私人雷达"), radar.action)
        assertEquals(listOf("https://img/radar.jpg"), radar.covers)
        val heart = state.heroCards[1]
        assertEquals(HomeCardAction.QuickAction("quick:HEART_MODE", "每日心动"), heart.action)
        assertEquals(listOf("https://img/7.jpg"), (heart.image as HomeCardImage.SquareBlur).covers)

        assertEquals(1, state.shelves.size)
        val shelf = state.shelves.single() as CoverShelf
        assertEquals("推荐歌单", shelf.header.title)
        assertEquals("HOMEPAGE_BLOCK_PLAYLIST_RCMD", shelf.code)
        val cards = shelf.content.dataOrNull.orEmpty()
        assertEquals(listOf(123L), cards.map { it.id })
        assertEquals(CollectionKind.PLAYLIST, cards.single().kind)
        assertNull(state.memoryShelf)
    }

    @Test
    fun fallbackHeroesSynthesizedWhenFeedHeroesEmpty() = runTest {
        val harness = Harness()
        harness.homeState.value = HomeState(
            restored = true,
            feed = HomeFeed(blocks = listOf(playlistBlock()), heroCards = emptyList()),
            daily = DailySnapshot(date = "2026-01-01", tracks = listOf(track(1L), track(2L))),
        )
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val heroes = viewModel.uiState.value.heroCards
        assertEquals(2, heroes.size)
        assertEquals(
            HomeCardAction.QuickAction("quick:DAILY_SONGS", "每日推荐"),
            heroes[0].action,
        )
        assertEquals(listOf("https://img/1.jpg", "https://img/2.jpg"), heroes[0].covers)
        assertEquals(
            HomeCardAction.Collection(CollectionKind.PLAYLIST, 123L, "每日歌单"),
            heroes[1].action,
        )
    }

    @Test
    fun followedReleasesShelfExcluded() = runTest {
        val harness = Harness()
        val followed = HomeBlock(
            blockCode = "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW",
            uiElement = HomeElement(subTitle = HomeTextTitle("你关注的艺人新动向")),
            creatives = listOf(
                HomeCreative(
                    resources = listOf(
                        HomeResource(
                            resourceType = "album",
                            resourceId = "77",
                            uiElement = HomeElement(
                                mainTitle = HomeTextTitle("新专辑"),
                                subTitle = HomeTextTitle("歌手甲"),
                                image = HomeImage("https://img/77.jpg"),
                            ),
                        )
                    )
                )
            ),
        )
        harness.homeState.value = HomeState(
            restored = true,
            followedReleases = followed,
            followedReleasesError = "关注艺人加载失败",
        )
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val shelves = viewModel.uiState.value.shelves
        assertTrue(shelves.none { it.code == "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW" })
        assertTrue(shelves.none { it.header.title.contains("关注") })
    }

    @Test
    fun emptyAndErrorProjection() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        val initial = viewModel.uiState.value
        assertEquals(Session.LoggedOut, initial.session)
        assertFalse(initial.restored)
        assertTrue(initial.isEmpty)
        assertNull(initial.error)
        assertTrue(initial.heroCards.isEmpty())
        assertTrue(initial.shelves.isEmpty())
        assertNull(initial.memoryShelf)

        harness.homeState.value = HomeState(restored = true, feedError = "网络不可用")
        val failed = viewModel.uiState.value
        assertTrue(failed.restored)
        assertTrue(failed.isEmpty)
        assertEquals("网络不可用", failed.error)

        harness.homeState.value = HomeState(
            restored = true,
            refreshingSources = setOf(HomeRetrySource.FEED),
        )
        assertTrue(viewModel.uiState.value.isRefreshing)
    }

    @Test
    fun refreshRetryAndRetryBlockDispatch() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.refresh()
        viewModel.retry()
        viewModel.retryBlock("HOMEPAGE_BLOCK_TOPLIST")
        viewModel.retryBlock("HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG_ALBUM")
        viewModel.retryBlock("HOMEPAGE_BLOCK_PLAYLIST_RCMD")
        viewModel.retryBlock("SOMETHING_UNKNOWN")

        assertEquals(
            listOf(
                HomeIntent.Refresh(force = true),
                HomeIntent.Retry(HomeRetrySource.FEED),
                HomeIntent.Retry(HomeRetrySource.CHARTS),
                HomeIntent.Retry(HomeRetrySource.NEW_SONGS),
                HomeIntent.Retry(HomeRetrySource.RECOMMENDATIONS),
                HomeIntent.Retry(HomeRetrySource.FEED),
            ),
            harness.dispatched,
        )
    }

    @Test
    fun quickActionTracksPlayWithHeroTitle() = runTest {
        val harness = Harness()
        harness.homeState.value = HomeState(
            restored = true,
            feed = HomeFeed(blocks = emptyList(), heroCards = listOf(heartHero())),
        )
        harness.quickActionResult = HomeQuickActionResult.Tracks(listOf(track(1L), track(2L)))
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.triggerQuickAction("quick:HEART_MODE")

        assertEquals(1, harness.played.size)
        val (songs, index, source) = harness.played.single()
        assertEquals(listOf(1L, 2L), songs.map { it.id })
        assertEquals(listOf("Artist1", "Artist2"), songs.map { it.artistText })
        assertEquals(0, index)
        assertEquals("每日心动", source?.title)
    }

    @Test
    fun playlistItemQuickActionPlaysDetailTracks() = runTest {
        val harness = Harness()
        harness.quickActionResult = HomeQuickActionResult.PlaylistItem(
            Playlist(
                id = 555L,
                title = "热歌榜",
                creator = "官方",
                creatorId = 0L,
                trackCount = 1,
                isFavorites = false,
            )
        )
        harness.playlistTracks = listOf(track(5L))
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.triggerQuickAction("quick:HOT_SONGS")

        assertEquals(listOf(5L), harness.played.single().first.map { it.id })
    }

    @Test
    fun similarStationsForwardCardAndIds() = runTest {
        val harness = Harness()
        harness.similarArtistTracks = listOf(track(9L))
        harness.similarSongTracks = listOf(track(10L))
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        viewModel.triggerQuickAction("similarArtist:card-1:11,22")
        viewModel.triggerQuickAction("similarSong:card-2:33")

        assertEquals(listOf("card-1" to listOf(11L, 22L)), harness.similarArtistCalls)
        assertEquals(listOf("card-2" to listOf(33L)), harness.similarSongCalls)
        assertEquals(
            listOf(listOf(9L), listOf(10L)),
            harness.played.map { played -> played.first.map { it.id } },
        )
    }

    @Test
    fun quickActionFailureEmitsMessage() = runTest {
        val harness = Harness()
        harness.quickActionError = HomeActionError.RequestFailed("网络异常")
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val deferred = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.first() }

        viewModel.triggerQuickAction("quick:HEART_MODE")

        assertEquals("网络异常", deferred.await())
        assertTrue(harness.played.isEmpty())
    }

    @Test
    fun heroCardUsesSquareBlurForOneCoverAndThreeCirclesForThreeCovers() {
        val one = quickActionCard(
            key = "hero:one",
            actionKey = "quick:HEART_MODE",
            title = "每日心动",
            eyebrow = "",
            subtitle = "",
            covers = listOf("https://img/1.jpg"),
        )
        assertEquals(listOf("https://img/1.jpg"), (one.image as HomeCardImage.SquareBlur).covers)

        val three = quickActionCard(
            key = "hero:three",
            actionKey = "quick:HEART_MODE",
            title = "每日心动",
            eyebrow = "",
            subtitle = "",
            covers = listOf("https://img/1.jpg", "https://img/2.jpg", "https://img/3.jpg"),
        )
        val image = three.image as HomeCardImage.ThreeCircles
        assertEquals("https://img/1.jpg", image.main)
        assertEquals("https://img/2.jpg", image.second)
        assertEquals("https://img/3.jpg", image.third)
    }

    @Test
    fun quickActionAuthRequiredEmitsAuthRequiredInsteadOfMessage() = runTest {
        val harness = Harness()
        harness.quickActionError = DomainError.AuthenticationRequired
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val collected = mutableListOf<String>()
        backgroundScope.launch { viewModel.messages.collect { collected += it } }
        val deferred = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.authRequired.first() }

        viewModel.triggerQuickAction("quick:HEART_MODE")

        assertEquals(Unit, deferred.await())
        assertTrue(collected.isEmpty())
        assertTrue(harness.played.isEmpty())
    }

    @Test
    fun actionFailedEffectEmitsMessage() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val deferred = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.first() }

        harness.effects.emit(HomeEffect.ActionFailed(HomeQuickAction.HEART_MODE, "心动模式加载失败"))

        assertEquals("心动模式加载失败", deferred.await())
    }

    @Test
    fun playSongsForwardsAndIgnoresEmpty() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val song = Song(id = 1L, name = "稻香")
        val source = QueueSource(title = "曲风推荐")

        viewModel.playSongs(emptyList(), 0, source)
        assertTrue(harness.played.isEmpty())

        viewModel.playSongs(listOf(song), 99, source)
        assertEquals(1, harness.played.size)
        val (songs, index, playedSource) = harness.played.single()
        assertEquals(listOf(song), songs)
        assertEquals(0, index)
        assertNotNull(playedSource)
        assertEquals("曲风推荐", playedSource?.title)
    }
}
