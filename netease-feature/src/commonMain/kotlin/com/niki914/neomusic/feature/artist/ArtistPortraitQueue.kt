package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.persistence.PageCacheStore
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.loadJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive

internal class ArtistPortraitQueue(
    private val catalogGateway: CatalogGateway,
    private val pageCache: PageCacheStore,
    private val portraitCache: PageCacheStore,
    artworkCache: ArtworkCachePort?,
    private val sessionScope: SessionScope,
    private val clock: FeatureClock,
    private val scopeProvider: () -> String,
    private val isReadyProvider: () -> Boolean,
    private val credentialProvider: () -> AuthCredential?,
    private val knownPortraitUrlProvider: (Long) -> String?,
    private val onStateChanged: (Map<Long, PortraitMetadata>, Map<Long, String>) -> Unit,
    onArtworkChanged: (Set<String>) -> Unit,
) {
    private val downloader = ArtistPortraitDownloader(
        portraitCache = portraitCache,
        artworkCache = artworkCache,
        sessionScope = sessionScope,
        scopeProvider = scopeProvider,
        isReadyProvider = isReadyProvider,
        onArtworkChanged = onArtworkChanged,
    )

    private var metadataMap = mutableMapOf<Long, PortraitMetadata>()
    private var filesMap = mutableMapOf<Long, String>()
    private var artistIdsByUrl: MutableMap<String, MutableSet<Long>>? = null

    private var consumerIdCounter = 0L
    private val waiters = mutableMapOf<Long, MutableMap<Long, CompletableDeferred<Unit>>>()
    private val queue = mutableListOf<Long>()
    private val tasks = mutableMapOf<Long, Job>()
    private val pendingSaves = MutableStateFlow<Set<Job>>(emptySet())
    private val retryAfterMs = mutableMapOf<Long, Long>()
    private var metadataRetryAfterMs: Long? = null
    private var metadataBackoffStep = 0

    fun snapshotMetadata(): Map<Long, PortraitMetadata> = metadataMap.toMap()

    fun snapshotFiles(): Map<Long, String> = filesMap.toMap()

    suspend fun flushPendingSaves() {
        while (true) {
            val snapshot = pendingSaves.value
            if (snapshot.isEmpty()) break
            for (job in snapshot) {
                job.join()
            }
        }
    }

    fun reset() {
        val pendingWaiters = waiters.values.flatMap { it.values }
        waiters.clear()
        queue.clear()
        tasks.clear()
        pendingSaves.value = emptySet()
        downloader.clear()
        metadataMap.clear()
        filesMap.clear()
        artistIdsByUrl = null
        retryAfterMs.clear()
        metadataRetryAfterMs = null
        metadataBackoffStep = 0
        for (waiter in pendingWaiters) {
            waiter.complete(Unit)
        }
    }

    fun libraryPortraitFile(artistId: Long): String? {
        val metadata = metadataMap[artistId]
        val known = knownPortraitUrlProvider(artistId)
        if (known != null && metadata?.url != known) return null
        return filesMap[artistId]
    }

    fun recordKnownPortraits(artists: List<ArtistRef>, expectedRevision: Long) {
        if (!sessionScope.isCurrent(expectedRevision) || !isReadyProvider()) return
        val now = clock.nowEpochMillis()
        val owner = scopeProvider()
        val toPersist = mutableListOf<Pair<Long, PortraitMetadata>>()
        var changed = false
        for (artist in artists) {
            val url = artist.artworkUrl ?: continue
            if (artist.id <= 0L || !ArtistPortraitDownloader.isArtistPortrait(url)) continue
            if (metadataMap[artist.id]?.url != url) {
                val metadata = PortraitMetadata(url = url, checkedAtMs = now)
                metadataMap[artist.id] = metadata
                artistIdsByUrl = null
                val cached = downloader.cachedUrl(url, owner)
                if (cached != null) filesMap[artist.id] = cached else filesMap.remove(artist.id)
                toPersist.add(artist.id to metadata)
                changed = true
            } else if (filesMap[artist.id] == null) {
                val cached = downloader.cachedUrl(url, owner)
                if (cached != null) {
                    filesMap[artist.id] = cached
                    changed = true
                }
            }
        }
        if (changed) publishState()
        if (toPersist.isEmpty()) return
        launchMetadataSave {
            for ((id, metadata) in toPersist) {
                if (!sessionScope.isCurrentActive(expectedRevision)) return@launchMetadataSave
                downloader.saveMetadataSafely(owner, id, metadata)
            }
        }
    }

    suspend fun prepare(artistId: Long) {
        if (artistId <= 0L || !isReadyProvider() || !currentCoroutineContext().isActive) return
        if (libraryPortraitFile(artistId) != null) return
        val owner = scopeProvider()
        val known = knownPortraitUrlProvider(artistId)
        val remote = known ?: metadataMap[artistId]?.url
        if (remote != null) {
            val cached = downloader.cachedUrl(remote, owner)
            if (cached != null) {
                if (metadataMap[artistId]?.url != remote) {
                    metadataMap[artistId] = PortraitMetadata(url = remote, checkedAtMs = clock.nowEpochMillis())
                    artistIdsByUrl = null
                }
                filesMap[artistId] = cached
                publishState()
                return
            }
            if (known != null && metadataMap[artistId]?.url != remote) {
                val metadata = PortraitMetadata(url = remote, checkedAtMs = clock.nowEpochMillis())
                filesMap.remove(artistId)
                metadataMap[artistId] = metadata
                artistIdsByUrl = null
                publishState()
                val revision = sessionScope.revision
                launchMetadataSave {
                    if (!sessionScope.isCurrentActive(revision)) return@launchMetadataSave
                    downloader.saveMetadataSafely(owner, artistId, metadata)
                }
            }
            downloader.startImageDownload(remote, owner, sessionScope.revision, ArtworkDemand.FOREGROUND)
            return
        }

        val token = sessionScope.revision
        if (!sessionScope.isCurrentActive(token)) return
        val consumerId = ++consumerIdCounter
        val waiter = CompletableDeferred<Unit>()
        if (artistId !in tasks) {
            queue.remove(artistId)
            queue.add(artistId)
        }
        waiters.getOrPut(artistId) { mutableMapOf() }[consumerId] = waiter
        startRequests()
        try {
            waiter.await()
        } catch (error: CancellationException) {
            cancelConsumer(artistId, consumerId, token)
            throw error
        }
    }

    suspend fun restoreCachedPortrait(artistId: Long, expectedRevision: Long): String? {
        if (!isReadyProvider() || !sessionScope.isCurrent(expectedRevision)) return null
        libraryPortraitFile(artistId)?.let { return it }
        val known = knownPortraitUrlProvider(artistId)
        val metadata = if (known != null) {
            PortraitMetadata(url = known, checkedAtMs = clock.nowEpochMillis())
        } else {
            try {
                savedPortraitMetadata(artistId, expectedRevision)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch cache lookup failure degrades to null
                null
            }
        }
        val remote = metadata?.url ?: return null
        if (!sessionScope.isCurrent(expectedRevision)) return null
        val file = downloader.cachedFilePath(remote, expectedRevision) ?: return null
        if (!sessionScope.isCurrent(expectedRevision) || knownPortraitUrlProvider(artistId) != known) {
            return null
        }
        metadataMap[artistId] = metadata
        filesMap[artistId] = file
        artistIdsByUrl = null
        publishState()
        return file
    }

    fun onArtworkChanged(urls: Set<String>) {
        val index = ensureReverseIndex()
        val owner = scopeProvider()
        var changed = false
        for (remote in urls) {
            val ids = index[remote] ?: continue
            val cached = downloader.cachedUrl(remote, owner)
            for (id in ids) {
                if (cached != null) {
                    if (filesMap[id] != cached) {
                        filesMap[id] = cached
                        changed = true
                    }
                } else if (filesMap.remove(id) != null) {
                    changed = true
                }
            }
        }
        if (changed) publishState()
    }

    private fun cancelConsumer(artistId: Long, consumerId: Long, token: Long) {
        if (!sessionScope.isCurrent(token)) return
        val group = waiters[artistId] ?: return
        val deferred = group.remove(consumerId) ?: return
        deferred.complete(Unit)
        if (group.isEmpty()) {
            waiters.remove(artistId)
            if (artistId !in tasks) {
                queue.removeAll { it == artistId }
            }
        }
    }

    private fun startRequests() {
        while (tasks.size < ArtistPortraitDownloader.MAX_CONCURRENT_PORTRAITS && queue.isNotEmpty()) {
            val artistId = queue.removeAt(queue.lastIndex)
            val token = sessionScope.revision
            val job = sessionScope.launchTracked {
                try {
                    while (true) {
                        val previousUrl = knownPortraitUrlProvider(artistId)
                        resolveLibraryPortrait(artistId, token)
                        if (!sessionScope.isCurrent(token)) return@launchTracked
                        val updatedUrl = knownPortraitUrlProvider(artistId)
                        if (waiters[artistId] == null || updatedUrl == null || updatedUrl == previousUrl) {
                            break
                        }
                        retryAfterMs.remove(artistId)
                    }
                } finally {
                    if (sessionScope.isCurrent(token)) {
                        tasks.remove(artistId)
                        val completed = waiters.remove(artistId)?.values.orEmpty()
                        for (waiter in completed) {
                            waiter.complete(Unit)
                        }
                        startRequests()
                    }
                }
            }
            tasks[artistId] = job
        }
    }

    private suspend fun savedPortraitMetadata(artistId: Long, token: Long): PortraitMetadata? {
        metadataMap[artistId]?.let { return it }
        val owner = scopeProvider()
        val saved = try {
            portraitCache.loadJson<PortraitMetadataDto>(owner, artistId.toString(), FeatureJson)?.toDomain()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch portrait cache miss falls back to page cache
            null
        }
        checkCurrent(token)
        if (saved != null) return saved
        val page = try {
            pageCache.loadJson<ArtistPageDto>(owner, "artist:$artistId", FeatureJson)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch artist page cache miss returns null
            null
        }
        checkCurrent(token)
        val artist = page?.detail?.artist?.takeIf { it.id == artistId } ?: return null
        val url = artist.artworkUrl?.takeIf { ArtistPortraitDownloader.isArtistPortrait(it) } ?: return null
        return PortraitMetadata(url = url, checkedAtMs = clock.nowEpochMillis())
    }

    private suspend fun resolveLibraryPortrait(artistId: Long, token: Long) {
        val owner = scopeProvider()
        val credential = credentialProvider()
        try {
            checkCurrent(token)
            val now = clock.nowEpochMillis()
            val known = knownPortraitUrlProvider(artistId)
            val perArtistRetry = retryAfterMs[artistId]
            if (perArtistRetry != null && perArtistRetry > now && (known == null || known == metadataMap[artistId]?.url)) {
                return
            }
            val metadata: PortraitMetadata
            val shouldPersist: Boolean
            if (known != null) {
                metadata = PortraitMetadata(url = known, checkedAtMs = now)
                shouldPersist = metadataMap[artistId]?.url != known
            } else {
                val saved = savedPortraitMetadata(artistId, token)
                val cached = saved?.url?.let { remote ->
                    val path = downloader.cachedFilePath(remote, token)
                    checkCurrent(token)
                    path
                }
                val currentNow = clock.nowEpochMillis()
                val globalRetry = metadataRetryAfterMs
                if (saved != null && (cached != null || currentNow - saved.checkedAtMs < ArtistPortraitDownloader.PORTRAIT_TTL_MS)) {
                    metadata = saved
                    shouldPersist = false
                } else if (globalRetry != null && globalRetry > currentNow) {
                    if (saved?.url != null) {
                        metadata = saved
                        shouldPersist = false
                    } else {
                        return
                    }
                } else {
                    val fetchedUrl = try {
                        catalogGateway.artistPortraitUrl(artistId, credential)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) { // githooks:ignore bare-catch rate-limit check requires intercepting gateway errors
                        if (ArtistPortraitDownloader.isRateLimitedError(error)) {
                            checkCurrent(token)
                            val schedule = ArtistPortraitDownloader.RATE_LIMIT_BACKOFF_SCHEDULE_MS
                            val step = metadataBackoffStep.coerceAtMost(schedule.lastIndex)
                            val delayMs = schedule[step]
                            metadataBackoffStep = (metadataBackoffStep + 1).coerceAtMost(schedule.lastIndex)
                            metadataRetryAfterMs = clock.nowEpochMillis() + delayMs
                        }
                        throw error
                    }
                    checkCurrent(token)
                    metadataBackoffStep = 0
                    metadataRetryAfterMs = null
                    metadata = PortraitMetadata(
                        url = fetchedUrl?.takeIf { ArtistPortraitDownloader.isArtistPortrait(it) },
                        checkedAtMs = clock.nowEpochMillis(),
                    )
                    shouldPersist = true
                }
            }
            if (metadataMap[artistId]?.url != metadata.url) filesMap.remove(artistId)
            metadataMap[artistId] = metadata
            artistIdsByUrl = null
            publishState()
            if (shouldPersist) {
                downloader.saveMetadataSafely(owner, artistId, metadata)
                checkCurrent(token)
            }
            val remote = metadata.url ?: return
            val cached = downloader.cachedUrl(remote, owner)
            if (cached != null) {
                if (filesMap[artistId] != cached) {
                    filesMap[artistId] = cached
                    publishState()
                }
            } else {
                downloader.startImageDownload(remote, owner, token, ArtworkDemand.FOREGROUND)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch portrait lookup failures trigger backoff without crashing workers
            if (!sessionScope.isCurrentActive(token)) return
            sessionScope.reportAuthError(error, token, signedIn = credential != null)
            if (!ArtistPortraitDownloader.isRateLimitedError(error)) {
                retryAfterMs[artistId] = clock.nowEpochMillis() + ArtistPortraitDownloader.NON_RATE_LIMIT_RETRY_DELAY_MS
            }
        }
    }

    private fun launchMetadataSave(block: suspend () -> Unit) {
        val job = sessionScope.launchTracked {
            block()
        }
        pendingSaves.update { it + job }
        job.invokeOnCompletion { pendingSaves.update { current -> current - job } }
    }

    private fun ensureReverseIndex(): Map<String, Set<Long>> {
        artistIdsByUrl?.let { return it }
        val built = mutableMapOf<String, MutableSet<Long>>()
        for ((id, metadata) in metadataMap) {
            val remote = metadata.url ?: continue
            built.getOrPut(remote) { mutableSetOf() }.add(id)
        }
        artistIdsByUrl = built
        return built
    }

    private suspend fun checkCurrent(token: Long) {
        if (!sessionScope.isCurrentActive(token)) {
            throw CancellationException("Artist session changed")
        }
    }

    private fun publishState() {
        onStateChanged(snapshotMetadata(), snapshotFiles())
    }
}
