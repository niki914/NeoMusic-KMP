package com.niki914.neomusic.domain.model

sealed interface DownloadState {
    data object Queued : DownloadState
    data object Waiting : DownloadState
    data class Downloading(val progress: Double) : DownloadState
    data object Processing : DownloadState
    data object Downloaded : DownloadState
    data class Failed(val message: String) : DownloadState

    val isActive: Boolean
        get() = this === Queued || this === Waiting || this is Downloading || this === Processing
}

data class DownloadTrack(
    val track: Track,
    val albumArtist: String,
    val trackNumber: Int,
    val discNumber: Int,
    val year: Int? = null,
)

data class DownloadRecord(
    val metadata: DownloadTrack,
    val relativePath: String,
    val lyricsRelativePath: String? = null,
    val quality: AudioQuality,
    val downloadedAtMs: Long,
    val ownerId: Long? = null,
) {
    val trackId: Long get() = metadata.track.id
    val track: Track get() = metadata.track
}

enum class DownloadCollectionKind { ALBUM, PLAYLIST }

data class DownloadCollection(
    val kind: DownloadCollectionKind,
    val id: Long,
    val ownerId: Long,
    val title: String,
    val artist: String,
    val orderedTrackIds: List<Long>,
) {
    val key: String get() = "${kind.name.lowercase()}:$id"
}

data class DownloadSource(val url: String, val type: String, val quality: AudioQuality, val size: Long? = null)

data class DownloadJob(
    val id: String,
    val ownerId: Long,
    val metadata: DownloadTrack,
    val requestedQuality: AudioQuality,
    val actualQuality: AudioQuality? = null,
    val type: String? = null,
    val expectedSize: Long? = null,
    val stagedFilename: String? = null,
    val destinationRelativePath: String? = null,
    val error: String? = null,
    val cancelled: Boolean = false,
    val isSongSelection: Boolean? = null,
    val sources: Set<String>? = null,
)
