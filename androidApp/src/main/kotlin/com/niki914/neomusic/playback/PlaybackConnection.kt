// githooks:ignore-file file-token-limit
package com.niki914.neomusic.playback

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log // githooks:ignore log-api
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.PlayQueueStore
import com.niki914.neomusic.data.PlaybackStore
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.PlayMode
import com.niki914.neomusic.data.model.PlaybackHistoryEntry
import com.niki914.neomusic.data.model.PlaybackQueue
import com.niki914.neomusic.data.model.QueueEntry
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.appendInsertIndex
import com.niki914.neomusic.data.model.insertNextIndex
import com.niki914.neomusic.data.model.manualNextIndex
import com.niki914.neomusic.data.model.pendingRecommendationRemovalRanges
import com.niki914.neomusic.data.model.playQueueOf
import com.niki914.neomusic.data.model.restoredTail
import com.niki914.neomusic.data.model.shuffledTail
import com.niki914.neomusic.data.model.withCurrent
import com.niki914.neomusic.data.model.withInfinite
import com.niki914.neomusic.data.model.withInsert
import com.niki914.neomusic.data.model.withMovedEntry
import com.niki914.neomusic.data.model.withRecommendations
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

private const val PositionTickMs = 500L

private const val PlayIntentGraceMs = 15_000L

private const val MaxPlaybackRetries = 3

private const val RetryBaseDelayMs = 1_000L

private const val MaxSkipUnavailable = 5

