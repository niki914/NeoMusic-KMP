package com.niki914.neomusic.library

import com.niki914.neomusic.data.LibrarySort
import com.niki914.neomusic.data.LibrarySortField
import com.niki914.neomusic.data.LibrarySortPage
import com.niki914.neomusic.data.LibrarySortPreferences
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.Playlist as DomainPlaylist
import com.niki914.neomusic.domain.model.PlaylistChange
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.TrackChange
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.artist.ArtistState
import com.niki914.neomusic.feature.music.MusicIntent
import com.niki914.neomusic.feature.music.MusicState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    private class Harness {
        val accountState = MutableStateFlow(AccountState())
        val musicState = MutableStateFlow(MusicState())
        val artistState = MutableStateFlow(ArtistState())
        val persistedSorts = mutableMapOf<LibrarySortPage, LibrarySort>()
        val sortPreferences = LibrarySortPreferences(
            loadSorts = { LibrarySortPage.entries.associateWith { LibrarySort() } },
            persistSort = { page, sort -> persistedSorts[page] = sort },
        )
        val dispatchedMusic = mutableListOf<MusicIntent>()
        val setLikedCalls = mutableListOf<Triple<Long, Boolean, Track?>>()
        val playlistSubCalls = mutableListOf<Pair<Long, Boolean>>()
        val albumSubCalls = mutableListOf<Pair<Long, Boolean>>()
        val artistSubCalls = mutableListOf<Pair<Long, Boolean>>()
        val createCalls = mutableListOf<Triple<String, Boolean, String>>()
        val changeCalls = mutableListOf<Pair<Long, PlaylistChange>>()
        var createResultId = 99L
        var createError: Throwable? = null
        var changeError: Throwable? = null

        fun viewModel(scope: CoroutineScope) = LibraryViewModel(
            accountStateFlow = accountState,
            musicStateFlow = musicState,
            artistStateFlow = artistState,
            sortPreferences = sortPreferences,
            dispatchMusic = { dispatchedMusic += it },
            dispatchArtist = { },
            setLikedRequest = { trackId, liked, track -> setLikedCalls += Triple(trackId, liked, track) },
            setPlaylistSubscribedRequest = { id, subscribed -> playlistSubCalls += id to subscribed },
            setAlbumSubscribedRequest = { id, subscribed -> albumSubCalls += id to subscribed },
            setArtistSubscribedRequest = { id, subscribed -> artistSubCalls += id to subscribed },
            createPlaylistRequest = { name, isPublic, creatorName ->
                createCalls += Triple(name, isPublic, creatorName)
                createError?.let { throw it }
                createResultId
            },
            changePlaylistRequest = { playlistId, change ->
                changeCalls += playlistId to change
                changeError?.let { throw it }
            },
            albumAddedAtMs = { null },
            scope = scope,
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

    private fun song(id: Long) = Song(
        id = id,
        name = "Song$id",
        artists = listOf("Artist$id"),
        album = "Album$id",
        albumId = 1000L + id,
    )

    private fun signedInAccount() = AccountState(
        profile = UserProfile(userId = 42L, nickname = "Neo"),
        validationState = AccountValidationState.VALID,
        hasRestored = true,
    )

    @Test
    fun loggedOutProjection() = runTest {
        val harness = Harness()
        harness.musicState.value = MusicState(restored = true)
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )

        val state = viewModel.uiState.value
        assertEquals(Session.LoggedOut, state.session)
        assertTrue(state.restored)
        assertEquals(emptyList<Song>(), state.likedSongs)
        assertEquals(null, state.likedPlaylist)
        assertTrue(state.createdPlaylists.isEmpty())
        assertTrue(state.subscribedPlaylists.isEmpty())
    }

    @Test
    fun loggedInProjectionSplitsPlaylistsAndOrdersLikedSongs() = runTest {
        val harness = Harness()
        harness.accountState.value = signedInAccount()
        harness.musicState.value = MusicState(
            userId = 42L,
            restored = true,
            tracks = mapOf(1L to track(1L), 2L to track(2L), 3L to track(3L)),
            favoritesTrackIds = listOf(3L, 1L),
            likedIds = setOf(3L, 1L),
            likedAtMs = mapOf(3L to 30L, 1L to 10L),
            playlists = listOf(
                DomainPlaylist(id = 10L, title = "喜爱", creator = "Neo", creatorId = 42L, trackCount = 2, isFavorites = true),
                DomainPlaylist(id = 11L, title = "自建", creator = "Neo", creatorId = 42L, trackCount = 5, isFavorites = false),
                DomainPlaylist(id = 12L, title = "订阅", creator = "Other", creatorId = 7L, trackCount = 9, isFavorites = false),
            ),
        )
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )

        val state = viewModel.uiState.value
        assertEquals(42L, (state.session as Session.LoggedIn).profile.userId)
        assertEquals(listOf(3L, 1L), state.likedSongs.map { it.id })
        assertEquals(setOf(1L, 3L), state.likedIds)
        assertEquals(10L, state.likedPlaylist?.id)
        assertEquals(listOf(11L), state.createdPlaylists.map { it.id })
        assertEquals(listOf(12L), state.subscribedPlaylists.map { it.id })
        assertEquals(setOf(11L, 12L), state.allPlaylists.map { it.id }.toSet())
        assertEquals(3, state.librarySongs.size)
    }

    @Test
    fun sortPersistenceRoundTripsThroughPreferences() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )
        val sort = LibrarySort(field = LibrarySortField.Name, descending = false)

        viewModel.setSort(LibrarySortPage.Songs, sort)

        assertEquals(sort, harness.persistedSorts[LibrarySortPage.Songs])
        assertEquals(sort, viewModel.uiState.value.sortModes[LibrarySortPage.Songs])
        val reloaded = LibrarySortPreferences(
            loadSorts = {
                LibrarySortPage.entries.associateWith { page ->
                    harness.persistedSorts[page] ?: LibrarySort()
                }
            },
            persistSort = { _, _ -> },
        )
        assertEquals(sort, reloaded.sorts.value[LibrarySortPage.Songs])
    }

    @Test
    fun toggleLikeDelegatesWithResolvedTrack() = runTest {
        val harness = Harness()
        harness.accountState.value = signedInAccount()
        harness.musicState.value = MusicState(
            userId = 42L,
            restored = true,
            tracks = mapOf(1L to track(1L)),
            favoritesTrackIds = listOf(1L),
            likedIds = setOf(1L),
        )
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )

        viewModel.toggleLike(song(1L))
        viewModel.toggleLike(song(2L))

        assertEquals(2, harness.setLikedCalls.size)
        assertEquals(1L to false, harness.setLikedCalls[0].let { it.first to it.second })
        assertEquals(1L, harness.setLikedCalls[0].third?.id)
        assertEquals(2L to true, harness.setLikedCalls[1].let { it.first to it.second })
        assertEquals(null, harness.setLikedCalls[1].third)
    }

    @Test
    fun subscriptionsDelegateWithCurrentState() = runTest {
        val harness = Harness()
        harness.accountState.value = signedInAccount()
        harness.artistState.value = ArtistState(
            subscribedAlbums = listOf(
                Album(id = 5L, title = "A", artist = "X", trackCount = 1)
            ),
            subscribedArtists = listOf(ArtistRef(id = 6L, name = "X")),
        )
        harness.musicState.value = MusicState(
            userId = 42L,
            restored = true,
            playlists = listOf(
                DomainPlaylist(
                    id = 12L, title = "订阅", creator = "Other", creatorId = 7L,
                    trackCount = 9, isFavorites = false, isSubscribed = true,
                )
            ),
        )
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )

        assertEquals(listOf(5L), viewModel.uiState.value.subscribedAlbums.map { it.id })
        assertEquals(listOf(6L), viewModel.uiState.value.subscribedArtists.map { it.id })

        viewModel.toggleAlbumSubscribed(5L)
        viewModel.toggleAlbumSubscribed(8L)
        viewModel.toggleArtistSubscribed(6L)
        viewModel.togglePlaylistSubscribed(12L)

        assertEquals(listOf(5L to false, 8L to true), harness.albumSubCalls)
        assertEquals(listOf(6L to false), harness.artistSubCalls)
        assertEquals(listOf(12L to false), harness.playlistSubCalls)
    }

    @Test
    fun createPlaylistTrimsNameAndUsesNickname() = runTest {
        val harness = Harness()
        harness.accountState.value = signedInAccount()
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )
        val messages = mutableListOf<String>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.messages.collect { messages += it }
        }

        val result = viewModel.createPlaylist("  我的歌单  ", isPublic = true)
        val failed = viewModel.createPlaylist("   ", isPublic = true)
        collector.cancel()

        assertEquals(listOf(Triple("我的歌单", true, "Neo")), harness.createCalls)
        assertEquals(99L, result.getOrThrow())
        assertTrue(failed.isFailure)
        assertTrue(messages.contains("已新建播放列表"))
    }

    @Test
    fun addSongToPlaylistPrependsTrack() = runTest {
        val harness = Harness()
        harness.accountState.value = signedInAccount()
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )
        val pending = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.first() }

        val result = viewModel.addSongToPlaylist(11L, song(7L))

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(11L to PlaylistChange.Tracks(TrackChange.Prepend(listOf(7L)))),
            harness.changeCalls,
        )
        assertEquals("已添加到播放列表", pending.await())
    }

    @Test
    fun refreshDispatchesMusicAndFavoritesLoads() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )

        viewModel.refresh(force = true)
        viewModel.ensureLikedSongsLoaded()

        assertEquals(
            listOf(MusicIntent.Refresh(true), MusicIntent.LoadFavorites(false)),
            harness.dispatchedMusic,
        )
    }

    @Test
    fun asyncAddAndCreatePlaylistRunOnViewModelScope() = runTest {
        val harness = Harness()
        harness.accountState.value = signedInAccount()
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )

        viewModel.addSongToPlaylistAsync(11L, song(7L))
        viewModel.createPlaylistAndAddSongAsync("新歌单", isPublic = false, song = song(8L))

        assertEquals(listOf(Triple("新歌单", false, "Neo")), harness.createCalls)
        assertEquals(
            listOf(
                11L to PlaylistChange.Tracks(TrackChange.Prepend(listOf(7L))),
                99L to PlaylistChange.Tracks(TrackChange.Prepend(listOf(8L))),
            ),
            harness.changeCalls,
        )
    }

    @Test
    fun loggedOutWritesEmitAuthRequiredWithoutMessages() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )
        val messages = mutableListOf<String>()
        val authEvents = mutableListOf<Unit>()
        val messageCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.messages.collect { messages += it }
        }
        val authCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.authRequired.collect { authEvents += it }
        }

        viewModel.toggleLike(song(1L))
        viewModel.togglePlaylistSubscribed(11L)
        viewModel.toggleAlbumSubscribed(5L)
        viewModel.toggleArtistSubscribed(6L)
        val created = viewModel.createPlaylist("歌单", isPublic = true)
        val added = viewModel.addSongToPlaylist(11L, song(7L))
        messageCollector.cancel()
        authCollector.cancel()

        assertEquals(6, authEvents.size)
        assertTrue(messages.isEmpty())
        assertTrue(created.isFailure)
        assertTrue(added.isFailure)
        assertTrue(harness.setLikedCalls.isEmpty())
        assertTrue(harness.playlistSubCalls.isEmpty())
        assertTrue(harness.albumSubCalls.isEmpty())
        assertTrue(harness.artistSubCalls.isEmpty())
        assertTrue(harness.createCalls.isEmpty())
        assertTrue(harness.changeCalls.isEmpty())
    }

    @Test
    fun authenticationRequiredFailureEmitsAuthRequiredWithoutMessage() = runTest {
        val harness = Harness()
        harness.accountState.value = signedInAccount()
        harness.createError = DomainError.AuthenticationRequired
        val viewModel = harness.viewModel(
            CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        )
        val messages = mutableListOf<String>()
        val authEvents = mutableListOf<Unit>()
        val messageCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.messages.collect { messages += it }
        }
        val authCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.authRequired.collect { authEvents += it }
        }

        val result = viewModel.createPlaylist("歌单", isPublic = true)
        messageCollector.cancel()
        authCollector.cancel()

        assertTrue(result.isFailure)
        assertEquals(1, authEvents.size)
        assertTrue(messages.isEmpty())
    }

}
