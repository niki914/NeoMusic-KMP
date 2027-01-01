package com.niki914.neomusic.playback

import android.app.PendingIntent
import android.content.Intent
import android.util.Log // githooks:ignore log-api
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.niki914.neomusic.MainActivity
import com.niki914.neomusic.app.AppContainer
import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.PlayMode
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.withCurrent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val container: AppContainer by lazy { AppContainer.get(applicationContext) }

    private var session: MediaSession? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val nextTrackPreloader by lazy {
        NextTrackPreloader(
            this, container.audioCache, container.preferencesStore, serviceScope,
            prefetchLyrics = ::prefetchLyrics,
        )
    }
    private var countedPlaybackUid: Long? = null
    private val listening by lazy {
        PlaybackListeningSession(
            onStarted = container.reportBridge::onStarted,
            onFinished = container.reportBridge::onFinished,
            onCheckpoint = container.reportBridge::onCheckpoint,
        )
    }
    private val outputAccounting by lazy { PlaybackOutputAccounting(listening) }

    private val loudness = LoudnessAudioProcessor()

    override fun onCreate() {
        super.onCreate()
        val queueStore = container.queueStore
        val preferencesStore = container.preferencesStore
        val audioCache = container.audioCache
        val sleepTimer = container.sleepTimer
        val restored = queueStore.snapshot()
        val restoredEntry = restored.queue.entries.getOrNull(restored.queue.currentIndex)
        preferencesStore.retainResolved(setOfNotNull(restoredEntry?.let { "${it.song.id}@${it.uid}" }))
        preferencesStore.restorePlaybackQuality(restored)
        loudness.enabled = preferencesStore.volumeBalance.value
        serviceScope.launch {
            preferencesStore.volumeBalance.collect { loudness.enabled = it }
        }
        val player = ExoPlayer.Builder(
            this,
            AudioRenderersFactory(
                this,
                loudness,
                outputAccounting,
                // WHY: 4ch must downmix to 2ch before the beat processor and AudioTrack ever see it
                extraProcessors = listOf(container.fourChannelSingAudioProcessor, container.pcmBeatAudioProcessor),
            ),
        )
            .setMediaSourceFactory(mediaSourceFactory())
            .setPriorityTaskManager(audioCache.priority)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                 true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setMaxSeekToPreviousPositionMs(preferencesStore.previousTrackBehavior.value.maxSeekToPreviousPositionMs)
            .build()

        serviceScope.launch {
            preferencesStore.previousTrackBehavior.collect {
                player.setMaxSeekToPreviousPositionMs(it.maxSeekToPreviousPositionMs)
            }
        }
        serviceScope.launch {
            sleepTimer.deadline.collectLatest { deadline ->
                if (deadline == null) return@collectLatest
                // WHY: elapsedRealtime is monotonic and immune to system clock changes; the timer survives menu exit
                while (isActive) {
                    val remaining = sleepTimer.remainingMillis(deadline)
                    if (remaining == 0L) break
                    delay(minOf(remaining, 1_000L))
                }
                if (sleepTimer.expire(deadline)) {
                    container.playbackConnection.pause()
                    player.pause()
                }
            }
        }
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                val window = Timeline.Window()
                preferencesStore.retainResolved(buildSet {
                    for (index in 0 until timeline.windowCount) {
                        timeline.getWindow(index, window).mediaItem.localConfiguration?.customCacheKey
                            ?.let { add(it) }
                    }
                })
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                container.audioAnalysisStore.resetSpectrum()
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED ||
                    countedPlaybackUid != mediaItem?.queueEntryUid
                ) countedPlaybackUid = null
                audioCache.setPlayingSong(
                    mediaItem?.mediaId?.toLongOrNull(), mediaItem?.localConfiguration?.customCacheKey,
                )
                queueStore.finishPlaybackHistory(
                    nextUid = mediaItem?.queueEntryUid,
                    repeated = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
                )
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED ||
                    mediaItem?.queueEntryUid != queueStore.queue.value.entries.getOrNull(queueStore.queue.value.currentIndex)?.uid
                ) {
                    listening.transition(mediaItem?.queueEntryUid, when (reason) {
                        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> ListeningEnd.Natural
                        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> ListeningEnd.User
                        else -> ListeningEnd.Interrupted
                    })
                }

                mediaItem?.let(::prefetchLyrics)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    container.audioAnalysisStore.resetSpectrum()
                    countedPlaybackUid = null
                    queueStore.finishPlaybackHistory()
                    sampleListening(player)
                    listening.finish(ListeningEnd.Natural)
                } else if (playbackState == Player.STATE_IDLE) {
                    container.audioAnalysisStore.resetSpectrum()
                    sampleListening(player)
                    listening.finish(ListeningEnd.Interrupted)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                sampleListening(player)
                // WHY: Sing fallback swaps back to the original stream, so an accompaniment error must not scrobble as a playback error
                if (!isAccompanimentUri(player.currentMediaItem?.localConfiguration?.uri)) {
                    listening.finish(ListeningEnd.Error, error.errorCode)
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                listening.observePosition(oldPosition.mediaItem?.queueEntryUid, oldPosition.positionMs)
            }

            override fun onEvents(player: Player, events: Player.Events) {
                savePlayback(player)
                sampleListening(player)
                nextTrackPreloader.update(player)
                if (!player.isPlaying) return
                val uid = player.currentMediaItem?.queueEntryUid ?: return
                if (countedPlaybackUid != uid) {
                    countedPlaybackUid = uid
                    player.currentMediaItem?.mediaId?.toLongOrNull()?.let(audioCache::recordPlay)
                }
                val entry = queueStore.queue.value.entries.firstOrNull { it.uid == uid } ?: return
                queueStore.markPlaying(entry)
            }
        })

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(PlaybackSessionCallback())
            .build()
        serviceScope.launch {
            container.runtime.accountStore.state.collect {
                sampleListening(player)
                nextTrackPreloader.update(player)
            }
        }
        serviceScope.launch {
            preferencesStore.effectiveQuality.collect { nextTrackPreloader.update(player) }
        }
        serviceScope.launch {
            while (isActive) {
                delay(5_000L)
                if (player.isPlaying) savePlayback(player)
                sampleListening(player)
                nextTrackPreloader.update(player)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun prefetchLyrics(item: MediaItem) {
        val songId = item.mediaId.toLongOrNull() ?: return
        val uid = item.queueEntryUid
        val song = container.queueStore.queue.value.entries.firstOrNull { it.uid == uid && it.song.id == songId }?.song
            ?: item.mediaMetadata.let { metadata ->
                Song(
                    id = songId,
                    name = metadata.title?.toString().orEmpty(),
                    artists = listOfNotNull(metadata.artist?.toString()?.takeIf { it.isNotBlank() }),
                    album = metadata.albumTitle?.toString().orEmpty(),
                    durationMs = metadata.durationMs ?: 0L,
                )
            }
        serviceScope.launch(Dispatchers.IO) {
            try {
                container.lyricsRepository.prefetch(song)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("NeoMusicPlayback", "歌词预取未完成 song=${song.id}", error) // githooks:ignore log-api
            }
        }
    }

    private fun sampleListening(player: Player) {
        val queue = container.queueStore.queue.value
        val uid = player.currentMediaItem?.queueEntryUid
        val userId = container.runtime.accountStore.state.value.profile?.userId ?: 0L
        val tracks = queue.entries.map {
            ListeningTrack(it.uid, it.song.id, userId,
                if (queue.radio) "userfm" else it.source?.scrobbleSource.orEmpty(), it.source?.scrobbleId.orEmpty(),
                if (it.uid == uid) player.duration.takeIf { duration -> duration != C.TIME_UNSET } ?: it.song.durationMs
                    else it.song.durationMs,
                when {
                    queue.infinite -> "infinite"
                    queue.mode == PlayMode.REPEAT_ONE -> "single"
                    queue.shuffle -> "ai_random"
                    queue.mode == PlayMode.REPEAT_ALL -> "circulation"
                    else -> "loop"
                })
        }
        listening.setTracks(tracks)
        listening.update(uid, player.currentPosition)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player ?: return
        savePlayback(player)
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.player?.let {
            savePlayback(it)
            sampleListening(it)
        }
        listening.finish(ListeningEnd.Interrupted)
        container.queueStore.finishPlaybackHistory()
        nextTrackPreloader.cancel()
        container.audioAnalysisStore.resetSpectrum()
        container.audioCache.setPlayingSong(null)
        container.audioCache.setNextSong(null)
        serviceScope.cancel()
        container.sleepTimer.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        container.preferencesStore.retainResolved(emptySet())
        super.onDestroy()
    }

    private fun savePlayback(player: Player) {
        val queueStore = container.queueStore
        val uid = player.currentMediaItem?.queueEntryUid ?: return
        val queue = queueStore.queue.value
        val index = if (queue.entries.getOrNull(queue.currentIndex)?.uid == uid) queue.currentIndex
            else queue.entries.indexOfFirst { it.uid == uid }
        if (index < 0) return
        if (index != queue.currentIndex) queueStore.set(queue.withCurrent(index))
        val key = player.currentMediaItem?.localConfiguration?.customCacheKey
        container.preferencesStore.resolved.value[key]?.let { queueStore.updateAudioQuality(uid, it) }
        queueStore.updatePosition(uid, player.currentPosition)
    }

    private fun mediaSourceFactory(): DefaultMediaSourceFactory {
        val audioFactory = container.audioCache.factory { entryKey, audio ->
            loudness.rememberTrack(entryKey, audio.gainDb, audio.peak)
            container.preferencesStore.reportResolved(
                entryKey, audio.songId, audio.level, AudioQuality.fromWire(audio.requestedQuality),
            )
            serviceScope.launch {
                val uid = entryKey.substringAfter('@', "").toLongOrNull()
                container.queueStore.updateAudioQuality(uid, container.preferencesStore.resolved.value[entryKey])
            }
        }
        return DefaultMediaSourceFactory(audioFactory)
            .setLoadErrorHandlingPolicy(SongLoadErrorPolicy())
    }
}

// WHY: SongUnavailable and resource-changed errors are conclusive, so Media3 retry would re-hit NetEase and delay the error surface
@OptIn(UnstableApi::class)
private class SongLoadErrorPolicy : LoadErrorHandlingPolicy {

    private val delegate = DefaultLoadErrorHandlingPolicy()

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (loadErrorInfo.exception.songUnavailable() != null ||
            loadErrorInfo.exception is AudioResourceChangedException
        ) C.TIME_UNSET
        else delegate.getRetryDelayMsFor(loadErrorInfo)

    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        delegate.getMinimumLoadableRetryCount(dataType)

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? =
        delegate.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
}
