package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.*

interface PlaybackGateway {
    suspend fun stream(id: Long, quality: AudioQuality, credential: AuthCredential): PlaybackStream
    suspend fun downloadSource(id: Long, quality: AudioQuality, credential: AuthCredential): DownloadSource
    suspend fun downloadTracks(ids: List<Long>, credential: AuthCredential): List<DownloadTrack>
    suspend fun reportPlaybackStart(trackId: Long, sourceId: Long?, credential: AuthCredential)
    suspend fun reportPlaybackDuration(
        trackId: Long,
        sourceId: Long?,
        sourceType: PlaybackReportSource = PlaybackReportSource.LIST,
        seconds: Int,
        endReason: PlaybackReportEndReason = PlaybackReportEndReason.PLAY_END,
        downloaded: Boolean = false,
        wifi: Boolean,
        credential: AuthCredential,
    )
}
