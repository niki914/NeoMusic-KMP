package com.niki914.neomusic.data

import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.PlayMode
import com.niki914.neomusic.data.model.PlaybackQueue
import com.niki914.neomusic.data.model.QueueEntry
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.insertNextIndex
import com.niki914.neomusic.data.model.playQueueOf
import com.niki914.neomusic.data.model.restoredTail
import com.niki914.neomusic.data.model.shuffledTail
import com.niki914.neomusic.data.model.withInfinite
import com.niki914.neomusic.data.model.withInsert
import com.niki914.neomusic.data.model.withMovedEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayQueueStoreTest {
    private val snapshots = mutableListOf<PlaybackSnapshot>()
    private val store = PlayQueueStore(onPlaybackChanged = { snapshots += it })

    private fun song(id: Long, durationMs: Long = 180_000L) =
        Song(id = id, name = "song-$id", durationMs = durationMs)

    private fun queueOf(vararg ids: Long, currentIndex: Int = 0): PlaybackQueue =
        playQueueOf(ids.map { song(it) }, currentIndex, QueueSource(title = "test"))

    @Test
    fun restoreValidSnapshotSetsQueueAndPosition() {
        val queue = queueOf(1, 2, 3, currentIndex = 1)
        store.restore(PlaybackSnapshot(queue, positionMs = 5_000L))
        assertEquals(queue.entries.map { it.uid }, store.queue.value.entries.map { it.uid })
        assertEquals(1, store.queue.value.currentIndex)
        assertEquals(5_000L, store.positionMs)
    }

    @Test
    fun restoreInvalidSnapshotIsIgnored() {
        val invalid = PlaybackSnapshot(queueOf(1, 2).copy(currentIndex = 9), positionMs = 5_000L)
        store.restore(invalid)
        assertTrue(store.queue.value.entries.isEmpty())
        assertEquals(0L, store.positionMs)
    }

    @Test
    fun setResetsPositionAndAudioQualityWhenCurrentUidChanges() {
        val queue = queueOf(1, 2, 3)
        store.restore(PlaybackSnapshot(queue, positionMs = 7_000L, audioQuality = "lossless"))
        val current = queue.entries[0]
        store.updateAudioQuality(current.uid, ResolvedAudioQuality(1L, AudioQuality.LOSSLESS))
        assertEquals("lossless", store.snapshot().audioQuality)

        store.set(queue)
        assertEquals(7_000L, store.positionMs)
        assertEquals("lossless", store.snapshot().audioQuality)

        store.set(queue.copy(currentIndex = 1))
        assertEquals(0L, store.positionMs)
        assertNull(store.snapshot().audioQuality)
    }

    @Test
    fun updatePositionOnlyForCurrentUidAndClampsNegative() {
        val queue = queueOf(1, 2)
        store.set(queue)
        val currentUid = queue.entries[0].uid
        store.updatePosition(currentUid, 12_000L)
        assertEquals(12_000L, store.positionMs)
        store.updatePosition(queue.entries[1].uid, 99_000L)
        assertEquals(12_000L, store.positionMs)
        store.updatePosition(null, 1L)
        assertEquals(12_000L, store.positionMs)
        store.updatePosition(currentUid, -5L)
        assertEquals(0L, store.positionMs)
    }

    @Test
    fun updateAudioQualityValidatesUidAndSongId() {
        val queue = queueOf(1, 2)
        store.set(queue)
        val current = queue.entries[0]
        store.updateAudioQuality(queue.entries[1].uid, ResolvedAudioQuality(2L, AudioQuality.HIRES))
        assertNull(store.snapshot().audioQuality)
        store.updateAudioQuality(current.uid, ResolvedAudioQuality(999L, AudioQuality.HIRES))
        assertNull(store.snapshot().audioQuality)
        store.updateAudioQuality(current.uid, ResolvedAudioQuality(1L, AudioQuality.HIRES, AudioQuality.LOSSLESS))
        assertEquals("hires", store.snapshot().audioQuality)
        assertEquals("lossless", store.snapshot().requestedAudioQuality)
        store.updateAudioQuality(current.uid, null)
        assertNull(store.snapshot().audioQuality)
    }

    @Test
    fun markPlayingAndFinishHistoryRepeatVsReorder() {
        val queue = queueOf(1, 2, 3)
        store.set(queue)
        val (a, b) = queue.entries

        store.markPlaying(a, startedAtMillis = 100L)
        store.markPlaying(a, startedAtMillis = 200L)
        assertTrue(store.history.value.isEmpty())

        store.markPlaying(b, startedAtMillis = 300L)
        assertEquals(listOf(a.uid), store.history.value.map { it.entry.uid })
        assertEquals(100L, store.history.value.single().startedAtMillis)

        store.finishPlaybackHistory(nextUid = b.uid, repeated = false)
        assertEquals(1, store.history.value.size)

        store.finishPlaybackHistory(nextUid = b.uid, repeated = true)
        assertEquals(listOf(a.uid, b.uid), store.history.value.map { it.entry.uid })

        store.finishPlaybackHistory()
        assertEquals(2, store.history.value.size)
    }

    @Test
    fun playQueueOfSequentialAndShuffleStart() {
        val songs = listOf(song(1), song(2), song(3), song(4))
        val sequential = playQueueOf(songs, 2, null)
        assertEquals(2, sequential.currentIndex)
        assertEquals(listOf(1L, 2L, 3L, 4L), sequential.entries.map { it.song.id })

        val shuffled = playQueueOf(songs, 2, null, shuffle = true)
        assertEquals(0, shuffled.currentIndex)
        assertEquals(setOf(1L, 2L, 3L, 4L), shuffled.entries.map { it.song.id }.toSet())
        assertEquals(listOf(0, 1, 2, 3), shuffled.entries.map { it.seq }.sorted())
    }

    @Test
    fun withInsertAndWithMovedEntryGuards() {
        val queue = queueOf(1, 2, 3, 4, currentIndex = 1)
        val inserted = queue.withInsert(song(99), null, at = queue.insertNextIndex)
        assertEquals(99L, inserted.entries[2].song.id)
        assertTrue(inserted.entries[2].inserted)
        assertEquals(5, inserted.entries.size)

        val moved = queue.withMovedEntry(queue.entries[2].uid, queue.entries[3].uid)
        assertEquals(4L, moved.entries[2].song.id)
        assertEquals(3L, moved.entries[3].song.id)

        assertEquals(queue, queue.withMovedEntry(queue.entries[1].uid, queue.entries[3].uid))
        assertEquals(queue, queue.withMovedEntry(queue.entries[3].uid, queue.entries[0].uid))
    }

    @Test
    fun shuffledTailPinsInsertedAndRestoredTailBringsBackSeqOrder() {
        var queue = queueOf(1, 2, 3, 4, 5, 6, currentIndex = 0)
        queue = queue.withInsert(song(99), null, at = 2)
        val insertedUid = queue.entries[2].uid
        val beforeUids = queue.entries.map { it.uid }

        val shuffled = queue.shuffledTail()
        assertEquals(beforeUids[0], shuffled.entries[0].uid)
        assertEquals(insertedUid, shuffled.entries[2].uid)
        assertEquals(99L, shuffled.entries[2].song.id)
        assertEquals(beforeUids.toSet(), shuffled.entries.map { it.uid }.toSet())

        val restored = shuffled.restoredTail()
        assertEquals(queue.entries.map { it.uid }, restored.entries.map { it.uid })
        assertEquals(insertedUid, restored.entries[2].uid)
    }

    @Test
    fun withInfiniteOffDropsRecommendationsAfterCurrent() {
        var queue = queueOf(1, 2, currentIndex = 0)
        queue = queue.copy(
            entries = queue.entries + QueueEntry(
                uid = queue.entries.last().uid + 1_000,
                song = song(3),
                recommended = true,
                seq = 2,
            ),
            mode = PlayMode.REPEAT_ALL,
        )
        val infinite = queue.withInfinite(true)
        assertTrue(infinite.infinite)
        assertEquals(PlayMode.SEQUENTIAL, infinite.mode)

        val off = infinite.withInfinite(false)
        assertTrue(!off.infinite)
        assertEquals(listOf(1L, 2L), off.entries.map { it.song.id })
    }
}
