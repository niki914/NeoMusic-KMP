package com.niki914.neomusic.playback

import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.niki914.neomusic.data.SongUnavailableException
import com.niki914.neomusic.data.model.QueueEntry
import com.niki914.neomusic.data.model.Song

// WHY: NetEase direct URLs carry expi around 1200 seconds, so queue entries defer URL resolution to read time
internal const val SongScheme = "neomusic"
internal const val SongHost = "song"

fun songUri(songId: Long): Uri = Uri.parse("neomusic://song/$songId")

internal fun Uri.songIdOrNull(): Long? =
    if (scheme == SongScheme && authority == SongHost) lastPathSegment?.toLongOrNull() else null

private const val QueueEntryUidKey = "com.niki914.neomusic.queue_entry_uid"

val MediaItem.queueEntryUid: Long?
    get() = mediaMetadata.extras?.let { extras ->
        if (extras.containsKey(QueueEntryUidKey)) extras.getLong(QueueEntryUidKey) else null
    }

@OptIn(UnstableApi::class)
internal val MediaItem.explicit: Boolean
    get() = mediaMetadata.extras?.getLong(MediaConstants.EXTRAS_KEY_IS_EXPLICIT) ==
        MediaConstants.EXTRAS_VALUE_ATTRIBUTE_PRESENT

fun QueueEntry.toMediaItem(): MediaItem = song.toMediaItem(uid)

@OptIn(UnstableApi::class)
internal fun Song.toMediaItem(queueEntryUid: Long): MediaItem = MediaItem.Builder()
    .setMediaId(id.toString())
    .setUri(songUri(id))
    .setCustomCacheKey("$id@$queueEntryUid")
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setExtras(Bundle().apply {
                putLong(QueueEntryUidKey, queueEntryUid)
                if (explicit) putLong(
                    MediaConstants.EXTRAS_KEY_IS_EXPLICIT,
                    MediaConstants.EXTRAS_VALUE_ATTRIBUTE_PRESENT,
                )
            })
            .setTitle(name)
            .setArtist(artistText)
            .setAlbumTitle(album)
            // WHY: Media3 1.11 setDurationMs accepts null or >= 0 only and throws on negative TIME_UNSET
            .setDurationMs(durationMs.takeIf { it > 0 })
            .apply { if (cover.isNotEmpty()) setArtworkUri(cover.toUri()) }
            .build()
    )
    .build()

fun itemUid(timeline: Timeline, periodUid: Any?): Long? {
    if (periodUid == null || timeline.getIndexOfPeriod(periodUid) == C.INDEX_UNSET) return null
    val period = timeline.getPeriodByUid(periodUid, Timeline.Period())
    return timeline.getWindow(period.windowIndex, Timeline.Window()).mediaItem.queueEntryUid
}

// WHY: Media3 wraps data-source exceptions in layers, so lookup scans the full cause chain
internal fun Throwable.songUnavailable(): SongUnavailableException? {
    var cause: Throwable? = this
    while (cause != null) {
        if (cause is SongUnavailableException) return cause
        cause = cause.cause
    }
    return null
}
