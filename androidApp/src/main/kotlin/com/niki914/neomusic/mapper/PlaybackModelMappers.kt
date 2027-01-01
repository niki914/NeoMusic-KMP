package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.AudioQuality as UiAudioQuality
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.SongAudio
import com.niki914.neomusic.domain.model.AudioQuality as DomainAudioQuality
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.domain.model.Track
import kotlin.math.roundToLong

fun Track.toCirroSong(): Song {
    val artistRefs = artists.orEmpty()
    return Song(
        id = id,
        name = title,
        artists = if (artistRefs.isNotEmpty()) {
            artistRefs.map { it.name }
        } else if (artist.isNotBlank()) {
            listOf(artist)
        } else {
            emptyList()
        },
        album = album,
        cover = artworkUrl.orEmpty(),
        durationMs = (durationSeconds * 1000.0).roundToLong().coerceAtLeast(0L),
        fee = 0,
        albumId = albumId ?: 0L,
        artistIds = artistRefs.map { it.id }.ifEmpty {
            if (artist.isNotBlank()) listOf(0L) else emptyList()
        },
        playable = !unavailable,
        explicit = false,
        albumExplicit = false,
    )
}

fun PlaybackStream.toSongAudio(nowMs: Long): SongAudio = SongAudio(
    url = url,
    level = quality.toUiAudioQuality().wire,
    type = fileExtension.orEmpty(),
    sizeBytes = byteCount ?: 0L,
    expiresInSeconds = ((expiresAtMs - nowMs) / 1000L).coerceAtLeast(0L),
    gainDb = null,
    peak = null,
    md5 = checksum.orEmpty(),
)

fun DomainAudioQuality.toUiAudioQuality(): UiAudioQuality = when (this) {
    DomainAudioQuality.STANDARD -> UiAudioQuality.STANDARD
    DomainAudioQuality.HIGH -> UiAudioQuality.EXHIGH
    DomainAudioQuality.LOSSLESS -> UiAudioQuality.LOSSLESS
    DomainAudioQuality.HI_RES -> UiAudioQuality.HIRES
}

fun UiAudioQuality.toDomainAudioQuality(): DomainAudioQuality = when (this) {
    UiAudioQuality.STANDARD, UiAudioQuality.HIGHER -> DomainAudioQuality.STANDARD
    UiAudioQuality.EXHIGH -> DomainAudioQuality.HIGH
    UiAudioQuality.LOSSLESS -> DomainAudioQuality.LOSSLESS
    UiAudioQuality.HIRES, UiAudioQuality.JY_EFFECT, UiAudioQuality.SKY,
    UiAudioQuality.JY_MASTER, UiAudioQuality.VIVID -> DomainAudioQuality.HI_RES
    UiAudioQuality.DOLBY -> DomainAudioQuality.HI_RES
}

fun QueueSource?.toPlaybackReportSource(): PlaybackReportSource =
    if (this?.scrobbleSource == "album") PlaybackReportSource.ALBUM else PlaybackReportSource.LIST

fun QueueSource?.toPlaybackReportSourceId(): Long? =
    this?.scrobbleId?.toLongOrNull()?.takeIf { it > 0L }
