package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.DownloadTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface DownloadTransportEvent {
    data class Progress(val jobId: String, val fraction: Double) : DownloadTransportEvent
    data class Waiting(val jobId: String) : DownloadTransportEvent
    data class Staged(val jobId: String, val stagedFilename: String) : DownloadTransportEvent
    data class Failed(
        val jobId: String,
        val message: String,
        val isCancelled: Boolean = false,
    ) : DownloadTransportEvent
}

interface DownloadTransport {
    val events: Flow<DownloadTransportEvent>
    @Throws(Exception::class)
    suspend fun activeTransferPolicies(): Map<String, Boolean?>
    @Throws(Exception::class)
    suspend fun startDownload(jobId: String, url: String, allowsCellular: Boolean)
    @Throws(Exception::class)
    suspend fun cancel(jobIds: Set<String>)
    fun invalidate() {}
}

interface BackgroundSessionResumer {
    @Throws(Exception::class)
    suspend fun resume()
}

data class ProcessedAudioResult(
    val relativePath: String,
    val fileExtension: String,
)

interface AudioPostProcessor {
    @Throws(Exception::class)
    suspend fun process(
        jobId: String,
        stagedRelativePath: String,
        declaredType: String,
        metadata: DownloadTrack,
        coverBytes: ByteArray?,
        processingDirRelativePath: String,
    ): ProcessedAudioResult
}

interface BoundedArtworkFetcher {
    @Throws(Exception::class)
    suspend fun fetch(url: String, maxBytes: Int = DEFAULT_MAX_BYTES): ByteArray?

    companion object {
        const val DEFAULT_MAX_BYTES = 20_000_000
    }
}

class CoverArtworkLruCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private data class Entry(val url: String, val bytes: ByteArray)

    private val mutex = Mutex()
    private val entries = mutableListOf<Entry>()
    private var totalBytes: Long = 0L

    suspend fun get(url: String): ByteArray? = mutex.withLock {
        val index = entries.indexOfFirst { it.url == url }
        if (index < 0) return@withLock null
        val hit = entries.removeAt(index)
        entries.add(hit)
        hit.bytes
    }

    suspend fun put(url: String, bytes: ByteArray) = mutex.withLock {
        val size = bytes.size.toLong()
        if (maxEntries <= 0 || maxBytes <= 0L || size > maxBytes) return@withLock
        val existingIndex = entries.indexOfFirst { it.url == url }
        if (existingIndex >= 0) {
            totalBytes -= entries[existingIndex].bytes.size.toLong()
            entries.removeAt(existingIndex)
        }
        entries.add(Entry(url, bytes))
        totalBytes += size
        while ((entries.size > maxEntries || totalBytes > maxBytes) && entries.isNotEmpty()) {
            totalBytes -= entries.removeAt(0).bytes.size.toLong()
        }
    }

    suspend fun clear() = mutex.withLock {
        entries.clear()
        totalBytes = 0L
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 8
        const val DEFAULT_MAX_BYTES = 24L * 1024L * 1024L
    }
}
