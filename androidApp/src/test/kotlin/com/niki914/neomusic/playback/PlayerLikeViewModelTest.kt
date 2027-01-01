package com.niki914.neomusic.playback

import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.account.AccountState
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLikeViewModelTest {

    private fun playing(songId: Long?) = PlaybackState(
        song = songId?.let {
            NowPlaying(id = it, title = "Song $it", artist = "Artist", cover = null)
        },
    )

    private fun loggedInAccount(userId: Long = 42L) = AccountState(
        profile = UserProfile(userId = userId, nickname = "Tester"),
        validationState = AccountValidationState.VALID,
    )

    private fun music(
        userId: Long? = 42L,
        likedIds: Set<Long> = emptySet(),
        hasCompleteLikes: Boolean = true,
    ) = MusicState(userId = userId, likedIds = likedIds, hasCompleteLikes = hasCompleteLikes)

    @Test
    fun loggedOutToggleEmitsAuthRequiredWithoutMessage() = runTest {
        val dispatched = mutableListOf<MusicIntent>()
        val viewModel = PlayerLikeViewModel(
            musicState = MutableStateFlow(music()),
            accountState = MutableStateFlow(AccountState()),
            playbackState = MutableStateFlow(playing(1L)),
            dispatchMusic = { dispatched += it },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        val collected = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.collect { collected += it } }
        val auth = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.authRequired.first() }
        viewModel.toggle()
        assertEquals(Unit, auth.await())
        assertTrue(collected.isEmpty())
        assertTrue(dispatched.isEmpty())
        assertNull(viewModel.state.value.liked)
    }

    @Test
    fun validatingToggleEmitsMessageWithoutAuthRequired() = runTest {
        val dispatched = mutableListOf<MusicIntent>()
        val viewModel = PlayerLikeViewModel(
            musicState = MutableStateFlow(music()),
            accountState = MutableStateFlow(
                AccountState(validationState = AccountValidationState.VALIDATING),
            ),
            playbackState = MutableStateFlow(playing(1L)),
            dispatchMusic = { dispatched += it },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        val authCollected = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.authRequired.collect { authCollected += it } }
        val message = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.first() }
        viewModel.toggle()
        assertEquals("登录状态加载中，请稍后重试", message.await())
        assertTrue(authCollected.isEmpty())
        assertTrue(dispatched.isEmpty())
        assertNull(viewModel.state.value.liked)
    }

    @Test
    fun unverifiedToggleEmitsMessageWithoutAuthRequired() = runTest {
        val dispatched = mutableListOf<MusicIntent>()
        val viewModel = PlayerLikeViewModel(
            musicState = MutableStateFlow(music()),
            accountState = MutableStateFlow(
                AccountState(validationState = AccountValidationState.UNVERIFIED),
            ),
            playbackState = MutableStateFlow(playing(1L)),
            dispatchMusic = { dispatched += it },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        val authCollected = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.authRequired.collect { authCollected += it } }
        val message = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.first() }
        viewModel.toggle()
        assertEquals("暂时无法确认登录状态，请恢复网络后重试", message.await())
        assertTrue(authCollected.isEmpty())
        assertTrue(dispatched.isEmpty())
        assertNull(viewModel.state.value.liked)
    }

    @Test
    fun likedProjectionFromMusicState() = runTest {
        val viewModel = PlayerLikeViewModel(
            musicState = MutableStateFlow(music(likedIds = setOf(1L))),
            accountState = MutableStateFlow(loggedInAccount()),
            playbackState = MutableStateFlow(playing(1L)),
            dispatchMusic = {},
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        assertEquals(1L, viewModel.state.value.songId)
        assertEquals(true, viewModel.state.value.liked)
        assertFalse(viewModel.state.value.busy)
    }

    @Test
    fun toggleDispatchesSetLikedTrueForUnlikedSong() = runTest {
        val dispatched = mutableListOf<MusicIntent>()
        val viewModel = PlayerLikeViewModel(
            musicState = MutableStateFlow(music()),
            accountState = MutableStateFlow(loggedInAccount()),
            playbackState = MutableStateFlow(playing(7L)),
            dispatchMusic = { dispatched += it },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        assertEquals(false, viewModel.state.value.liked)
        viewModel.toggle()
        assertEquals(listOf(MusicIntent.SetLiked(trackId = 7L, liked = true)), dispatched)
        assertEquals(true, viewModel.state.value.liked)
    }

    @Test
    fun toggleDispatchesSetLikedFalseForLikedSong() = runTest {
        val dispatched = mutableListOf<MusicIntent>()
        val viewModel = PlayerLikeViewModel(
            musicState = MutableStateFlow(music(likedIds = setOf(7L))),
            accountState = MutableStateFlow(loggedInAccount()),
            playbackState = MutableStateFlow(playing(7L)),
            dispatchMusic = { dispatched += it },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        assertEquals(true, viewModel.state.value.liked)
        viewModel.toggle()
        assertEquals(listOf(MusicIntent.SetLiked(trackId = 7L, liked = false)), dispatched)
        assertEquals(false, viewModel.state.value.liked)
    }

    @Test
    fun incompleteLikesTreatUnlikedSongAsUnknownUntilComplete() = runTest {
        val dispatched = mutableListOf<MusicIntent>()
        val musicState = MutableStateFlow(music(hasCompleteLikes = false))
        val viewModel = PlayerLikeViewModel(
            musicState = musicState,
            accountState = MutableStateFlow(loggedInAccount()),
            playbackState = MutableStateFlow(playing(3L)),
            dispatchMusic = { dispatched += it },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        assertNull(viewModel.state.value.liked)
        assertTrue(viewModel.state.value.busy)
        viewModel.toggle()
        assertTrue(dispatched.isEmpty())
        assertNull(viewModel.state.value.liked)

        musicState.value = music()
        assertEquals(false, viewModel.state.value.liked)
        assertFalse(viewModel.state.value.busy)
        viewModel.toggle()
        assertEquals(listOf(MusicIntent.SetLiked(trackId = 3L, liked = true)), dispatched)
    }

    @Test
    fun trackChangeUpdatesProjection() = runTest {
        val playback = MutableStateFlow(playing(1L))
        val viewModel = PlayerLikeViewModel(
            musicState = MutableStateFlow(music(likedIds = setOf(1L))),
            accountState = MutableStateFlow(loggedInAccount()),
            playbackState = playback,
            dispatchMusic = {},
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        assertEquals(true, viewModel.state.value.liked)
        playback.value = playing(2L)
        assertEquals(2L, viewModel.state.value.songId)
        assertEquals(false, viewModel.state.value.liked)
    }
}
