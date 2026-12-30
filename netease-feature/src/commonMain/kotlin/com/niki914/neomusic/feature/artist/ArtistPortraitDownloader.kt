package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkUrlPolicy
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.persistence.PageCacheStore
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.saveJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

internal class ArtistPortraitDownloader(
    private val portraitCache: PageCacheStore,
    private val artworkCache: ArtworkCachePort?,
    private val sessionScope: SessionScope,
    private val scopeProvider: () -> String,
    private val isReadyProvider: () -> Boolean,
    private val onArtworkChanged: (Set<String>) -> Unit,
) {
    private var downloadIdCounter = 0L
    private val downloadTasks = mutableMapOf<String, DownloadEntry>()

    fun clear() {
        downloadTasks.clear()
    }

    fun cachedUrl(remote: String, owner: String): String? =
        artworkCache?.cachedUrl(remote, owner)

    suspend fun cachedFilePath(remote: String, token: Long): String? {
        val port = artworkCache ?: return null
        if (!isReadyProvider() || !sessionScope.isCurrentActive(token)) return null
        val owner = scopeProvider()
        val file = port.cachedFilePath(remote, owner)
        if (!isReadyProvider() || !sessionScope.isCurrentActive(token) || owner != scopeProvider()) {
            return null
        }
        return file
    }

    fun startImageDownload(
        remote: String,
        owner: String,
        token: Long,
        demand: ArtworkDemand,
    ) {
        val port = artworkCache ?: return
        if (!sessionScope.isCurrent(token) || owner != scopeProvider() || !ArtworkUrlPolicy.isHttpsUrl(remote)) {
            return
        }
        if (cachedUrl(remote, owner) != null) {
            onArtworkChanged(setOf(remote))
            return
        }
        val existing = downloadTasks[remote]
        if (existing != null && demand.rank <= existing.demand.rank) {
            return
        }
        val entryId = ++downloadIdCounter
        val job = sessionScope.launchTracked {
            try {
                port.fetch(remote, owner, demand, maxPixelSize = ArtworkUrlPolicy.AVATAR_PIXEL_SIZE)
                if (!sessionScope.isCurrentActive(token) || owner != scopeProvider()) return@launchTracked
                onArtworkChanged(setOf(remote))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch artwork download failure is ignored for portrait prefetch
                return@launchTracked
            } finally {
                if (sessionScope.isCurrent(token) && downloadTasks[remote]?.id == entryId) {
                    downloadTasks.remove(remote)
                }
            }
        }
        downloadTasks[remote] = DownloadEntry(id = entryId, demand = demand, job = job)
    }

    suspend fun saveMetadataSafely(
        owner: String,
        artistId: Long,
        metadata: PortraitMetadata,
    ) {
        try {
            portraitCache.saveJson(owner, artistId.toString(), metadata.toDto(), FeatureJson)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch best-effort portrait cache persistence
            return
        }
    }

    private data class DownloadEntry(
        val id: Long,
        val demand: ArtworkDemand,
        val job: Job,
    )

    companion object {
        const val MAX_CONCURRENT_PORTRAITS = 4
        const val PORTRAIT_TTL_MS = 86_400_000L
        const val NON_RATE_LIMIT_RETRY_DELAY_MS = 15_000L
        val RATE_LIMIT_BACKOFF_SCHEDULE_MS = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L)

        fun isArtistPortrait(url: String): Boolean =
            ArtworkUrlPolicy.isHttpsUrl(url) && !ArtworkUrlPolicy.isDefaultArtistAvatar(url)

        fun isRateLimitedError(error: Throwable): Boolean = when (error) {
            is DomainError.Server -> error.code == -460 || error.code == 429
            is DomainError.Http -> error.statusCode == 429
            else -> false
        }
    }
}
