package com.niki914.neomusic.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// WHY: a queue entry replays the same song with a new uid, so transitions key on (songId, queueEntryUid) while probe caches stay keyed by songId
internal data class SingTrackKey(val songId: Long, val queueEntryUid: Long? = null)

data class SingUiState(
    val trackId: Long? = null,
    val queueEntryUid: Long? = null,
    val available: Boolean = false,
    val enabled: Boolean = false,
    val loading: Boolean = false,
    val vocalLevel: Float = 1f,
) {
    internal val trackKey: SingTrackKey? get() = trackId?.let { SingTrackKey(it, queueEntryUid) }
}

// WHY: swap primitives stay behind this seam so PlaybackConnection owns MediaController and tests can fake readiness/timeout
internal interface SingPlayback {
    fun currentPositionMs(): Long
    fun playWhenReady(): Boolean

    // WHY: accompaniment swap suspends until ready (true) or playback error (false) so the caller can time out and roll back
    suspend fun swapToAccompaniment(
        songId: Long,
        positionMs: Long,
        playWhenReady: Boolean,
        queueEntryUid: Long? = null,
    ): Boolean

    fun swapToOriginal(
        songId: Long,
        positionMs: Long,
        playWhenReady: Boolean,
        queueEntryUid: Long? = null,
    )
}

