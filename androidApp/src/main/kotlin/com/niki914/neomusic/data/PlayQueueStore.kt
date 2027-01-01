package com.niki914.neomusic.data

import com.niki914.neomusic.data.model.PlaybackHistoryEntry
import com.niki914.neomusic.data.model.PlaybackQueue
import com.niki914.neomusic.data.model.QueueEntry
import com.niki914.neomusic.data.model.reserveEntryUids
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlayQueueStore(private val onPlaybackChanged: (PlaybackSnapshot) -> Unit = {}) {

    private val _queue = MutableStateFlow(PlaybackQueue())

    val queue: StateFlow<PlaybackQueue> = _queue.asStateFlow()

    private val _history = MutableStateFlow<List<PlaybackHistoryEntry>>(emptyList())
    val history: StateFlow<List<PlaybackHistoryEntry>> = _history.asStateFlow()

    private var playing: PlaybackHistoryEntry? = null
    private var nextHistoryId = 0L
    private var audioQuality: ResolvedAudioQuality? = null
    var positionMs: Long = 0L
        private set

    fun restore(snapshot: PlaybackSnapshot) {
        val restored = snapshot.validated() ?: return
        restored.queue.reserveEntryUids()
        positionMs = restored.positionMs
        audioQuality = restored.resolvedAudioQuality
        _queue.value = restored.queue
    }

    fun snapshot(): PlaybackSnapshot {
        val queue = _queue.value
        val actual = audioQuality?.takeIf { it.songId == queue.entries.getOrNull(queue.currentIndex)?.song?.id }
        return PlaybackSnapshot(queue, positionMs, actual?.quality?.wire, actual?.requestedQuality?.wire)
    }

    fun updateAudioQuality(entryUid: Long?, quality: ResolvedAudioQuality?) {
        val entry = _queue.value.entries.getOrNull(_queue.value.currentIndex) ?: return
        if (entryUid == null || entry.uid != entryUid || (quality != null && quality.songId != entry.song.id)) return
        if (audioQuality == quality) return
        audioQuality = quality
        onPlaybackChanged(snapshot())
    }

    fun updatePosition(entryUid: Long?, positionMs: Long) {
        val queue = _queue.value
        if (entryUid == null || queue.entries.getOrNull(queue.currentIndex)?.uid != entryUid) return
        this.positionMs = positionMs.coerceAtLeast(0L)
        onPlaybackChanged(snapshot())
    }

    fun markPlaying(entry: QueueEntry, startedAtMillis: Long = System.currentTimeMillis()) {
        if (playing?.entry?.uid == entry.uid) return
        finishPlaybackHistory()
        playing = PlaybackHistoryEntry(++nextHistoryId, entry, startedAtMillis)
    }

    fun finishPlaybackHistory(nextUid: Long? = null, repeated: Boolean = false) {
        val played = playing ?: return
        if (played.entry.uid == nextUid && !repeated) return
        _history.value = _history.value + played
        playing = null
    }

    fun set(queue: PlaybackQueue) {
        val previous = _queue.value
        if (previous.entries.getOrNull(previous.currentIndex)?.uid != queue.entries.getOrNull(queue.currentIndex)?.uid) {
            positionMs = 0L
            audioQuality = null
        }
        _queue.value = queue
        onPlaybackChanged(snapshot())
    }

    fun clear() {
        set(PlaybackQueue())
    }
}
