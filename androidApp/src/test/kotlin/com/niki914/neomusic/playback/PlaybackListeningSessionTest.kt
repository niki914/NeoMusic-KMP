package com.niki914.neomusic.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackListeningSessionTest {
    private var now = 100_000L
    private val started = mutableListOf<ListeningSnapshot>()
    private val finished = mutableListOf<Triple<ListeningSnapshot, ListeningEnd, Int>>()
    private val checkpoints = mutableListOf<ListeningSnapshot?>()
    private val session = PlaybackListeningSession(
        wallClock = { now },
        onStarted = { started += it },
        onFinished = { snapshot, end, errorCode -> finished += Triple(snapshot, end, errorCode) },
        onCheckpoint = { checkpoints += it },
    )

    private val stream = ListeningStream(10, 0)

    private fun track(userId: Long = 7L) = ListeningTrack(10, 42, userId, "list", "123", 180_000, "loop")

    @Test
    fun startEmitsOnStartedOnceAndCheckpoint() {
        session.setTracks(listOf(track()))
        session.update(10, 0)
        assertTrue(started.isEmpty())

        session.output(stream, 1_000_000.0, 1_000_000.0, 1f)
        session.output(stream, 1_000_000.0, 1_000_000.0, 1f)

        assertEquals(1, started.size)
        assertEquals(42L, started[0].track.songId)
        assertEquals(100_000L, started[0].startedAtMs)
        assertEquals(1_000L, checkpoints.filterNotNull().last().realTimeMs)
    }

    @Test
    fun outputAccumulatesTimeAndRealTimeWithSpeedPerWrite() {
        session.setTracks(listOf(track()))
        session.output(stream, 10_000_000.0, 10_000_000.0, 1f)
        session.output(stream, 20_000_000.0, 10_000_000.0, 2f)
        now += 100_000
        session.finish(ListeningEnd.Natural)

        val snapshot = finished.single().first
        assertEquals(30_000.0, snapshot.timeMs, 0.001)
        assertEquals(20_000L, snapshot.realTimeMs)
        assertEquals(2f, snapshot.speed, 0.001f)
    }

    @Test
    fun finishEmitsFinishedWithExactEndAndClearsCheckpoint() {
        session.setTracks(listOf(track()))
        session.output(stream, 1_000_000.0, 1_000_000.0, 1f)
        session.finish(ListeningEnd.Error, 2001)

        val result = finished.single()
        assertEquals(ListeningEnd.Error, result.second)
        assertEquals(2001, result.third)
        assertNull(checkpoints.last())
    }

    @Test
    fun userSwitchMidStreamFinishesOldSessionAndRestartsForNewUser() {
        session.setTracks(listOf(track()))
        session.output(stream, 2_000_000.0, 2_000_000.0, 1f)

        session.setTracks(listOf(track(userId = 8)))
        assertEquals(1, finished.size)
        assertEquals(ListeningEnd.Interrupted, finished[0].second)
        assertEquals(7L, finished[0].first.track.userId)
        assertEquals(2_000L, finished[0].first.realTimeMs)

        session.output(stream, 1_000_000.0, 1_000_000.0, 1f)
        assertEquals(2, started.size)
        assertEquals(8L, started[1].track.userId)
        assertEquals(1_000L, checkpoints.filterNotNull().last().realTimeMs)
    }

    @Test
    fun nonPositiveUserIdIsIgnored() {
        session.setTracks(listOf(track(userId = 0)))
        session.output(stream, 5_000_000.0, 5_000_000.0, 1f)
        session.setTracks(listOf(track(userId = -1)))
        session.output(stream, 5_000_000.0, 5_000_000.0, 1f)

        assertTrue(started.isEmpty())
        assertTrue(finished.isEmpty())
    }

    @Test
    fun invalidOutputIsIgnored() {
        session.setTracks(listOf(track()))
        session.output(stream, 0.0, 1_000_000.0, 1f)
        session.output(stream, 1_000_000.0, Double.NaN, 1f)

        assertTrue(started.isEmpty())
    }

    @Test
    fun seekFlushPreservesSession() {
        session.setTracks(listOf(track()))
        session.output(stream, 20_000_000.0, 20_000_000.0, 1f)
        session.flushed(stream)
        session.output(stream, 5_000_000.0, 5_000_000.0, 1f)
        session.finish(ListeningEnd.User)

        assertEquals(1, started.size)
        val snapshot = finished.single().first
        assertEquals(25_000.0, snapshot.timeMs, 0.001)
        assertEquals(25_000L, snapshot.realTimeMs)
    }

    @Test
    fun endedStreamIgnoresLateWritesUntilFlushAllowsRestart() {
        session.setTracks(listOf(track()))
        session.output(stream, 500_000.0, 500_000.0, 1f)
        session.finish(ListeningEnd.Error, 2001)

        session.output(stream, 1_000_000.0, 1_000_000.0, 1f)
        assertEquals(1, started.size)

        session.flushed(stream)
        session.output(stream, 1_000_000.0, 1_000_000.0, 1f)
        assertEquals(2, started.size)

        session.finish(ListeningEnd.Natural)
        assertEquals(2, finished.size)
        assertEquals(1_000L, finished.last().first.realTimeMs)
        assertEquals(ListeningEnd.Natural, finished.last().second)
    }
}
