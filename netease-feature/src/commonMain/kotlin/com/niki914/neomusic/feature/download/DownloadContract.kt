package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.SavedSession

data class DownloadedStorageSummary(
    val trackCount: Int = 0,
    val totalBytes: Long = 0L,
)

data class DownloadStoreState(
    val states: Map<Long, DownloadState> = emptyMap(),
    val records: Map<Long, DownloadRecord> = emptyMap(),
    val availableFileIds: Set<Long> = emptySet(),
    val downloadedStorage: DownloadedStorageSummary = DownloadedStorageSummary(),
    val collections: Map<String, DownloadCollection> = emptyMap(),
    val isRestored: Boolean = false,
    val storageRestoreError: String? = null,
    val error: String? = null,
    val userId: Long? = null,
    val quality: AudioQuality = AudioQuality.LOSSLESS,
    val allowsCellular: Boolean = true,
    val nonCellularPathUnavailable: Boolean = false,
    val sessionRevision: Long = 0L,
) {
    fun presentationState(trackId: Long): DownloadState? {
        val raw = states[trackId] ?: return null
        return presentationState(raw)
    }

    fun presentationState(state: DownloadState): DownloadState {
        if (allowsCellular || !nonCellularPathUnavailable) return state
        return when (state) {
            DownloadState.Queued, is DownloadState.Downloading -> DownloadState.Waiting
            else -> state
        }
    }
}

sealed interface DownloadIntent {
    data object Restore : DownloadIntent
    data class ActivateSession(val session: SavedSession?) : DownloadIntent
    data class SetQuality(val quality: AudioQuality) : DownloadIntent
    data class SetAllowsCellular(val allowsCellular: Boolean) : DownloadIntent
    data class UpdateNonCellularPath(val unavailable: Boolean) : DownloadIntent
    data class EnqueueTracks(val trackIds: List<Long>, val localPlaylistId: String? = null) : DownloadIntent
    data class EnqueueAlbum(val albumId: Long) : DownloadIntent
    data class EnqueuePlaylist(val playlistId: Long) : DownloadIntent
    data class StopCollection(val key: String) : DownloadIntent
    data class RemoveCollection(val key: String) : DownloadIntent
    data class StopTrackSelection(val trackIds: List<Long>, val localPlaylistId: String? = null) : DownloadIntent
    data class StopTracks(val trackIds: List<Long>) : DownloadIntent
    data class RemoveTracks(val trackIds: List<Long>) : DownloadIntent
    data class PlaylistTracksRemoved(val key: String, val trackIds: Set<Long>) : DownloadIntent
    data object ReconcileFiles : DownloadIntent
    data object RefreshDownloadedStorage : DownloadIntent
}

sealed interface DownloadEffect {
    data class RecordsRemoved(val records: List<DownloadRecord>) : DownloadEffect
    data class FilesRemoved(val paths: List<String>) : DownloadEffect
    data class FileCommitted(val relativePath: String) : DownloadEffect
    data object RecordsChanged : DownloadEffect
    data class ProgressChanged(val trackId: Long) : DownloadEffect
    data class ErrorOccurred(val message: String) : DownloadEffect
}