class SingController internal constructor(
    private val scope: CoroutineScope,
    private val processor: FourChannelSingAudioProcessor,
    private val probeAccompaniment: suspend (Long) -> Boolean?,
    trackKeys: Flow<SingTrackKey?>,
    userIds: Flow<Long?>,
    private val playback: SingPlayback,
    private val swapTimeoutMs: Long = SwapTimeoutMs,
) {
    private val _state = MutableStateFlow(SingUiState())
    val state: StateFlow<SingUiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    // WHY: probe results are account-scoped; iOS clears them on account change because streams are credential-bound
    private val setsLock = Any() // githooks:ignore monitor-lock
    private val availableTrackIds = mutableSetOf<Long>()
    private val unavailableTrackIds = mutableSetOf<Long>()

    private var probeJob: Job? = null
    private var swapJob: Job? = null

    init {
        scope.launch {
            trackKeys.distinctUntilChanged().collect { key -> onTrackChanged(key) }
        }
        scope.launch {
            var previous: Long? = null
            var seen = false
            userIds.distinctUntilChanged().collect { userId ->
                if (seen && previous != userId) onAccountChanged()
                previous = userId
                seen = true
            }
        }
    }

    fun toggleSing() {
        val current = _state.value
        val trackId = current.trackId ?: return
        if (current.loading) return
        if (current.enabled) {
            // WHY: Case C restores full vocal on the live 4ch stream first so no weak-vocal gap plays while the original reloads
            swapJob?.cancel()
            swapJob = null
            processor.targetVocalLevel = 1f
            _state.update { it.copy(enabled = false, loading = false, vocalLevel = 1f) }
            playback.swapToOriginal(
                trackId, playback.currentPositionMs(), playback.playWhenReady(),
                queueEntryUid = current.queueEntryUid,
            )
        } else {
            if (!current.available) return
            // WHY: Case B is the only enable path that reloads; Case A gain updates and Case C restore+swap-back never re-resolve
            processor.targetVocalLevel = DefaultVocalLevel
            _state.update { it.copy(enabled = true, loading = true, vocalLevel = DefaultVocalLevel) }
            startAccompanimentSwap(
                SingTrackKey(trackId, current.queueEntryUid),
                playback.currentPositionMs(), playback.playWhenReady(),
            )
        }
    }

    fun setVocalLevel(level: Float) {
        if (!level.isFinite()) return
        val clamped = level.coerceIn(0f, 1f)
        _state.update { it.copy(vocalLevel = clamped) }
        // WHY: Case A is gain-only on the live stream; while loading, onConfigure/onFlush picks the target up at stream start
        if (_state.value.enabled) processor.targetVocalLevel = clamped
    }

    private fun startAccompanimentSwap(key: SingTrackKey, positionMs: Long, playWhenReady: Boolean) {
        swapJob?.cancel()
        swapJob = scope.launch {
            val ready = withTimeoutOrNull(swapTimeoutMs) {
                playback.swapToAccompaniment(
                    key.songId, positionMs, playWhenReady, queueEntryUid = key.queueEntryUid,
                )
            } ?: false
            if (!isActive) return@launch
            val current = _state.value
            if (current.trackKey != key || !current.enabled) return@launch
            if (ready) {
                _state.update { it.copy(loading = false) }
            } else {
                failSwappedBack(key, positionMs, playWhenReady)
            }
        }
    }

    private fun failSwappedBack(key: SingTrackKey, positionMs: Long, playWhenReady: Boolean) {
        synchronized(setsLock) { // githooks:ignore monitor-lock
            unavailableTrackIds += key.songId
            availableTrackIds -= key.songId
        }
        processor.targetVocalLevel = 1f
        _state.update {
            it.copy(available = false, enabled = false, loading = false, vocalLevel = 1f)
        }
        playback.swapToOriginal(
            key.songId, positionMs, playWhenReady, queueEntryUid = key.queueEntryUid,
        )
        _messages.tryEmit(FailureToast)
    }

    private fun onTrackChanged(key: SingTrackKey?) {
        swapJob?.cancel()
        swapJob = null
        processor.targetVocalLevel = 1f
        val wasEnabled = _state.value.enabled
        val trackId = key?.songId
        val confirmed = trackId != null && synchronized(setsLock) { trackId in availableTrackIds } // githooks:ignore monitor-lock
        val keepEnabled = wasEnabled && confirmed
        _state.update { current ->
            current.copy(
                trackId = trackId,
                queueEntryUid = key?.queueEntryUid,
                available = confirmed,
                enabled = keepEnabled,
                loading = false,
                vocalLevel = if (keepEnabled) current.vocalLevel else 1f,
            )
        }
        if (keepEnabled) {
            // WHY: an already-confirmed next entry (even the same song under a new queueEntryUid) inherits Sing at the kept level instead of resetting
            val level = _state.value.vocalLevel
            processor.targetVocalLevel = level
            _state.update { it.copy(loading = true) }
            key?.let { startAccompanimentSwap(it, playback.currentPositionMs(), playback.playWhenReady()) }
        }
        if (trackId != null) probe(trackId)
    }

    private fun onAccountChanged() {
        probeJob?.cancel()
        probeJob = null
        swapJob?.cancel()
        swapJob = null
        synchronized(setsLock) { // githooks:ignore monitor-lock
            availableTrackIds.clear()
            unavailableTrackIds.clear()
        }
        processor.targetVocalLevel = 1f
        val current = _state.value
        _state.update { it.copy(available = false, enabled = false, loading = false, vocalLevel = 1f) }
        val trackId = current.trackId
        if (current.enabled && trackId != null) {
            playback.swapToOriginal(
                trackId, playback.currentPositionMs(), playback.playWhenReady(),
                queueEntryUid = current.queueEntryUid,
            )
        }
        if (trackId != null) probe(trackId)
    }

    private fun probe(trackId: Long) {
        val cached = synchronized(setsLock) { // githooks:ignore monitor-lock
            when (trackId) {
                in availableTrackIds -> true
                in unavailableTrackIds -> false
                else -> null
            }
        }
        if (cached != null) {
            if (_state.value.trackId == trackId) {
                _state.update { it.copy(available = cached) }
            }
            return
        }
        probeJob?.cancel()
        probeJob = scope.launch {
            val result = try {
                probeAccompaniment(trackId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) { // githooks:ignore bare-catch
                null // WHY: transient probe failures (auth/network) stay uncached and retry on the next track visit
            }
            if (!isActive || result == null) return@launch
            synchronized(setsLock) { // githooks:ignore monitor-lock
                if (result) {
                    unavailableTrackIds -= trackId
                    availableTrackIds += trackId
                } else {
                    availableTrackIds -= trackId
                    unavailableTrackIds += trackId
                }
            }
            if (_state.value.trackId != trackId) return@launch
            if (result) {
                _state.update { it.copy(available = true) }
            } else if (_state.value.enabled) {
                processor.targetVocalLevel = 1f
                _state.update { it.copy(available = false, enabled = false, loading = false, vocalLevel = 1f) }
                playback.swapToOriginal(
                    trackId, playback.currentPositionMs(), playback.playWhenReady(),
                    queueEntryUid = _state.value.queueEntryUid,
                )
            } else {
                _state.update { it.copy(available = false) }
            }
        }
    }

    companion object {
        const val SwapTimeoutMs = 8_000L
        const val DefaultVocalLevel = 0.15f
        const val FailureToast = "跟唱伴奏加载失败，继续播放原曲"
    }
}
