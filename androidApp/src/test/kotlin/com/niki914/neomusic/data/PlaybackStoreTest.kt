package com.niki914.neomusic.data

import com.niki914.neomusic.data.model.PlaybackQueue
import com.niki914.neomusic.data.model.QueueEntry
import com.niki914.neomusic.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlaybackStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    private fun snapshot(positionMs: Long = 5_000L, durationMs: Long = 60_000L): PlaybackSnapshot {
        val queue = PlaybackQueue(
            entries = listOf(
                QueueEntry(uid = 11L, song = Song(id = 1L, name = "one", durationMs = durationMs)),
                QueueEntry(uid = 12L, song = Song(id = 2L, name = "two", durationMs = durationMs)),
            ),
            currentIndex = 0,
        )
        return PlaybackSnapshot(queue, positionMs = positionMs, audioQuality = "lossless")
    }

    private fun store(file: File = File(tmp.root, "playback/state.json")) =
        PlaybackStore(file, scope, Dispatchers.Unconfined) to file

    @Test
    fun saveNowThenReadRoundTrips() {
        val (store, _) = store()
        val snapshot = snapshot()
        store.saveNow(snapshot)
        val restored = store.read()
        assertEquals(snapshot, restored)
        assertEquals("lossless", restored?.audioQuality)
    }

    @Test
    fun missingFileReturnsNull() {
        val (store, file) = store()
        assertFalse(file.exists())
        assertNull(store.read())
    }

    @Test
    fun corruptJsonReturnsNull() {
        val (store, file) = store()
        file.parentFile.mkdirs()
        file.writeText("this is not json")
        assertNull(store.read())
    }

    @Test
    fun invalidVersionReturnsNull() {
        val (store, file) = store()
        store.saveNow(snapshot())
        val text = file.readText().replaceFirst("\"version\":1", "\"version\":2")
        file.writeText(text)
        assertNull(store.read())
    }

    @Test
    fun outOfBoundsCurrentIndexReturnsNull() {
        val (store, _) = store()
        val snapshot = snapshot().copy(queue = snapshot().queue.copy(currentIndex = 5))
        store.saveNow(snapshot)
        assertNull(store.read())
    }

    @Test
    fun positionIsClampedToDurationOnRead() {
        val (store, _) = store()
        store.saveNow(snapshot(positionMs = 999_999L, durationMs = 60_000L))
        assertEquals(60_000L, store.read()?.positionMs)
    }

    @Test
    fun emptyQueueSnapshotReadsBackWithZeroedProgress() {
        val (store, _) = store()
        store.saveNow(PlaybackSnapshot(PlaybackQueue(), positionMs = 3_000L, audioQuality = "lossless"))
        val restored = store.read()
        assertEquals(PlaybackQueue(), restored?.queue)
        assertEquals(0L, restored?.positionMs)
        assertNull(restored?.audioQuality)
    }
}
