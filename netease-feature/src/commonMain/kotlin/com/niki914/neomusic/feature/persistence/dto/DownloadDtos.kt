package com.niki914.neomusic.feature.persistence.dto

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadCollectionKind
import com.niki914.neomusic.domain.model.DownloadJob
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadTrack
import kotlinx.serialization.Serializable

internal fun decodeAudioQuality(raw: String): AudioQuality =
    AudioQuality.entries.firstOrNull { it.wireValue == raw } ?: AudioQuality.STANDARD

internal fun decodeDownloadCollectionKind(raw: String): DownloadCollectionKind =
    DownloadCollectionKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: DownloadCollectionKind.ALBUM

@Serializable
internal data class DownloadTrackDto(
    val track: TrackDto,
    val albumArtist: String,
    val trackNumber: Int,
    val discNumber: Int,
    val year: Int? = null,
) {
    fun toDomain(): DownloadTrack = DownloadTrack(
        track = track.toDomain(),
        albumArtist = albumArtist,
        trackNumber = trackNumber,
        discNumber = discNumber,
        year = year,
    )
}

internal fun DownloadTrack.toDto(): DownloadTrackDto = DownloadTrackDto(
    track = track.toDto(),
    albumArtist = albumArtist,
    trackNumber = trackNumber,
    discNumber = discNumber,
    year = year,
)

@Serializable
internal data class DownloadRecordDto(
    val metadata: DownloadTrackDto,
    val relativePath: String,
    val lyricsRelativePath: String? = null,
    val quality: String,
    val downloadedAtMs: Long,
    val ownerId: Long? = null,
) {
    fun toDomain(): DownloadRecord = DownloadRecord(
        metadata = metadata.toDomain(),
        relativePath = relativePath,
        lyricsRelativePath = lyricsRelativePath,
        quality = decodeAudioQuality(quality),
        downloadedAtMs = downloadedAtMs,
        ownerId = ownerId,
    )
}

internal fun DownloadRecord.toDto(): DownloadRecordDto = DownloadRecordDto(
    metadata = metadata.toDto(),
    relativePath = relativePath,
    lyricsRelativePath = lyricsRelativePath,
    quality = quality.wireValue,
    downloadedAtMs = downloadedAtMs,
    ownerId = ownerId,
)

@Serializable
internal data class DownloadCollectionDto(
    val kind: String,
    val id: Long,
    val ownerId: Long,
    val title: String,
    val artist: String,
    val orderedTrackIds: List<Long>,
) {
    fun toDomain(): DownloadCollection = DownloadCollection(
        kind = decodeDownloadCollectionKind(kind),
        id = id,
        ownerId = ownerId,
        title = title,
        artist = artist,
        orderedTrackIds = orderedTrackIds,
    )
}

internal fun DownloadCollection.toDto(): DownloadCollectionDto = DownloadCollectionDto(
    kind = kind.name,
    id = id,
    ownerId = ownerId,
    title = title,
    artist = artist,
    orderedTrackIds = orderedTrackIds,
)

@Serializable
internal data class DownloadJobDto(
    val id: String,
    val ownerId: Long,
    val metadata: DownloadTrackDto,
    val requestedQuality: String,
    val actualQuality: String? = null,
    val type: String? = null,
    val expectedSize: Long? = null,
    val stagedFilename: String? = null,
    val destinationRelativePath: String? = null,
    val error: String? = null,
    val cancelled: Boolean = false,
    val isSongSelection: Boolean? = null,
    val sources: Set<String>? = null,
) {
    fun toDomain(): DownloadJob = DownloadJob(
        id = id,
        ownerId = ownerId,
        metadata = metadata.toDomain(),
        requestedQuality = decodeAudioQuality(requestedQuality),
        actualQuality = actualQuality?.let(::decodeAudioQuality),
        type = type,
        expectedSize = expectedSize,
        stagedFilename = stagedFilename,
        destinationRelativePath = destinationRelativePath,
        error = error,
        cancelled = cancelled,
        isSongSelection = isSongSelection,
        sources = sources,
    )
}

internal fun DownloadJob.toDto(): DownloadJobDto = DownloadJobDto(
    id = id,
    ownerId = ownerId,
    metadata = metadata.toDto(),
    requestedQuality = requestedQuality.wireValue,
    actualQuality = actualQuality?.wireValue,
    type = type,
    expectedSize = expectedSize,
    stagedFilename = stagedFilename,
    destinationRelativePath = destinationRelativePath,
    error = error,
    cancelled = cancelled,
    isSongSelection = isSongSelection,
    sources = sources,
)

@Serializable
internal data class DownloadSnapshotDto(
    val records: List<DownloadRecordDto> = emptyList(),
    val collections: List<DownloadCollectionDto> = emptyList(),
    val jobs: List<DownloadJobDto> = emptyList(),
)
