package com.niki914.neomusic.detail

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.Playlist as DomainPlaylist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.artist.ArtistState
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.feature.music.MusicState
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.home.dataOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionViewModelTest {

    private class Harness {
        val musicState = MutableStateFlow(MusicState())
        val homeState = MutableStateFlow(HomeState())
        val artistState = MutableStateFlow(ArtistState())
        val accountState = MutableStateFlow(AccountState())
        val loadPlaylistCalls = mutableListOf<Long>()
        val loadMoreCalls = mutableListOf<Long>()
        val loadHomeDetailCalls = mutableListOf<Pair<Long, Boolean>>()
        val loadMoreHomeDetailCalls = mutableListOf<Long>()
        val playlistSubCalls = mutableListOf<Pair<Long, Boolean>>()
        val albumSubCalls = mutableListOf<Pair<Long, Boolean>>()
        val artistSubCalls = mutableListOf<Pair<Long, Boolean>>()
        val dailyCalls = mutableListOf<AuthCredential>()
        var credential: AuthCredential? = AuthCredential("test-token")
        var homeDetailResult: PlaylistDetail? = null
        var homeMoreDetailResult: PlaylistDetail? = null
        var playlistSubError: Throwable? = null
        var loadMoreError: Throwable? = null
        var homeDetailGate: CompletableDeferred<PlaylistDetail>? = null
        var dailyTracks: List<Track> = emptyList()
        var dailyError: Throwable? = null
        var loadPlaylistEffect: ((Long) -> Unit)? = null

        fun viewModel(
            kind: CollectionKind,
            id: Long,
            scope: CoroutineScope,
            titleHint: String = "",
        ) = CollectionViewModel(
            musicStateFlow = musicState,
            homeStateFlow = homeState,
            artistStateFlow = artistState,
            accountStateFlow = accountState,
            kind = kind,
            id = id,
            titleHint = titleHint,
            loadPlaylistRequest = { loadPlaylistCalls += it; loadPlaylistEffect?.invoke(it) },
            loadMorePlaylistRequest = { loadMoreCalls += it; loadMoreError?.let { throw it } },
            loadHomeDetailRequest = { pid, force ->
                loadHomeDetailCalls += pid to force
                val detail = homeDetailGate?.await() ?: homeDetailResult ?: error("no home detail")
                homeState.value = homeState.value.copy(cachedDetails = homeState.value.cachedDetails + (pid to detail))
                detail
            },
            loadMoreHomeDetailRequest = { pid ->
                loadMoreHomeDetailCalls += pid
                loadMoreError?.let { throw it }
                val detail = homeMoreDetailResult ?: homeState.value.cachedDetails[pid] ?: error("no home more detail")
                homeState.value = homeState.value.copy(cachedDetails = homeState.value.cachedDetails + (pid to detail))
                detail
            },
            setPlaylistSubscribedRequest = { pid, subscribed ->
                playlistSubCalls += pid to subscribed
                playlistSubError?.let { throw it }
            },
            loadAlbumRequest = { },
            setAlbumSubscribedRequest = { pid, subscribed -> albumSubCalls += pid to subscribed },
            loadArtistRequest = { },
            loadArtistSongsRequest = { },
            setArtistSubscribedRequest = { pid, subscribed -> artistSubCalls += pid to subscribed },
            dailyRecommendationsRequest = { cred ->
                dailyCalls += cred
                dailyError?.let { throw it } ?: dailyTracks
            },
            artistBiographyRequest = { _, _ -> "" },
            similarTracksRequest = { _, _ -> emptyList() },
            credentialProvider = { credential },
            scope = scope,
            retryDelay = { },
        )
    }

    private fun track(id: Long) = Track(
        id = id,
        title = "Song$id",
        artist = "Artist$id",
        album = "Album$id",
        artworkUrl = "https://img/$id.jpg",
        durationSeconds = 180.0,
    )

    private fun domainPlaylist(id: Long = 7L, subscribed: Boolean? = false) = DomainPlaylist(
        id = id,
        title = "测试歌单",
        creator = "Neo",
        creatorId = 42L,
        artworkUrl = "https://img/pl.jpg",
        trackCount = 2,
        isFavorites = false,
        isSubscribed = subscribed,
    )

    @Test
    fun playlistProjectsFromMusicStoreImmediately() = runTest {
        val harness = Harness()
        harness.musicState.value = MusicState(
            playlists = listOf(domainPlaylist()),
            tracks = mapOf(1L to track(1L), 2L to track(2L)),
            playlistTracks = mapOf(7L to listOf(1L, 2L)),
            likedIds = setOf(1L),
        )
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 7L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        val state = viewModel.state.value
        assertEquals(listOf(7L), harness.loadPlaylistCalls)
        assertTrue(harness.loadHomeDetailCalls.isEmpty())
        assertEquals("测试歌单", state.info.dataOrNull?.title)
        assertEquals(listOf(1L, 2L), state.songs.dataOrNull?.map { it.id })
        assertEquals(setOf(1L), state.likedIds)
    }

    @Test
    fun nonLibraryPlaylistLoadsOnceViaHomeStoreWithPagination() = runTest {
        val harness = Harness()
        val initial = PlaylistDetail(
            playlist = domainPlaylist(id = 99L),
            tracks = listOf(track(1L), track(2L)),
            trackIds = listOf(1L, 2L, 3L),
            loadedTrackCount = 2,
        )
        val expanded = PlaylistDetail(
            playlist = domainPlaylist(id = 99L),
            tracks = listOf(track(1L), track(2L), track(3L)),
            trackIds = listOf(1L, 2L, 3L),
            loadedTrackCount = 3,
        )
        harness.homeDetailResult = initial
        harness.homeMoreDetailResult = expanded
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 99L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        assertTrue(harness.loadPlaylistCalls.isEmpty())
        assertEquals(listOf(99L to false), harness.loadHomeDetailCalls)
        assertEquals("测试歌单", viewModel.state.value.info.dataOrNull?.title)
        assertEquals(listOf(1L, 2L), viewModel.state.value.songs.dataOrNull?.map { it.id })
        assertTrue(viewModel.state.value.hasMore)

        viewModel.loadMore()
        assertEquals(listOf(99L), harness.loadMoreHomeDetailCalls)
        assertTrue(harness.loadMoreCalls.isEmpty())
        assertEquals(listOf(1L, 2L, 3L), viewModel.state.value.songs.dataOrNull?.map { it.id })
        assertEquals(false, viewModel.state.value.hasMore)
    }

    @Test
    fun nonLibraryPlaylistProjectsCachedHomeDetailImmediatelyAndRetriesWithForce() = runTest {
        val harness = Harness()
        val cached = PlaylistDetail(
            playlist = domainPlaylist(id = 88L),
            tracks = listOf(track(5L)),
        )
        harness.homeState.value = HomeState(cachedDetails = mapOf(88L to cached))
        harness.homeDetailGate = CompletableDeferred()
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 88L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        assertEquals("测试歌单", viewModel.state.value.info.dataOrNull?.title)
        assertEquals(listOf(5L), viewModel.state.value.songs.dataOrNull?.map { it.id })
        assertEquals(listOf(88L to false), harness.loadHomeDetailCalls)

        harness.homeDetailGate = null
        harness.homeDetailResult = cached
        viewModel.load()
        assertEquals(listOf(88L to false, 88L to true), harness.loadHomeDetailCalls)
    }

    @Test
    fun playlistSubscribeToggleForwardsAndReportsFailure() = runTest {
        val harness = Harness()
        harness.musicState.value = MusicState(
            playlists = listOf(domainPlaylist(subscribed = false)),
            tracks = mapOf(1L to track(1L)),
            playlistTracks = mapOf(7L to listOf(1L)),
        )
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 7L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        viewModel.toggleSubscribed()
        assertEquals(listOf(7L to true), harness.playlistSubCalls)

        harness.playlistSubError = IllegalStateException("收藏失败啦")
        val message = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.first() }
        viewModel.toggleSubscribed()
        assertEquals("收藏失败啦", message.await())
        assertEquals(listOf(7L to true, 7L to false), harness.playlistSubCalls)
    }

    @Test
    fun albumProjectsAndToggleForwards() = runTest {
        val harness = Harness()
        harness.artistState.value = ArtistState(
            albums = mapOf(
                9L to AlbumDetail(
                    album = Album(
                        id = 9L,
                        title = "测试专辑",
                        artist = "歌手甲",
                        artworkUrl = "https://img/a.jpg",
                        type = "专辑",
                        trackCount = 1,
                        artists = listOf(ArtistRef(5L, "歌手甲")),
                    ),
                    tracks = listOf(track(1L)),
                ),
            ),
        )
        val viewModel = harness.viewModel(
            CollectionKind.ALBUM, 9L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        assertEquals(CollectionKind.ALBUM, viewModel.state.value.info.dataOrNull?.kind)
        assertEquals(listOf(1L), viewModel.state.value.songs.dataOrNull?.map { it.id })

        viewModel.toggleSubscribed()
        assertEquals(listOf(9L to true), harness.albumSubCalls)
    }

    @Test
    fun artistProjectsAndToggleForwards() = runTest {
        val harness = Harness()
        harness.artistState.value = ArtistState(
            details = mapOf(
                11L to ArtistDetail(
                    artist = ArtistRef(11L, "歌手甲", "https://img/artist.jpg"),
                    biography = "简介",
                    tracks = listOf(track(1L)),
                ),
            ),
        )
        val viewModel = harness.viewModel(
            CollectionKind.ARTIST, 11L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        assertEquals(CollectionKind.ARTIST, viewModel.state.value.info.dataOrNull?.kind)
        assertEquals("简介", viewModel.state.value.biography)

        viewModel.toggleSubscribed()
        assertEquals(listOf(11L to true), harness.artistSubCalls)
    }

    @Test
    fun dailyWithoutCredentialRequiresLogin() = runTest {
        val harness = Harness()
        harness.credential = null
        harness.dailyTracks = listOf(track(1L))
        val viewModel = harness.viewModel(
            CollectionKind.DAILY, 0L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        val messages = mutableListOf<String>()
        val messageJob = async(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.messages.collect { messages += it }
        }
        val auth = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.authRequired.first() }
        viewModel.refreshDaily()
        assertNotNull(auth.await())
        runCurrent()
        assertTrue(messages.isEmpty())
        messageJob.cancel()
        assertTrue(harness.dailyCalls.isEmpty())
        assertTrue(viewModel.state.value.songs is Section.Failed)
        assertNull(viewModel.state.value.songs.dataOrNull)
    }

    @Test
    fun dailyLoadsRecommendations() = runTest {
        val harness = Harness()
        harness.dailyTracks = listOf(track(1L), track(2L))
        val viewModel = harness.viewModel(
            CollectionKind.DAILY, 0L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        assertEquals(1, harness.dailyCalls.size)
        assertEquals("每日推荐", viewModel.state.value.info.dataOrNull?.title)
        assertEquals(listOf(1L, 2L), viewModel.state.value.songs.dataOrNull?.map { it.id })
    }

    @Test
    fun playlistProjectsFavoritesFlagAndSurfacesTracksErrorWithCachedSummary() = runTest {
        val harness = Harness()
        harness.musicState.value = MusicState(
            playlists = listOf(domainPlaylist(id = 7L).copy(isFavorites = true)),
            playlistErrors = mapOf(7L to "曲目加载失败"),
        )
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 7L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        assertTrue(viewModel.state.value.isFavorites)
        assertEquals("测试歌单", viewModel.state.value.info.dataOrNull?.title)
        assertEquals(Section.Failed("曲目加载失败"), viewModel.state.value.songs)
    }

    @Test
    fun playlistErrorStaysLoadingDuringHomeLoadThenFails() = runTest {
        val harness = Harness()
        harness.homeDetailGate = CompletableDeferred()
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 7L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        harness.musicState.value = MusicState(playlistErrors = mapOf(7L to "曲目加载失败"))
        assertEquals(Section.Loading, viewModel.state.value.info)
        assertEquals(Section.Loading, viewModel.state.value.songs)

        harness.homeDetailGate?.completeExceptionally(IllegalStateException("no detail"))
        runCurrent()

        assertEquals(Section.Failed("曲目加载失败"), viewModel.state.value.info)
        assertEquals(Section.Failed("曲目加载失败"), viewModel.state.value.songs)
    }

    @Test
    fun toggleSubscribedAuthRequiredEmitsAuthSignalWithoutMessage() = runTest {
        val harness = Harness()
        harness.musicState.value = MusicState(
            playlists = listOf(domainPlaylist(subscribed = false)),
            tracks = mapOf(1L to track(1L)),
            playlistTracks = mapOf(7L to listOf(1L)),
        )
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 7L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        harness.playlistSubError = DomainError.AuthenticationRequired

        val messages = mutableListOf<String>()
        val messageJob = async(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.messages.collect { messages += it }
        }
        val auth = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.authRequired.first() }
        viewModel.toggleSubscribed()
        assertNotNull(auth.await())
        runCurrent()
        assertTrue(messages.isEmpty())
        messageJob.cancel()
        assertEquals(listOf(7L to true), harness.playlistSubCalls)
    }

    @Test
    fun loadMoreAuthRequiredEmitsAuthSignalWithoutMessage() = runTest {
        val harness = Harness()
        harness.musicState.value = MusicState(
            playlists = listOf(domainPlaylist()),
            tracks = mapOf(1L to track(1L)),
            playlistTracks = mapOf(7L to listOf(1L)),
            morePlaylistIds = setOf(7L),
        )
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 7L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        assertTrue(viewModel.state.value.hasMore)
        harness.loadMoreError = DomainError.AuthenticationRequired

        val messages = mutableListOf<String>()
        val messageJob = async(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.messages.collect { messages += it }
        }
        val auth = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.authRequired.first() }
        viewModel.loadMore()
        assertNotNull(auth.await())
        runCurrent()
        assertTrue(messages.isEmpty())
        messageJob.cancel()
        assertEquals(listOf(7L), harness.loadMoreCalls)
    }

    @Test
    fun closeStopsCollectingUpdates() = runTest {
        val harness = Harness()
        harness.musicState.value = MusicState(
            playlists = listOf(domainPlaylist(id = 7L)),
            tracks = mapOf(1L to track(1L)),
            playlistTracks = mapOf(7L to listOf(1L)),
        )
        val viewModel = harness.viewModel(
            CollectionKind.PLAYLIST, 7L,
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        assertEquals(listOf(1L), viewModel.state.value.songs.dataOrNull?.map { it.id })

        viewModel.close()
        harness.musicState.value = harness.musicState.value.copy(
            tracks = mapOf(1L to track(1L), 2L to track(2L)),
            playlistTracks = mapOf(7L to listOf(1L, 2L)),
        )
        assertEquals(listOf(1L), viewModel.state.value.songs.dataOrNull?.map { it.id })
    }
}
