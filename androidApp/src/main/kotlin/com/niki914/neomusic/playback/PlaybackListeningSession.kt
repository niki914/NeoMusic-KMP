package com.niki914.neomusic.playback

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
internal data class ListeningTrack(
    val uid: Long,
    val songId: Long,
    val userId: Long,
    val source: String,
    val sourceId: String,
    val durationMs: Long,
    val mode: String,
)

@Serializable
internal data class ListeningSnapshot(
    val sessionId: String,
    val track: ListeningTrack,
    val startedAtMs: Long,
    val timeMs: Double = 0.0,
    val realTimeMs: Long = 0L,
    val progressMs: Long = 0L,
    val speed: Float = 1f,
)

@Serializable
internal enum class ListeningEnd {
    Natural, User, Interrupted, Error,
}

internal data class ListeningStream(val uid: Long, val sequence: Long)

// WHY: output thread meters committed audio; main-thread track-change notices can lag pre-written next-track audio
internal class PlaybackListeningSession(
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val onStarted: (ListeningSnapshot) -> Unit,
    private val onFinished: (ListeningSnapshot, ListeningEnd, Int) -> Unit,
    private val onCheckpoint: (ListeningSnapshot?) -> Unit,
) {
    private var current: ListeningSnapshot? = null
    private var stream: ListeningStream? = null
    private var audibleUid: Long? = null
    private var audibleStream: ListeningStream? = null
    private var finishedStream: ListeningStream? = null
    private var mayRestart = false
    private var outputEnd = ListeningEnd.Natural
    private var tracks: Map<Long, ListeningTrack> = emptyMap()
    private var realTimeUs = 0.0

    @Synchronized // githooks:ignore monitor-lock
    fun setTracks(value: List<ListeningTrack>) {
        tracks = value.associateBy { it.uid }
        val previous = current
        if (previous != null && tracks[previous.track.uid]?.userId != previous.track.userId) {
            finish(ListeningEnd.Interrupted)
            mayRestart = true
        }
        current = current?.let { snapshot ->
            tracks[snapshot.track.uid]?.takeIf { it.userId == snapshot.track.userId }
                ?.let { snapshot.copy(track = it) } ?: snapshot
        }
    }

    @Synchronized // githooks:ignore monitor-lock
    fun observePosition(uid: Long?, positionMs: Long) {
        current = current?.takeIf { it.track.uid == uid }
            ?.let { it.copy(progressMs = maxOf(it.progressMs, positionMs.coerceAtLeast(0L))) } ?: current
    }

    @Synchronized // githooks:ignore monitor-lock
    fun transition(nextUid: Long?, end: ListeningEnd) {
        if (stream == audibleStream) finish(end)
        audibleUid = nextUid
        audibleStream = stream?.takeIf { it.uid == nextUid }
    }

    @Synchronized // githooks:ignore monitor-lock
    fun update(uid: Long?, positionMs: Long) {
        if (audibleUid != uid) transition(uid, ListeningEnd.Interrupted)
        observePosition(uid, positionMs)
        onCheckpoint(current)
    }

    @Synchronized // githooks:ignore monitor-lock
    fun flushed(value: ListeningStream?) {
        if (value == finishedStream) mayRestart = true
        if (current != null) outputEnd = ListeningEnd.User
    }

    @Synchronized // githooks:ignore monitor-lock
    fun output(value: ListeningStream, timeUs: Double, realUs: Double, speed: Float) {
        if (timeUs <= 0 || realUs <= 0 || !timeUs.isFinite() || !realUs.isFinite()) return
        val track = tracks[value.uid] ?: return
        if (track.userId <= 0L) return
        if (value == finishedStream && !mayRestart) return
        val starting = current == null || stream != value || current?.track?.userId != track.userId
        if (starting) {
            finish(if (stream == value) ListeningEnd.Interrupted else outputEnd)
            stream = value
            realTimeUs = 0.0
            current = ListeningSnapshot(UUID.randomUUID().toString(), track, wallClock())
            if (audibleUid == value.uid && audibleStream == null) audibleStream = value
            onStarted(requireNotNull(current))
        }
        finishedStream = null
        mayRestart = false
        outputEnd = ListeningEnd.Natural
        realTimeUs += realUs
        current = current?.let {
            it.copy(timeMs = it.timeMs + timeUs / 1_000.0, realTimeMs = (realTimeUs / 1_000.0).toLong(), speed = speed)
        }
        if (starting) onCheckpoint(current)
    }

    @Synchronized // githooks:ignore monitor-lock
    fun finish(end: ListeningEnd, errorCode: Int = -1) {
        val snapshot = current ?: return
        current = null
        finishedStream = stream
        stream = null
        mayRestart = false
        onFinished(snapshot, end, errorCode)
        onCheckpoint(null)
    }
}