data class NowPlaying(
    val id: Long,
    val title: String,
    val artist: String,
    val cover: String?,
    val queueEntryUid: Long? = null,
    val explicit: Boolean = false,
)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
data class PlaybackState(
    val song: NowPlaying? = null,

    val isPlaying: Boolean = false,
    val pendingPlay: Boolean = false,
    val isBuffering: Boolean = false,
    val audioSessionId: Int = C.AUDIO_SESSION_ID_UNSET,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val error: String? = null,
    val sampledAtMillis: Long = 0,

    val discontinuity: Long = 0,
    val playbackSpeed: Float = 1f,
) {

    // WHY: ExoPlayer reports isPlaying=false during STATE_BUFFERING while playWhenReady remains true
    val isPlayingOptimistic: Boolean get() = isPlaying || pendingPlay

    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

class PlaybackConnection internal constructor(
    context: Context,
    private val scope: CoroutineScope,
    private val queueStore: PlayQueueStore,
    private val playbackStore: PlaybackStore,
    private val preferencesStore: PlaybackPreferencesStore,
    private val infiniteSource: KmpInfiniteContinuationSource,
    private val accountStore: NeteaseAccountStore,
) : SingPlayback {

    private val appContext = context.applicationContext

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    val queue: StateFlow<PlaybackQueue> get() = queueStore.queue
    val history: StateFlow<List<PlaybackHistoryEntry>> get() = queueStore.history

    private val _infiniteState = MutableStateFlow(InfinitePlaybackState())
    val infiniteState = _infiniteState.asStateFlow()
    private val _infiniteMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val infiniteMessages = _infiniteMessages.asSharedFlow()
    private val _authRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val authRequired: SharedFlow<Unit> = _authRequired.asSharedFlow()
    private var infiniteJob: Job? = null
    private var infiniteGeneration = 0
    private var infinitePlaylistId: Long? = null
    private var infiniteCursor: Long? = null
    private var advanceAfterRecommendations = false

    private var controller: MediaController? = null
    private var temporarySpeed: TemporaryPlaybackSpeed? = null

    private var positionDiscontinuity = 0L

    private var playIntentPending = false
    private var playIntentJob: Job? = null

    private var retryCount = 0
    private var retryJob: Job? = null

    private var skippedUnavailable = 0

    @Volatile
    private var singSwapContinuation: CancellableContinuation<Boolean>? = null

    private val listener = object : Player.Listener {

        // WHY: controller seekTo dispatches transitions synchronously before the service looper runs, so history archival runs in the same frame here
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            queueStore.finishPlaybackHistory(
                nextUid = mediaItem?.queueEntryUid,
                repeated = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
            )
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && !player.playWhenReady) {
                advanceAfterRecommendations = false
            }
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                positionDiscontinuity++
                retryCount = 0
                retryJob?.cancel()
                _state.value = _state.value.copy(error = null)
            }
            if (player.playbackState == Player.STATE_READY) {
                retryCount = 0
                retryJob?.cancel()
                skippedUnavailable = 0
            }
            val pendingSwap = singSwapContinuation
            if (pendingSwap != null && pendingSwap.isActive) {
                when {
                    player.playbackState == Player.STATE_READY &&
                        player.currentMediaItem?.isAccompanimentItem() == true -> {
                        singSwapContinuation = null
                        pendingSwap.resume(true)
                    }
                    player.playbackState == Player.STATE_ENDED -> {
                        singSwapContinuation = null
                        pendingSwap.resume(false)
                    }
                }
            }
            updatePlayIntent(player)
            publish(player)
            syncCurrentIndex(player)
            maybeContinuePlayback()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason != Player.DISCONTINUITY_REASON_INTERNAL) positionDiscontinuity++
        }

        override fun onPlayerError(error: PlaybackException) {
            val cont = singSwapContinuation
            if (cont != null) {
                // WHY: SingController owns the swap fallback (rollback + toast); retrying here would fight it, but only while the swap is still pending
                singSwapContinuation = null
                if (cont.isActive) {
                    cont.resume(false)
                    return
                }
            }
            if (error.songUnavailable() != null) {
                skipUnavailable(error)
                return
            }
            if (retryCount >= MaxPlaybackRetries) {
                giveUp(error)
                return
            }
            retryCount++
            val attempt = retryCount
            retryJob?.cancel()
            _state.value =
                _state.value.copy(error = "播放出错，正在重试（$attempt/$MaxPlaybackRetries）")
            retryJob = scope.launch(Dispatchers.Main) {
                delay((RetryBaseDelayMs * attempt).milliseconds)
                val controller = controller ?: return@launch
                controller.prepare()
                controller.play()
            }
        }
    }

    private fun updatePlayIntent(player: Player) {
        if (player.playWhenReady && !player.isPlaying && player.playbackState != Player.STATE_ENDED) {
            if (playIntentPending) return
            playIntentPending = true
            playIntentJob = scope.launch(Dispatchers.Main) {
                delay(PlayIntentGraceMs.milliseconds)
                playIntentPending = false
                val controller = controller
                if (controller != null && controller.playWhenReady && !controller.isPlaying) {
                    controller.pause()
                }
                controller?.let(::publish)
            }
        } else if (playIntentPending) {
            playIntentPending = false
            playIntentJob?.cancel()
            playIntentJob = null
        }
    }

    private fun giveUp(error: PlaybackException) {
        retryJob?.cancel()
        retryJob = null
        retryCount = 0
        skippedUnavailable = 0
        controller?.pause()
        _state.value = _state.value.copy(error = error.readableMessage())
    }

    private fun skipUnavailable(error: PlaybackException) {
        val controller = controller ?: return
        val queue = liveQueue()
        val target = queue?.manualNextIndex(controller.currentMediaItemIndex)
        if (queue == null || target == null || skippedUnavailable + 1 >= MaxSkipUnavailable) {
            skippedUnavailable = 0
            giveUp(error)
            return
        }
        skippedUnavailable++
        playAt(controller, target, restartCurrent = false)
    }

    init {
        scope.launch(Dispatchers.Main) {
            val saved = withContext(Dispatchers.IO) { playbackStore.read() }
            if (queueStore.queue.value.entries.isEmpty() && saved != null) {
                queueStore.restore(saved)
                preferencesStore.restorePlaybackQuality(saved)
                val entry = saved.queue.entries.getOrNull(saved.queue.currentIndex)
                _state.value = PlaybackState(
                    song = entry?.let {
                        NowPlaying(
                            it.song.id,
                            it.song.name,
                            it.song.artistText,
                            it.song.cover,
                            it.uid,
                            explicit = it.song.explicit,
                        )
                    },
                    positionMs = saved.positionMs,
                    durationMs = entry?.song?.durationMs?.coerceAtLeast(0L) ?: 0L,
                )
            }
            val token =
                SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
            val future = MediaController.Builder(appContext, token).buildAsync()
            future.addListener(
                {
                    try {
                        Result.success(future.get())
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                        .onSuccess { controller ->
                            this@PlaybackConnection.controller = controller
                            temporarySpeed = TemporaryPlaybackSpeed(
                                read = {
                                    controller.takeIf { it.isConnected && it.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH) }
                                        ?.playbackParameters
                                },
                                write = { controller.playbackParameters = it },
                                scope = CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate),
                                elapsedRealtime = SystemClock::elapsedRealtime,
                                // WHY: PlaybackPreferencesStore has no switch for these two yet, so upstream defaults stay pinned here
                                preservePitch = { true },
                                progressiveAcceleration = { true },
                            )
                            val queue = queueStore.queue.value
                            controller.restorePlayback(queueStore.snapshot())
                            controller.repeatMode = queue.repeatMode()
                            controller.addListener(listener)
                            syncCurrentIndex(controller)
                            publish(controller)
                        }
                        .onFailure {
                            _state.value = _state.value.copy(error = "播放器没连上")
                        }
                },
                ContextCompat.getMainExecutor(appContext),
            )
        }

        scope.launch(Dispatchers.Main) {
            while (isActive) {
                controller?.takeIf { it.isPlaying }?.let { publish(it) }
                delay(PositionTickMs.milliseconds)
            }
        }

        scope.launch(Dispatchers.Main) {
            var owner = accountStore.state.value.profile?.userId
            accountStore.state.map { it.profile?.userId }
                .distinctUntilChanged().collect { userId ->
                    if (owner != userId && queue.value.infinite) {
                        disableInfinitePlayback()
                    }
                    owner = userId
                }
        }
    }

    fun seekBy(deltaMs: Long) {
        val player = controller ?: return
        val end = player.duration.takeIf { it != C.TIME_UNSET && it >= 0 } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + deltaMs).coerceIn(0, end))
    }

    fun playSong(id: Long) {
        scope.launch(Dispatchers.Main) {
            _state.value = _state.value.copy(error = null)

            val song = withContext(Dispatchers.IO) {
                try {
                    infiniteSource.fetchTrack(id)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    null
                }
            }
            if (song == null) {
                _state.value = _state.value.copy(error = "拿不到这首歌的信息")
                return@launch
            }

            val controller = controller
            if (controller == null) {
                _state.value = _state.value.copy(error = "播放器还没准备好")
                return@launch
            }

            startQueue(
                controller, playQueueOf(
                    listOf(song), 0, source = null, mode = currentMode(),
                    infinite = queue.value.infinite
                )
            )
        }
    }

    fun playSongs(
        songs: List<Song>,
        startIndex: Int,
        source: QueueSource? = null,
        shuffle: Boolean = false,
        enableInfinite: Boolean = false,
    ) {
        if (songs.isEmpty()) return

        scope.launch(Dispatchers.Main) {
            _state.value = _state.value.copy(error = null)

            val controller = controller
            if (controller == null) {
                _state.value = _state.value.copy(error = "播放器还没准备好")
                return@launch
            }

            startQueue(
                controller, playQueueOf(
                    songs, startIndex, source, mode = currentMode(),
                    shuffle = shuffle, infinite = queue.value.infinite
                )
            )
            if (enableInfinite && !queue.value.infinite) setInfinite(true)
        }
    }

    fun playRadio(songs: List<Song>) {
        if (songs.isEmpty()) return

        scope.launch(Dispatchers.Main) {
            _state.value = _state.value.copy(error = null)

            val controller = controller
            if (controller == null) {
                _state.value = _state.value.copy(error = "播放器还没准备好")
                return@launch
            }

            startQueue(
                controller,
                playQueueOf(
                    songs = songs,
                    startIndex = 0,
                    source = RadioQueueSource,
                    mode = PlayMode.SEQUENTIAL,
                    radio = true,
                ),
            )
        }
    }

    fun addNext(song: Song, source: QueueSource? = null) {
        insert(song, source) { it.insertNextIndex }
    }

    fun addToInsertQueue(song: Song, source: QueueSource? = null) {
        insert(song, source) { it.appendInsertIndex }
    }

    suspend fun moveQueueEntry(fromUid: Long, toUid: Long): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val controller = controller ?: return@withContext false
            val queue = liveQueue() ?: return@withContext false
            if (controller.mediaItemCount != queue.entries.size) return@withContext false

            val moved = queue.withMovedEntry(fromUid, toUid)
            if (moved === queue) return@withContext false
            val from = queue.entries.indexOfFirst { it.uid == fromUid }
            val to = moved.entries.indexOfFirst { it.uid == fromUid }
            controller.moveMediaItem(from, to)
            queueStore.set(moved)
            true
        }

    fun playQueueEntry(uid: Long) {
        scope.launch(Dispatchers.Main.immediate) {
            val controller = controller ?: return@launch
            val queue = liveQueue() ?: return@launch
            if (controller.mediaItemCount != queue.entries.size) return@launch
            val target = queue.entries.indexOfFirst { it.uid == uid }
            if (target < 0 || controller.getMediaItemAt(target).queueEntryUid != uid) return@launch

            playAt(controller, target, restartCurrent = false)
        }
    }

    fun playHistoryEntry(entry: QueueEntry) {
        scope.launch(Dispatchers.Main.immediate) {
            val controller = controller ?: return@launch
            val queue = liveQueue()
            if (queue == null) {
                startQueue(
                    controller,
                    playQueueOf(
                        listOf(entry.song), 0, entry.source,
                        mode = currentMode(), shuffle = currentShuffle(),
                    ),
                )
                return@launch
            }
            if (controller.mediaItemCount != queue.entries.size) return@launch
            val existing = queue.entries.indexOfFirst { it.uid == entry.uid }
            val target = if (existing >= 0) {
                if (controller.getMediaItemAt(existing).queueEntryUid != entry.uid) return@launch
                existing
            } else {
                val at = queue.insertNextIndex
                val inserted = queue.withInsert(entry.song, entry.source, at)
                controller.addMediaItem(at, inserted.entries[at].toMediaItem())
                queueStore.set(inserted)
                at
            }
            playAt(controller, target, restartCurrent = true)
        }
    }

    private fun playAt(controller: MediaController, target: Int, restartCurrent: Boolean) {
        advanceAfterRecommendations = false
        retryJob?.cancel()
        retryJob = null
        retryCount = 0
        _state.value = _state.value.copy(error = null)
        if (restartCurrent || target != controller.currentMediaItemIndex ||
            controller.playbackState == Player.STATE_ENDED
        ) {
            controller.seekTo(target, 0L)
        }
        if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
        controller.play()
    }

    // WHY: Media3 seekToNextMediaItem follows repeatMode and stays put under REPEAT_MODE_ONE
    fun skipToNext() {
        val controller = controller ?: return
        val queue = liveQueue() ?: return
        val target = queue.manualNextIndex(controller.currentMediaItemIndex)
        if (target == null) {
            if (queue.infinite) {
                advanceAfterRecommendations = true
                maybeContinuePlayback(force = true)
            }
            return
        }
        advanceAfterRecommendations = false
        controller.seekTo(target, 0L)
        if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
        if (!controller.playWhenReady) controller.play()
    }

    fun skipToPrevious() {
        advanceAfterRecommendations = false
        val controller = controller ?: return
        if (!controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)) return
        controller.seekToPrevious()
        if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
        if (!controller.playWhenReady) controller.play()
    }

    fun setLoopMode(mode: PlayMode) {
        if (queue.value.radio) return
        applyMode(loop = mode, shuffle = currentShuffle())
    }

    fun setShuffle(enabled: Boolean) {
        if (queue.value.radio) return
        applyMode(loop = currentMode(), shuffle = enabled)
    }

    fun setInfinite(enabled: Boolean) {
        if (queue.value.radio) return
        scope.launch(Dispatchers.Main.immediate) {
            if (!enabled) {
                disableInfinitePlayback()
                return@launch
            }
            val uid = accountStore.state.value.profile?.userId
            if (uid == null || uid <= 0) {
                _authRequired.tryEmit(Unit)
                return@launch
            }
            val current = liveQueue() ?: return@launch
            invalidateInfinitePlayback()
            queueStore.set(current.withInfinite(true))
            controller?.repeatMode = Player.REPEAT_MODE_OFF
            maybeContinuePlayback()
        }
    }

    private fun disableInfinitePlayback() {
        invalidateInfinitePlayback()
        val current = liveQueue() ?: queue.value
        val disabled = current.withInfinite(false)
        val removals = current.pendingRecommendationRemovalRanges()
        val player = controller
        if (removals.isNotEmpty() && player != null) {
            if (player.mediaItemCount != current.entries.size ||
                !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
            ) {
                queueStore.set(current.copy(infinite = false))
                return
            }
        }
        queueStore.set(disabled)
        removals.forEach { range -> player?.removeMediaItems(range.first, range.last + 1) }
    }

    private fun invalidateInfinitePlayback() {
        infiniteGeneration++
        infiniteJob?.cancel()
        infiniteJob = null
        infinitePlaylistId = null
        infiniteCursor = null
        advanceAfterRecommendations = false
        _infiniteState.value = InfinitePlaybackState()
    }

    private fun maybeContinuePlayback(force: Boolean = false) {
        val player = controller ?: return
        val initial = liveQueue() ?: return
        if ((!initial.infinite && !initial.radio) || infiniteJob?.isActive == true) return
        if (!force && initial.entries.lastIndex - initial.currentIndex > 3) return
        if (player.mediaItemCount != initial.entries.size) return

        if (initial.radio) {
            continueRadio(player, initial)
            return
        }

        val userId = accountStore.state.value.profile?.userId ?: return
        if (userId <= 0) return
        val request = infiniteGeneration
        val firstUid = initial.entries.first().uid
        _infiniteState.value = InfinitePlaybackState(loading = true)
        infiniteJob = scope.launch(Dispatchers.Main) {
            try {
                retryInfinitePlayback(
                    isCurrent = { isCurrentInfiniteRequest(request, firstUid, userId) },
                    onFailure = { Log.w("NeoMusicPlayback", "无限播放加载失败，将静默重试", it) }, // githooks:ignore log-api
                ) {
                    val playlistId = infinitePlaylistId ?: playlistSourceId(initial)
                        .also { infinitePlaylistId = it }
                    // WHY: KMP intelligence API has no separate cursor; seedSongId doubles as startMusicId to advance past the queue tail
                    val seedSongId = infiniteCursor ?: initial.entries.last().song.id
                    val songs = infiniteSource.fetchIntelligenceTracks(playlistId, seedSongId)
                    if (!isCurrentInfiniteRequest(request, firstUid, userId)) return@retryInfinitePlayback
                    songs.lastOrNull()?.let { infiniteCursor = it.id }
                    val live = liveQueue() ?: return@retryInfinitePlayback
                    val extended = live.withRecommendations(
                        songs,
                        QueueSource(
                            CollectionKind.PLAYLIST,
                            playlistId.takeIf { it > 0L }?.toString().orEmpty(),
                            "心动模式"
                        ),
                    )
                    if (extended === live) error("暂时没有新的推荐歌曲")
                    if (player.mediaItemCount != live.entries.size) return@retryInfinitePlayback
                    val ended = player.playbackState == Player.STATE_ENDED
                    val resume = ended && player.playWhenReady
                    val added = extended.entries.drop(live.entries.size)
                    check(player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
                    queueStore.set(extended)
                    try {
                        player.addMediaItems(added.map { it.toMediaItem() })
                    } catch (error: Exception) {
                        queueStore.set(live.withCurrent(player.currentMediaItemIndex))
                        throw error
                    }
                    _infiniteState.value = InfinitePlaybackState()
                    if (advanceAfterRecommendations || resume) {
                        val target =
                            if (ended) live.entries.size else player.currentMediaItemIndex + 1
                        playAt(player, target, restartCurrent = false)
                    }
                }
            } finally {
                if (request == infiniteGeneration) {
                    infiniteJob = null
                    _infiniteState.value = _infiniteState.value.copy(loading = false)
                }
            }
        }
    }

    private fun playlistSourceId(queue: PlaybackQueue): Long =
        listOfNotNull(queue.source, queue.entries.getOrNull(queue.currentIndex)?.source)
            .firstOrNull { it.kind == CollectionKind.PLAYLIST }
            ?.id?.toLongOrNull()?.takeIf { it > 0L } ?: 0L

    private fun continueRadio(player: MediaController, initial: PlaybackQueue) {
        val request = infiniteGeneration
        val firstUid = initial.entries.first().uid
        _infiniteState.value = InfinitePlaybackState(loading = true)
        infiniteJob = scope.launch(Dispatchers.Main) {
            try {
                retryInfinitePlayback(
                    isCurrent = { isCurrentRadioRequest(request, firstUid) },
                    onFailure = { Log.w("NeoMusicPlayback", "电台续拉失败，将静默重试", it) }, // githooks:ignore log-api
                ) {
                    val songs = infiniteSource.fetchPersonalFm()
                    if (!isCurrentRadioRequest(request, firstUid)) return@retryInfinitePlayback
                    val live = liveQueue() ?: return@retryInfinitePlayback
                    val extended = live.withRecommendations(songs, RadioQueueSource)
                    if (extended === live) error("暂时没有新的推荐歌曲")
                    if (player.mediaItemCount != live.entries.size) return@retryInfinitePlayback
                    val ended = player.playbackState == Player.STATE_ENDED
                    val added = extended.entries.drop(live.entries.size)
                    check(player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
                    queueStore.set(extended)
                    try {
                        player.addMediaItems(added.map { it.toMediaItem() })
                    } catch (error: Exception) {
                        queueStore.set(live.withCurrent(player.currentMediaItemIndex))
                        throw error
                    }
                    _infiniteState.value = InfinitePlaybackState()
                    if (ended && player.playWhenReady) {
                        playAt(player, live.entries.size, restartCurrent = false)
                    }
                }
            } finally {
                if (request == infiniteGeneration) {
                    infiniteJob = null
                    _infiniteState.value = _infiniteState.value.copy(loading = false)
                }
            }
        }
    }

    private fun isCurrentRadioRequest(request: Int, firstUid: Long): Boolean =
        request == infiniteGeneration && queue.value.radio &&
                queue.value.entries.firstOrNull()?.uid == firstUid

    private fun isCurrentInfiniteRequest(request: Int, firstUid: Long, userId: Long): Boolean =
        request == infiniteGeneration && queue.value.infinite &&
                queue.value.entries.firstOrNull()?.uid == firstUid &&
                accountStore.state.value.profile?.userId == userId

    private fun applyMode(loop: PlayMode, shuffle: Boolean) {
        scope.launch(Dispatchers.Main) {
            if (loop != PlayMode.SEQUENTIAL && queue.value.infinite) disableInfinitePlayback()
            val controller = controller
            val queue = liveQueue()
            if (controller == null || queue == null) {
                queueStore.set(
                    queueStore.queue.value.copy(
                        mode = loop, shuffle = shuffle,
                        infinite = queueStore.queue.value.infinite && loop == PlayMode.SEQUENTIAL
                    )
                )
                return@launch
            }

            val reordered = when {
                shuffle == queue.shuffle -> queue
                shuffle -> queue.shuffledTail()
                else -> queue.restoredTail()
            }.copy(
                mode = loop,
                shuffle = shuffle,
                infinite = queue.infinite && loop == PlayMode.SEQUENTIAL
            )

            reorderPlayer(queue.entries, reordered.entries)
            controller.repeatMode = reordered.repeatMode()
            queueStore.set(reordered)
        }
    }

    internal fun setFastForward(owner: Any, pressed: Boolean) {
        if (pressed) temporarySpeed?.begin(owner) else temporarySpeed?.end(owner)
    }

    // WHY: playWhenReady is stable intent during buffering, while isPlaying toggles with STATE_BUFFERING
    fun togglePlayPause() {
        val controller = controller ?: return
        if (controller.playWhenReady) {
            pause()
        } else {
            retryCount = 0
            if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
            controller.play()
        }
    }

    fun pause() {
        advanceAfterRecommendations = false
        retryJob?.cancel()
        retryJob = null
        controller?.pause()
    }

    fun seekTo(positionMs: Long) {
        advanceAfterRecommendations = false
        controller?.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun currentPositionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    override fun playWhenReady(): Boolean = controller?.playWhenReady ?: false

    @OptIn(UnstableApi::class)
    override suspend fun swapToAccompaniment(
        songId: Long,
        positionMs: Long,
        playWhenReady: Boolean,
        queueEntryUid: Long?,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        val player = controller ?: return@withContext false
        val item = player.currentMediaItem ?: return@withContext false
        if (item.mediaId != songId.toString()) return@withContext false
        if (queueEntryUid != null && item.queueEntryUid != queueEntryUid) return@withContext false
        if (player.currentMediaItemIndex !in 0 until player.mediaItemCount) return@withContext false
        val accompaniment = item.buildUpon()
            .setUri(accompanimentUri(songId))
            .setCustomCacheKey(accompanimentCacheKey(item, songId))
            .build()
        suspendCancellableCoroutine { continuation ->
            singSwapContinuation = continuation
            continuation.invokeOnCancellation {
                if (singSwapContinuation === continuation) singSwapContinuation = null
            }
            // WHY: registration and replace stay in one main-thread turn so no stale READY event can complete the swap
            player.replaceMediaItem(player.currentMediaItemIndex, accompaniment)
            player.seekTo(player.currentMediaItemIndex, positionMs.coerceAtLeast(0L))
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            if (playWhenReady) player.play() else player.pause()
        }
    }

    @OptIn(UnstableApi::class)
    override fun swapToOriginal(
        songId: Long,
        positionMs: Long,
        playWhenReady: Boolean,
        queueEntryUid: Long?,
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            val player = controller ?: return@launch
            val item = player.currentMediaItem ?: return@launch
            if (item.mediaId != songId.toString()) return@launch
            if (queueEntryUid != null && item.queueEntryUid != queueEntryUid) return@launch
            if (player.currentMediaItemIndex !in 0 until player.mediaItemCount) return@launch
            val original = item.buildUpon()
                .setUri(songUri(songId))
                .setCustomCacheKey(originalCacheKey(item, songId))
                .build()
            player.replaceMediaItem(player.currentMediaItemIndex, original)
            player.seekTo(player.currentMediaItemIndex, positionMs.coerceAtLeast(0L))
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            if (playWhenReady) player.play() else player.pause()
        }
    }

    private fun accompanimentCacheKey(item: MediaItem, songId: Long): String =
        item.queueEntryUid?.let { "$songId@$it:accompany" } ?: "$songId:accompany"

    private fun originalCacheKey(item: MediaItem, songId: Long): String =
        item.queueEntryUid?.let { "$songId@$it" } ?: songId.toString()

    @OptIn(UnstableApi::class)
    private fun MediaItem.isAccompanimentItem(): Boolean =
        isAccompanimentUri(localConfiguration?.uri)

    fun clearQueue() {
        invalidateInfinitePlayback()
        retryJob?.cancel()
        retryJob = null
        retryCount = 0
        skippedUnavailable = 0
        controller?.pause()
        controller?.clearMediaItems()
        queueStore.clear()
        _state.value = PlaybackState()
    }

    private fun liveQueue(): PlaybackQueue? {
        val controller = controller ?: return null
        val queue = queueStore.queue.value
        if (queue.entries.isEmpty()) return null
        return queue.withCurrent(controller.currentMediaItemIndex)
    }

    private fun currentMode(): PlayMode = queueStore.queue.value.mode

    private fun currentShuffle(): Boolean = queueStore.queue.value.shuffle

    private fun startQueue(controller: MediaController, queue: PlaybackQueue) {
        invalidateInfinitePlayback()
        retryJob?.cancel()
        retryJob = null
        retryCount = 0
        queueStore.set(queue)
        controller.setMediaItems(
            queue.entries.map { it.toMediaItem() },
            queue.currentIndex,
            0L,
        )
        controller.repeatMode = queue.repeatMode()
        controller.prepare()
        controller.play()
        maybeContinuePlayback()
    }

    private fun insert(
        song: Song,
        source: QueueSource?,
        position: (PlaybackQueue) -> Int,
    ) {
        scope.launch(Dispatchers.Main) {
            val controller = controller ?: return@launch
            val queue = liveQueue() ?: return@launch
            if (controller.mediaItemCount != queue.entries.size) return@launch

            val at = position(queue).coerceIn(0, queue.entries.size)
            val inserted = queue.withInsert(song, source, at)
            controller.addMediaItem(at, inserted.entries[at].toMediaItem())
            queueStore.set(inserted)
        }
    }

    // WHY: per-item moves round-trip the full playlist via IMediaSession (O(n^2), androidx/media#81); one replaceMediaItems call avoids main-thread packing cost
    private fun reorderPlayer(from: List<QueueEntry>, to: List<QueueEntry>) {
        val controller = controller ?: return
        if (controller.mediaItemCount != from.size) return
        val start = from.indices.firstOrNull { from[it].uid != to[it].uid } ?: return
        controller.replaceMediaItems(
            start, to.size, to.drop(start).map { it.toMediaItem() },
        )
    }

    private fun syncCurrentIndex(player: Player) {
        val queue = queueStore.queue.value
        val index = player.currentMediaItemIndex
        if (index in queue.entries.indices && queue.currentIndex != index) {
            queueStore.set(queue.copy(currentIndex = index))
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun publish(player: Player) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET }
            ?: player.currentMediaItem?.mediaMetadata?.durationMs?.takeIf { it != C.TIME_UNSET }
        val now = SystemClock.uptimeMillis()
        _state.value = PlaybackState(
            song = player.currentMediaItem?.toNowPlaying(),
            isPlaying = player.isPlaying,
            pendingPlay = playIntentPending,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            audioSessionId = player.audioSessionId,
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = (duration ?: 0L).coerceAtLeast(0),
            error = if (player.playbackState == Player.STATE_READY) null else _state.value.error,
            sampledAtMillis = now,
            discontinuity = positionDiscontinuity,
            playbackSpeed = player.playbackParameters.speed,
        )
    }
}

private val RadioQueueSource = QueueSource(title = "电台")

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun MediaItem.toNowPlaying(): NowPlaying? {
    val id = mediaId.toLongOrNull() ?: return null
    return NowPlaying(
        id = id,
        title = mediaMetadata.title?.toString().orEmpty(),
        artist = mediaMetadata.artist?.toString().orEmpty(),
        cover = mediaMetadata.artworkUri?.toString(),
        queueEntryUid = queueEntryUid,
        explicit = explicit,
    )
}

private fun Throwable.readableMessage(): String =
    songUnavailable()?.message?.takeIf { it.isNotEmpty() }
        ?: message ?: "播放出错了"
