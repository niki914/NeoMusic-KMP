package com.niki914.neomusic.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SingControllerTest {

    private class FakePlayback : SingPlayback {
        var positionMs = 1_234L
        var playWhenReady = true
        val accompanimentSwaps = mutableListOf<Triple<SingTrackKey, Long, Boolean>>()
        val originalSwaps = mutableListOf<Triple<SingTrackKey, Long, Boolean>>()
        var swapResult: suspend () -> Boolean = { true }

        override fun currentPositionMs(): Long = positionMs

        override fun playWhenReady(): Boolean = playWhenReady

        override suspend fun swapToAccompaniment(
            songId: Long,
            positionMs: Long,
            playWhenReady: Boolean,
            queueEntryUid: Long?,
        ): Boolean {
            accompanimentSwaps += Triple(SingTrackKey(songId, queueEntryUid), positionMs, playWhenReady)
            return swapResult()
        }

        override fun swapToOriginal(
            songId: Long,
            positionMs: Long,
            playWhenReady: Boolean,
            queueEntryUid: Long?,
        ) {
            originalSwaps += Triple(SingTrackKey(songId, queueEntryUid), positionMs, playWhenReady)
        }
    }

    private fun key(songId: Long, queueEntryUid: Long? = null) = SingTrackKey(songId, queueEntryUid)

    private fun TestScope.newController(
        tracks: MutableStateFlow<SingTrackKey?>,
        users: MutableStateFlow<Long?>,
        probe: suspend (Long) -> Boolean?,
        playback: FakePlayback,
        processor: FourChannelSingAudioProcessor = FourChannelSingAudioProcessor(),
    ) = SingController(
        scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        processor = processor,
        probeAccompaniment = probe,
        trackKeys = tracks,
        userIds = users,
        playback = playback,
    )

    @Test
    fun probeResultsAreCachedPerTrack() = runTest {
        val tracks = MutableStateFlow<SingTrackKey?>(key(1L))
        val probeCalls = mutableListOf<Long>()
        val controller = newController(
            tracks = tracks,
            users = MutableStateFlow(42L),
            probe = { id -> probeCalls += id; id == 1L },
            playback = FakePlayback(),
        )
        assertEquals(1L, controller.state.value.trackId)
        assertTrue(controller.state.value.available)

        tracks.value = key(2L)
        assertFalse(controller.state.value.available)
        assertEquals(listOf(1L, 2L), probeCalls)

        tracks.value = key(1L)
        assertTrue(controller.state.value.available)
        assertEquals("cached tracks must not re-probe", listOf(1L, 2L), probeCalls)
    }

    @Test
    fun accountChangeClearsProbeCacheAndReprobesCurrentTrack() = runTest {
        val tracks = MutableStateFlow<SingTrackKey?>(key(2L))
        val users = MutableStateFlow<Long?>(42L)
        val probeCalls = mutableListOf<Long>()
        val controller = newController(
            tracks = tracks,
            users = users,
            probe = { id -> probeCalls += id; false },
            playback = FakePlayback(),
        )
        assertFalse(controller.state.value.available)
        assertEquals(listOf(2L), probeCalls)

        users.value = 43L
        assertEquals("account change must clear the cache and re-probe", listOf(2L, 2L), probeCalls)
        assertFalse(controller.state.value.available)
    }

    @Test
    fun enableSwapsToAccompanimentAtSavedPositionAndAdjustsInPlace() = runTest {
        val processor = FourChannelSingAudioProcessor()
        val playback = FakePlayback()
        val controller = newController(
            tracks = MutableStateFlow(key(1L)),
            users = MutableStateFlow(42L),
            probe = { true },
            playback = playback,
            processor = processor,
        )

        controller.toggleSing()
        val enabled = controller.state.value
        assertTrue(enabled.enabled)
        assertFalse("ready swap clears loading", enabled.loading)
        assertEquals(0.15f, enabled.vocalLevel, 0f)
        assertEquals(0.15f, processor.targetVocalLevel, 0f)
        assertEquals(listOf(Triple(key(1L), 1_234L, true)), playback.accompanimentSwaps)

        controller.setVocalLevel(0.5f)
        assertEquals(0.5f, controller.state.value.vocalLevel, 0f)
        assertEquals(0.5f, processor.targetVocalLevel, 0f)
        assertEquals("Case A must never reload", 1, playback.accompanimentSwaps.size)
        assertTrue(playback.originalSwaps.isEmpty())
    }

    @Test
    fun swapTimeoutRollsBackToOriginalWithToastAndCachesUnavailable() = runTest {
        val tracks = MutableStateFlow<SingTrackKey?>(key(1L))
        val processor = FourChannelSingAudioProcessor()
        val playback = FakePlayback().apply { swapResult = { delay(60_000); true } }
        val probeCalls = mutableListOf<Long>()
        val controller = newController(
            tracks = tracks,
            users = MutableStateFlow(42L),
            probe = { id -> probeCalls += id; id == 1L },
            playback = playback,
            processor = processor,
        )
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.messages.collect { messages += it }
        }

        controller.toggleSing()
        assertTrue(controller.state.value.enabled)
        assertTrue(controller.state.value.loading)

        advanceTimeBy(SingController.SwapTimeoutMs)
        runCurrent()

        val rolledBack = controller.state.value
        assertFalse(rolledBack.enabled)
        assertFalse(rolledBack.loading)
        assertFalse(rolledBack.available)
        assertEquals(1f, rolledBack.vocalLevel, 0f)
        assertEquals(1f, processor.targetVocalLevel, 0f)
        assertEquals(listOf(Triple(key(1L), 1_234L, true)), playback.originalSwaps)
        assertEquals(listOf("跟唱伴奏加载失败，继续播放原曲"), messages)

        tracks.value = key(2L)
        tracks.value = key(1L)
        assertEquals("failed track stays unavailable without re-probing", listOf(1L, 2L), probeCalls)
        assertFalse(controller.state.value.available)
    }

    @Test
    fun swapErrorRollsBackToOriginalWithToast() = runTest {
        val playback = FakePlayback().apply { swapResult = { false } }
        val controller = newController(
            tracks = MutableStateFlow(key(1L)),
            users = MutableStateFlow(42L),
            probe = { true },
            playback = playback,
        )
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.messages.collect { messages += it }
        }

        controller.toggleSing()

        assertFalse(controller.state.value.enabled)
        assertFalse(controller.state.value.loading)
        assertEquals(listOf(Triple(key(1L), 1_234L, true)), playback.originalSwaps)
        assertEquals(listOf("跟唱伴奏加载失败，继续播放原曲"), messages)
    }

    @Test
    fun disableRestoresFullVocalImmediatelyAndSwapsBack() = runTest {
        val processor = FourChannelSingAudioProcessor()
        val playback = FakePlayback()
        val controller = newController(
            tracks = MutableStateFlow(key(1L)),
            users = MutableStateFlow(42L),
            probe = { true },
            playback = playback,
            processor = processor,
        )
        controller.toggleSing()
        controller.setVocalLevel(0.3f)
        assertEquals(0.3f, processor.targetVocalLevel, 0f)

        controller.toggleSing()

        assertEquals("Case C restores vocal before the swap completes", 1f, processor.targetVocalLevel, 0f)
        val disabled = controller.state.value
        assertFalse(disabled.enabled)
        assertFalse(disabled.loading)
        assertEquals(1f, disabled.vocalLevel, 0f)
        assertEquals(listOf(Triple(key(1L), 1_234L, true)), playback.originalSwaps)
        assertEquals(1, playback.accompanimentSwaps.size)
    }

    @Test
    fun trackChangeResetsSingUnlessNewTrackConfirmedAvailable() = runTest {
        val tracks = MutableStateFlow<SingTrackKey?>(key(2L))
        val processor = FourChannelSingAudioProcessor()
        val playback = FakePlayback()
        val controller = newController(
            tracks = tracks,
            users = MutableStateFlow(42L),
            probe = { true },
            playback = playback,
            processor = processor,
        )
        tracks.value = key(1L)
        controller.toggleSing()
        controller.setVocalLevel(0.4f)

        tracks.value = key(2L)

        val inherited = controller.state.value
        assertTrue("confirmed next track inherits Sing", inherited.enabled)
        assertEquals(2L, inherited.trackId)
        assertEquals(0.4f, processor.targetVocalLevel, 0f)
        assertEquals(Triple(key(2L), 1_234L, true), playback.accompanimentSwaps.last())

        tracks.value = key(3L)

        val reset = controller.state.value
        assertFalse("unconfirmed next track resets Sing", reset.enabled)
        assertFalse(reset.loading)
        assertEquals(1f, processor.targetVocalLevel, 0f)
    }

    @Test
    fun sameSongNewQueueEntryInheritsSing() = runTest {
        val tracks = MutableStateFlow<SingTrackKey?>(key(1L, queueEntryUid = 10L))
        val processor = FourChannelSingAudioProcessor()
        val playback = FakePlayback()
        val probeCalls = mutableListOf<Long>()
        val controller = newController(
            tracks = tracks,
            users = MutableStateFlow(42L),
            probe = { id -> probeCalls += id; true },
            playback = playback,
            processor = processor,
        )
        controller.toggleSing()
        controller.setVocalLevel(0.4f)
        assertEquals(listOf(Triple(key(1L, 10L), 1_234L, true)), playback.accompanimentSwaps)

        tracks.value = key(1L, queueEntryUid = 11L)

        val inherited = controller.state.value
        assertTrue("same song under a new queue entry inherits Sing", inherited.enabled)
        assertEquals(1L, inherited.trackId)
        assertEquals(11L, inherited.queueEntryUid)
        assertEquals(0.4f, processor.targetVocalLevel, 0f)
        assertEquals(2, playback.accompanimentSwaps.size)
        assertEquals(Triple(key(1L, 11L), 1_234L, true), playback.accompanimentSwaps.last())
        assertEquals("songId probe stays cached across queue entries", listOf(1L), probeCalls)
    }

    @Test
    fun toggleIsNoOpWhenTrackHasNoAccompaniment() = runTest {
        val playback = FakePlayback()
        val controller = newController(
            tracks = MutableStateFlow(key(1L)),
            users = MutableStateFlow(42L),
            probe = { false },
            playback = playback,
        )

        controller.toggleSing()

        assertFalse(controller.state.value.enabled)
        assertTrue(playback.accompanimentSwaps.isEmpty())
        assertTrue(playback.originalSwaps.isEmpty())
    }
}
