package com.niki914.neomusic.android

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.feature.download.AudioPostProcessor
import com.niki914.neomusic.feature.download.DownloadTransport
import com.niki914.neomusic.feature.download.DownloadTransportEvent
import com.niki914.neomusic.feature.download.ProcessedAudioResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

object NoOpDownloadTransport : DownloadTransport {
    override val events: Flow<DownloadTransportEvent> = emptyFlow()

    override suspend fun activeTransferPolicies(): Map<String, Boolean?> = emptyMap()

    override suspend fun startDownload(jobId: String, url: String, allowsCellular: Boolean) = Unit

    override suspend fun cancel(jobIds: Set<String>) = Unit
}

object NoOpAudioPostProcessor : AudioPostProcessor {
    override suspend fun process(
        jobId: String,
        stagedRelativePath: String,
        declaredType: String,
        metadata: DownloadTrack,
        coverBytes: ByteArray?,
        processingDirRelativePath: String,
    ): ProcessedAudioResult =
        throw DomainError.Unavailable("Downloads are disabled in this build")
}
