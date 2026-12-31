package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.*

interface PlaybackGateway {
    @Throws(Exception::class)
    suspend fun stream(id: Long, quality: AudioQuality, credential: AuthCredential): PlaybackStream
    @Throws(Exception::class)
    suspend fun accompanimentStream(
        id: Long,
        quality: AudioQuality,
        credential: AuthCredential,
    ): PlaybackStream? = null
    @Throws(Exception::class)
    suspend fun downloadSource(id: Long, quality: AudioQuality, credential: AuthCredential): DownloadSource
    @Throws(Exception::class)
    suspend fun downloadTracks(ids: List<Long>, credential: AuthCredential): List<DownloadTrack>
    @Throws(Exception::class)
    suspend fun reportPlaybackStart(trackId: Long, sourceId: Long?, credential: AuthCredential)
    @Throws(Exception::class)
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
