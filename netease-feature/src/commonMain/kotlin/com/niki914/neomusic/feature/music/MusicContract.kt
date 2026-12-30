package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.Track

enum class PlaylistLoadMode {
    REFRESH,
    MORE,
    COMPLETE,
}

data class MusicState(
    val userId: Long? = null,
    val sessionRevision: Long = 0L,
    val restored: Boolean = false,
    val playlists: List<Playlist> = emptyList(),
    val tracks: Map<Long, Track> = emptyMap(),
    val playlistTracks: Map<Long, List<Long>> = emptyMap(),
    val favoritesTrackIds: List<Long> = emptyList(),
    val likedTrackRevision: Int = 0,
    val likedIds: Set<Long> = emptySet(),
    val likedAtMs: Map<Long, Long> = emptyMap(),
    val hasCompleteLikes: Boolean = false,
    val error: String? = null,
    val isLoading: Boolean = false,
    val loadingPlaylists: Set<Long> = emptySet(),
    val playlistErrors: Map<Long, String> = emptyMap(),
    val morePlaylistIds: Set<Long> = emptySet(),
    val wifiQuality: AudioQuality = AudioQuality.LOSSLESS,
    val cellularQuality: AudioQuality = AudioQuality.HIGH,
    val isOffline: Boolean = false,
    val isCellular: Boolean = false,
    val isImmediateCellular: Boolean = false,
) {
    val playbackQuality: AudioQuality
        get() = if (isCellular) cellularQuality else wifiQuality
}

sealed interface MusicIntent {
    data class Activate(
        val session: SavedSession?,
        val refresh: Boolean = true,
        val preservePriorOwnerDiskState: Boolean = false,
    ) : MusicIntent

    data class Invalidate(val preserveDiskState: Boolean = false) : MusicIntent
    data class PurgeDiskState(val ownerId: Long) : MusicIntent
    data object LoadPreferences : MusicIntent
    data class SetWifiQuality(val quality: AudioQuality) : MusicIntent
    data class SetCellularQuality(val quality: AudioQuality) : MusicIntent
    data class ApplyNetworkPath(val isOffline: Boolean, val isCellular: Boolean?) : MusicIntent
    data class Refresh(val force: Boolean = false) : MusicIntent
    data class LoadPlaylist(val id: Long, val force: Boolean = false) : MusicIntent
    data class LoadMorePlaylist(val id: Long) : MusicIntent
    data class CompletePlaylist(val id: Long) : MusicIntent
    data class LoadFavorites(val force: Boolean = false) : MusicIntent
    data class SetLiked(val trackId: Long, val liked: Boolean, val track: Track? = null) : MusicIntent
    data class SetPlaylistSubscribed(val id: Long, val subscribed: Boolean) : MusicIntent
    data class RecordPlaybackStart(val ownerId: String, val trackId: Long, val sourceId: Long?) : MusicIntent
    data class RecordPlaybackDuration(
        val ownerId: String,
        val trackId: Long,
        val sourceId: Long?,
        val sourceType: PlaybackReportSource = PlaybackReportSource.LIST,
        val seconds: Int,
        val endReason: PlaybackReportEndReason = PlaybackReportEndReason.PLAY_END,
        val downloaded: Boolean = false,
    ) : MusicIntent

    data class SavePlaybackReportDraft(
        val ownerId: String,
        val trackId: Long,
        val sourceId: Long?,
        val sourceType: PlaybackReportSource = PlaybackReportSource.LIST,
        val seconds: Int,
        val downloaded: Boolean = false,
    ) : MusicIntent

    data object ClearPlaybackReportDraft : MusicIntent
    data class FlushPlaybackReports(val promoteDraft: Boolean = false) : MusicIntent
}

sealed interface MusicEffect {
    data class PlaylistTracksRemoved(
        val ownerId: Long,
        val playlistId: Long,
        val trackIds: Set<Long>,
    ) : MusicEffect

    data class ArtworkChanged(val urls: Set<String>) : MusicEffect
    data object SessionInvalidated : MusicEffect
    data class QualityChanged(val quality: AudioQuality) : MusicEffect
    data class NetworkQualityChanged(val isCellular: Boolean) : MusicEffect
}
