package com.niki914.neomusic.feature.infra

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

enum class ArtworkDemand(val rank: Int) {
    PREFETCH(0),
    STANDARD(1),
    FOREGROUND(2),
}

object ArtworkPrefetchLimits {
    const val DETAIL_SONGS = 12
    const val ARTIST_SONGS = 5
    const val SHELF_CARDS = 4
    const val SIMILAR_ARTISTS = 6
    const val SEARCH_RESULTS = 8
    const val PLAYLIST_COVERS = 6
}

object ArtworkUrlPolicy {
    const val PIXEL_SIZE = 1024
    const val AVATAR_PIXEL_SIZE = 400
    private const val NON_SQUARE_AVATAR_FILE = "5639395138885805.jpg"
    private const val SQUARE_AVATAR_FILE = "18686200114669622.jpg"
    private const val HTTPS_PREFIX = "https://"

    fun isHttpsUrl(url: String): Boolean {
        val host = extractHost(url) ?: return false
        return host.isNotEmpty()
    }

    fun isDefaultArtistAvatar(url: String?): Boolean {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val withoutFragment = trimmed.substringBefore('#')
        val withoutQuery = withoutFragment.substringBefore('?')
        val lastComponent = withoutQuery.substringAfterLast('/')
        return lastComponent == NON_SQUARE_AVATAR_FILE || lastComponent == SQUARE_AVATAR_FILE
    }

    fun downloadUrl(canonical: String, pixelSize: Int = PIXEL_SIZE): String {
        if (!storesSizedVariant(canonical)) return canonical
        val fragmentIndex = canonical.indexOf('#')
        val baseAndQuery = if (fragmentIndex >= 0) canonical.substring(0, fragmentIndex) else canonical
        val fragment = if (fragmentIndex >= 0) canonical.substring(fragmentIndex) else ""
        val base = baseAndQuery.substringBefore('?')
        return "$base?param=${pixelSize}y$pixelSize$fragment"
    }

    private fun storesSizedVariant(url: String): Boolean {
        val host = extractHost(url)?.lowercase() ?: return false
        val hostWithoutPort = host.substringBefore(':')
        return hostWithoutPort == "music.126.net" || hostWithoutPort.endsWith(".music.126.net")
    }

    private fun extractHost(url: String): String? {
        if (!url.startsWith(HTTPS_PREFIX, ignoreCase = true)) return null
        val afterScheme = url.substring(HTTPS_PREFIX.length)
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || authority.any { it.isWhitespace() }) return null
        val host = authority.substringAfterLast('@')
        return host.takeIf { it.isNotEmpty() }
    }
}

data class ArtworkEvictionEvent(
    val scope: String,
    val urls: Set<String>,
)

interface ArtworkCachePort {
    val evictions: Flow<ArtworkEvictionEvent>
    fun cachedUrl(url: String, scope: String): String?
    fun cachedFilePath(url: String, scope: String): String?
    @Throws(Exception::class)
    suspend fun fetch(
        url: String,
        scope: String,
        demand: ArtworkDemand,
        maxPixelSize: Int = ArtworkUrlPolicy.PIXEL_SIZE,
    ): String
}

