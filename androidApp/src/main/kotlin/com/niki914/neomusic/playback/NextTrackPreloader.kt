package com.niki914.neomusic.playback

import android.content.Context
import android.os.SystemClock
import android.util.Log // githooks:ignore log-api
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import coil3.imageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Size
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.model.AudioQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

@OptIn(UnstableApi::class)
internal class NextTrackPreloader(
    context: Context,
    private val audioCache: PlaybackAudioCache,
    private val preferences: PlaybackPreferencesStore,
    private val scope: CoroutineScope,
    private val prefetchLyrics: (MediaItem) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private var target: Target? = null
    private var task: AudioPreloadTask? = null
    private var job: Job? = null
    private var retryAt = 0L
    private var coverTarget: String? = null
    private var coverJob: Job? = null
    private var coverRetryAt = 0L

    fun update(player: Player) {
        val index = player.nextMediaItemIndex
        val item = if (index != C.INDEX_UNSET && index != player.currentMediaItemIndex) {
            player.getMediaItemAt(index)
        } else null
        val songId = item?.mediaId?.toLongOrNull()
        audioCache.setNextSong(songId)
        val active = player.playWhenReady && player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED
        updateCover(
            item?.mediaMetadata?.artworkUri?.toString()?.takeIf { active && it.isNotEmpty() },
            player.playbackState == Player.STATE_READY,
        )
        val next = if (active && item != null) {
            songId?.let {
                Target(player.currentMediaItem?.queueEntryUid, item.queueEntryUid, it, preferences.currentQuality(), audioCache.owner())
            }
        } else null
        if (next == target) return
        cancelAudio()
        if (next == null || player.playbackState != Player.STATE_READY ||
            SystemClock.elapsedRealtime() < retryAt
        ) return
        target = next
        item?.let(prefetchLyrics)
        val operation = AudioPreloadTask()
        task = operation
        Log.i(Tag, "开始预缓存下一首 song=${next.songId}") // githooks:ignore log-api
        job = scope.launch {
            try {
                runInterruptible(Dispatchers.IO) {
                    audioCache.preload(next.songId, next.quality, next.owner, operation)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(Tag, "下一首预缓存未完成 song=${next.songId}，稍后重试", error) // githooks:ignore log-api
                if (task === operation) {
                    target = null
                    retryAt = SystemClock.elapsedRealtime() + 5_000
                }
            }
        }
    }

    fun cancel() {
        cancelAudio()
        coverJob?.cancel()
        coverJob = null
        coverTarget = null
    }

    private fun updateCover(cover: String?, ready: Boolean) {
        if (cover == coverTarget) return
        coverJob?.cancel()
        coverJob = null
        coverTarget = null
        if (cover == null || !ready || SystemClock.elapsedRealtime() < coverRetryAt) return
        coverTarget = cover
        coverJob = scope.launch {
            try {
                for (size in listOf(Size(ThumbnailPx, ThumbnailPx), Size.ORIGINAL)) {
                    val result = appContext.imageLoader.execute(
                        ImageRequest.Builder(appContext)
                            .data(cover)
                            .size(size)
                            .allowHardware(false)
                            .build(),
                    )
                    if (result is ErrorResult) throw result.throwable
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(Tag, "下一首封面预缓存未完成，稍后重试", error) // githooks:ignore log-api
                coverTarget = null
                coverRetryAt = SystemClock.elapsedRealtime() + 5_000
            }
        }
    }

    private fun cancelAudio() {
        task?.cancel()
        job?.cancel()
        task = null
        job = null
        target = null
    }

    private data class Target(
        val currentUid: Long?,
        val nextUid: Long?,
        val songId: Long,
        val quality: AudioQuality,
        val owner: Long,
    )

    private companion object {
        const val Tag = "NextTrackPreloader"
        const val ThumbnailPx = 96
    }
}