class ScopedArtworkLoader(
    private val sessionScope: SessionScope,
    private val scope: CoroutineScope,
    private val cache: ArtworkCachePort?,
    private val scopeProvider: () -> String?,
    private val isReady: () -> Boolean,
    private val onChange: (Set<String>) -> Unit = {},
    private val onFailure: (String) -> Unit = {},
    private val retryBaseDelayMs: Long = 25L,
    private val retryMaxDelayMs: Long = 200L,
    private val maxReadinessAttempts: Int = 240,
) {
    private val idCounter = MutableStateFlow(0L)
    private val tasks = MutableStateFlow<Map<String, ActiveTask>>(emptyMap())
    private val supersededTasks = MutableStateFlow<Map<Long, Job>>(emptyMap())
    private val pendingState = MutableStateFlow(PendingState())
    private val watcherState = MutableStateFlow<WatcherEntry?>(null)
    private val evictionJob: Job? = cache?.let { port ->
        scope.launch {
            port.evictions.collect { event ->
                if (event.urls.isEmpty()) return@collect
                if (!isReady() || event.scope != scopeProvider()) return@collect
                onChange(event.urls)
            }
        }
    }

    fun close() {
        evictionJob?.cancel()
        cancelWatcher()
    }

    fun cachedUrl(remote: String): String? {
        val owner = scopeProvider() ?: return null
        val port = cache ?: return null
        return port.cachedUrl(remote, owner)
    }

    suspend fun cachedFilePath(remote: String): String? {
        val port = cache ?: return null
        if (!isReady()) return null
        val owner = scopeProvider() ?: return null
        val revision = sessionScope.revision
        if (!sessionScope.isCurrentActive(revision)) return null
        val file = port.cachedFilePath(remote, owner)
        if (!isReady() || !sessionScope.isCurrentActive(revision) || owner != scopeProvider()) return null
        return file
    }

    suspend fun resolveFile(
        remote: String,
        cachedOnly: Boolean = false,
        demand: ArtworkDemand = ArtworkDemand.FOREGROUND,
    ): String? {
        val existing = cachedFilePath(remote)
        if (existing != null) return existing
        val port = cache ?: return null
        if (cachedOnly || !isReady() || !ArtworkUrlPolicy.isHttpsUrl(remote)) return null
        val owner = scopeProvider() ?: return null
        val revision = sessionScope.revision
        if (!sessionScope.isCurrentActive(revision)) return null
        val file = try {
            port.fetch(remote, owner, demand)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch
            return null
        }
        if (!isReady() || !sessionScope.isCurrentActive(revision) || owner != scopeProvider()) return null
        onChange(setOf(remote))
        return file
    }

    fun request(
        urls: List<String>,
        notifyCached: Boolean = true,
        demand: ArtworkDemand = ArtworkDemand.STANDARD,
    ) {
        if (!isReady() || scopeProvider() == null) {
            enqueuePending(urls, notifyCached, demand)
            return
        }
        if (pendingState.value.requests.isNotEmpty()) {
            flushPending()
        }
        startRequests(urls, notifyCached, demand)
    }

    fun flushPending() {
        if (!isReady() || scopeProvider() == null) return
        cancelWatcher()
        val revision = sessionScope.revision
        val snapshot = pendingState.getAndUpdate { PendingState() }
        if (snapshot.requests.isEmpty()) return
        if (snapshot.revision != null && snapshot.revision != revision) return
        val grouped = snapshot.requests.entries
            .groupBy { it.value.demand to it.value.notifyCached }
            .entries
            .sortedByDescending { it.key.first.rank }
        for ((key, entries) in grouped) {
            startRequests(
                urls = entries.map { it.key },
                notifyCached = key.second,
                demand = key.first,
            )
        }
    }

    fun task(url: String): Job? = tasks.value[url]?.job

    fun takePending(into: SessionTaskBag) {
        cancelWatcher()
        pendingState.value = PendingState()
        val activeSnapshot = tasks.getAndUpdate { emptyMap() }
        val supersededSnapshot = supersededTasks.getAndUpdate { emptyMap() }
        for (entry in activeSnapshot.values) {
            into.insert("artwork-${entry.id}", entry.job)
        }
        for ((id, job) in supersededSnapshot) {
            into.insert("artwork-superseded-$id", job)
        }
    }

    private fun enqueuePending(
        urls: List<String>,
        notifyCached: Boolean,
        demand: ArtworkDemand,
    ) {
        val revision = sessionScope.revision
        var added = false
        pendingState.update { current ->
            val base = if (current.revision == revision) current.requests.toMutableMap() else mutableMapOf()
            for (url in urls) {
                if (!ArtworkUrlPolicy.isHttpsUrl(url)) continue
                val existing = base[url]
                if (existing != null) {
                    val upgradedDemand = if (demand.rank > existing.demand.rank) demand else existing.demand
                    base[url] = PendingRequest(upgradedDemand, existing.notifyCached || notifyCached)
                } else {
                    base[url] = PendingRequest(demand, notifyCached)
                }
                added = true
            }
            PendingState(revision = revision, requests = base)
        }
        if (added) {
            ensureReadinessWatcher(revision)
        }
    }

    private fun ensureReadinessWatcher(revision: Long) {
        if (watcherState.value != null || pendingState.value.requests.isEmpty()) return
        val watcherId = nextId()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var intervalMs = retryBaseDelayMs
                for (attempt in 0 until maxReadinessAttempts) {
                    if (sessionScope.revision != revision || pendingState.value.requests.isEmpty()) {
                        return@launch
                    }
                    if (isReady() && scopeProvider() != null) {
                        flushPending()
                        return@launch
                    }
                    delay(intervalMs)
                    intervalMs = minOf(intervalMs * 2L, retryMaxDelayMs)
                }
            } finally {
                watcherState.update { if (it?.id == watcherId) null else it }
            }
        }
        val entry = WatcherEntry(watcherId, job)
        if (watcherState.compareAndSet(null, entry)) {
            job.invokeOnCompletion {
                watcherState.update { if (it?.id == watcherId) null else it }
            }
            job.start()
        } else {
            job.cancel()
        }
    }

    private fun cancelWatcher() {
        val existing = watcherState.getAndUpdate { null }
        existing?.job?.cancel()
    }

    private fun startRequests(
        urls: List<String>,
        notifyCached: Boolean,
        demand: ArtworkDemand,
    ) {
        if (!isReady()) {
            enqueuePending(urls, notifyCached, demand)
            return
        }
        val owner = scopeProvider() ?: run {
            enqueuePending(urls, notifyCached, demand)
            return
        }
        val revision = sessionScope.revision
        val seen = mutableSetOf<String>()
        val cached = mutableSetOf<String>()
        for (url in urls) {
            if (!seen.add(url)) continue
            if (cachedUrl(url) != null) {
                cached.add(url)
                continue
            }
            if (!ArtworkUrlPolicy.isHttpsUrl(url)) continue
            val existing = tasks.value[url]
            if (existing != null) {
                if (demand.rank <= existing.demand.rank) continue
                supersededTasks.update { it + (existing.id to existing.job) }
            }
            val taskId = nextId()
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    load(url, owner, revision, demand)
                } finally {
                    cleanupTask(url, taskId, revision)
                }
            }
            tasks.update { it + (url to ActiveTask(taskId, demand, job)) }
            job.invokeOnCompletion { cleanupTask(url, taskId, revision) }
            job.start()
        }
        if (notifyCached && cached.isNotEmpty()) {
            onChange(cached)
        }
    }

    private fun cleanupTask(url: String, taskId: Long, revision: Long) {
        if (sessionScope.revision != revision) return
        tasks.update { current ->
            if (current[url]?.id == taskId) current - url else current
        }
        supersededTasks.update { current ->
            if (taskId in current) current - taskId else current
        }
    }

    private suspend fun load(
        remote: String,
        owner: String,
        revision: Long,
        demand: ArtworkDemand,
    ) {
        val port = cache ?: return
        if (!sessionScope.isCurrentActive(revision) || owner != scopeProvider()) return
        try {
            port.fetch(remote, owner, demand)
            if (!sessionScope.isCurrentActive(revision) || owner != scopeProvider()) return
            onChange(setOf(remote))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch
            if (sessionScope.isCurrentActive(revision) && owner == scopeProvider() && cachedUrl(remote) == null) {
                onFailure(remote)
            }
        }
    }

    private fun nextId(): Long = idCounter.updateAndGet { it + 1L }

    private data class PendingRequest(
        val demand: ArtworkDemand,
        val notifyCached: Boolean,
    )

    private data class PendingState(
        val revision: Long? = null,
        val requests: Map<String, PendingRequest> = emptyMap(),
    )

    private data class ActiveTask(
        val id: Long,
        val demand: ArtworkDemand,
        val job: Job,
    )

    private data class WatcherEntry(
        val id: Long,
        val job: Job,
    )
}
