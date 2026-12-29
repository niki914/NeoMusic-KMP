package com.niki914.neomusic.protocol.lyrics

import com.niki914.neomusic.domain.gateway.LyricsProvider
import com.niki914.neomusic.domain.lyrics.LyricsTtmlParser
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.protocol.transport.createNeteaseHttpEngine
import com.niki914.neomusic.protocol.transport.currentTimeMillis
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

class AmllLyricsClient(
    engine: HttpClientEngine? = null,
    private val cacheStore: AmllLyricsCacheStore = NoOpAmllLyricsCacheStore,
    private val mirrorUrlBuilders: List<(Long) -> String> = DEFAULT_MIRRORS,
    private val clockMillis: () -> Long = ::currentTimeMillis,
    private val requestTimeoutMs: Long = DEFAULT_REQUEST_TIMEOUT_MS,
    private val negativeTtlMs: Long = DEFAULT_NEGATIVE_TTL_MS,
    private val transientCooldownTtlMs: Long = DEFAULT_TRANSIENT_COOLDOWN_TTL_MS,
) : LyricsProvider, AutoCloseable {
    override val id: String = PROVIDER_ID

    private val ownsEngine = engine == null
    private val resolvedEngine: HttpClientEngine = engine ?: createNeteaseHttpEngine()
    private val httpClient = HttpClient(resolvedEngine) {
        followRedirects = true
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = requestTimeoutMs
            connectTimeoutMillis = requestTimeoutMs
            socketTimeoutMillis = requestTimeoutMs
        }
    }
    private val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val memoryHits = LinkedHashMap<Long, LyricDocument>()
    private val memoryMisses = HashMap<Long, Long>()
    private val inFlight = HashMap<Long, InFlightEntry>()
    private var nextEntryId = 0L
    private var nextWaiterId = 0L
    private var transientCooldownUntilMs: Long? = null
    private var sawOfflineRead = false
    private var didLoadMissIndex = false
    @Volatile
    private var closed = false

    private class InFlightEntry(
        val id: Long,
        var job: Job? = null,
        val waiters: MutableMap<Long, CompletableDeferred<LyricDocument?>>,
    )

    private sealed interface FetchOutcome {
        data class Hit(val bytes: ByteArray, val document: LyricDocument) : FetchOutcome
        data object NotFound : FetchOutcome
        data object TransientFailure : FetchOutcome
        data object Cancelled : FetchOutcome
    }

    override fun close() {
        closed = true
        fetchScope.cancel()
        httpClient.close()
        if (ownsEngine) {
            resolvedEngine.close()
        }
    }

    suspend fun resetTransientCooldown() {
        mutex.withLock {
            transientCooldownUntilMs = null
        }
    }

    override suspend fun fetchWordTimedLyrics(trackId: Long, cachedOnly: Boolean): LyricDocument? {
        if (trackId <= 0L || closed) return null
        mutex.withLock {
            cachedInMemory(trackId)?.let { return it }
        }
        loadStoredHit(trackId)?.let { doc ->
            mutex.withLock { rememberHit(doc, trackId) }
            return doc
        }
        if (cachedOnly) {
            mutex.withLock { sawOfflineRead = true }
            return null
        }
        ensureMissIndexLoaded()
        val nowMs = clockMillis()
        val (waiterId, deferred) = mutex.withLock {
            if (sawOfflineRead) {
                sawOfflineRead = false
                transientCooldownUntilMs = null
            }
            val missedAt = memoryMisses[trackId]
            if (missedAt != null && nowMs - missedAt < negativeTtlMs) {
                return null
            }
            val cooldownUntil = transientCooldownUntilMs
            if (cooldownUntil != null) {
                if (nowMs < cooldownUntil) return null
                transientCooldownUntilMs = null
            }
            if (closed || !fetchScope.isActive || !currentCoroutineContext().isActive) return null
            enqueueWaiterLocked(trackId)
        }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                cancelWaiter(trackId, waiterId)
            }
            throw e
        }
    }

    private suspend fun ensureMissIndexLoaded() {
        val needsLoad = mutex.withLock { !didLoadMissIndex }
        if (!needsLoad) return
        val stored = cacheStore.loadMisses()
        val nowMs = clockMillis()
        mutex.withLock {
            if (didLoadMissIndex) return
            didLoadMissIndex = true
            for ((id, timestampMs) in stored) {
                if (nowMs - timestampMs < negativeTtlMs) {
                    memoryMisses[id] = timestampMs
                }
            }
        }
    }

    private fun enqueueWaiterLocked(trackId: Long): Pair<Long, CompletableDeferred<LyricDocument?>> {
        val waiterId = ++nextWaiterId
        val deferred = CompletableDeferred<LyricDocument?>()
        val existing = inFlight[trackId]
        if (existing != null) {
            existing.waiters[waiterId] = deferred
            return waiterId to deferred
        }
        val entryId = ++nextEntryId
        val entry = InFlightEntry(
            id = entryId,
            waiters = linkedMapOf(waiterId to deferred),
        )
        inFlight[trackId] = entry
        entry.job = fetchScope.launch(start = CoroutineStart.ATOMIC) {
            runFetch(trackId, entryId)
        }
        return waiterId to deferred
    }

    private suspend fun cancelWaiter(trackId: Long, waiterId: Long) {
        val jobToCancel = mutex.withLock {
            val entry = inFlight[trackId] ?: return
            if (entry.waiters.remove(waiterId) == null) return
            if (entry.waiters.isEmpty()) {
                inFlight.remove(trackId)
                entry.job
            } else {
                null
            }
        }
        jobToCancel?.cancel()
    }

    private suspend fun runFetch(trackId: Long, entryId: Long) {
        val outcome = downloadWordTimedTtml(trackId)
        var bytesToSave: ByteArray? = null
        var missesToSave: Map<Long, Long>? = null
        var waitersToResume: List<CompletableDeferred<LyricDocument?>> = emptyList()
        var result: LyricDocument? = null

        try {
            withContext(NonCancellable) {
                mutex.withLock {
                    val current = inFlight[trackId] ?: return@withLock
                    if (current.id != entryId) return@withLock
                    inFlight.remove(trackId)
                    waitersToResume = current.waiters.values.toList()
                    when (outcome) {
                        is FetchOutcome.Hit -> {
                            transientCooldownUntilMs = null
                            bytesToSave = outcome.bytes
                            rememberHit(outcome.document, trackId)
                            if (memoryMisses.remove(trackId) != null) {
                                missesToSave = LinkedHashMap(memoryMisses)
                            }
                            result = outcome.document
                        }
                        FetchOutcome.NotFound -> {
                            transientCooldownUntilMs = null
                            memoryMisses[trackId] = clockMillis()
                            missesToSave = pruneMissesLocked()
                            result = null
                        }
                        FetchOutcome.TransientFailure -> {
                            if (transientCooldownTtlMs > 0L) {
                                transientCooldownUntilMs = clockMillis() + transientCooldownTtlMs
                            }
                            result = null
                        }
                        FetchOutcome.Cancelled -> {
                            result = null
                        }
                    }
                }
            }
            if (bytesToSave != null || missesToSave != null) {
                try {
                    bytesToSave?.let { cacheStore.saveHit(trackId, it) }
                    missesToSave?.let { cacheStore.saveMisses(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) { // githooks:ignore bare-catch Best-effort cache persistence must not fail playback or crash fetchScope; CancellationException is rethrown above
                }
            }
        } finally {
            for (waiter in waitersToResume) {
                waiter.complete(result)
            }
        }
    }

    private suspend fun downloadWordTimedTtml(trackId: Long): FetchOutcome {
        for (buildUrl in mirrorUrlBuilders) {
            if (!currentCoroutineContext().isActive) return FetchOutcome.Cancelled
            val url = buildUrl(trackId)
            try {
                val response = httpClient.get(url) {
                    header(HttpHeaders.Accept, ACCEPT_HEADER)
                }
                if (!currentCoroutineContext().isActive) return FetchOutcome.Cancelled
                when (response.status.value) {
                    200 -> {
                        val bytes = response.readRawBytes()
                        val parsed = LyricsTtmlParser.parseResult(
                            bytes.decodeToString(),
                            source = LyricsTtmlParser.DEFAULT_SOURCE,
                        )
                        if (parsed.document.hasWordTimings) {
                            return FetchOutcome.Hit(bytes, parsed.document)
                        }
                        if (!parsed.isValidTtml) {
                            continue
                        }
                        return FetchOutcome.NotFound
                    }
                    404 -> return FetchOutcome.NotFound
                    else -> continue
                }
            } catch (e: CancellationException) {
                return FetchOutcome.Cancelled
            } catch (_: Throwable) { // githooks:ignore bare-catch Ktor engines throw platform-specific network exceptions; CancellationException is handled above
                if (!currentCoroutineContext().isActive) return FetchOutcome.Cancelled
                continue
            }
        }
        return if (!currentCoroutineContext().isActive) FetchOutcome.Cancelled else FetchOutcome.TransientFailure
    }

    private suspend fun loadStoredHit(trackId: Long): LyricDocument? {
        val bytes = cacheStore.loadHit(trackId) ?: return null
        if (bytes.isEmpty()) return null
        val document = LyricsTtmlParser.parse(bytes.decodeToString(), source = LyricsTtmlParser.DEFAULT_SOURCE)
        return if (document.hasWordTimings) document else null
    }

    private fun cachedInMemory(trackId: Long): LyricDocument? {
        val document = memoryHits.remove(trackId) ?: return null
        memoryHits[trackId] = document
        return document
    }

    private fun rememberHit(document: LyricDocument, trackId: Long) {
        memoryMisses.remove(trackId)
        memoryHits.remove(trackId)
        memoryHits[trackId] = document
        while (memoryHits.size > MAX_MEMORY_CACHE_ENTRIES) {
            val oldestKey = memoryHits.entries.first().key
            memoryHits.remove(oldestKey)
        }
    }

    private fun pruneMissesLocked(): Map<Long, Long> {
        val nowMs = clockMillis()
        val iterator = memoryMisses.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMs - entry.value >= negativeTtlMs) iterator.remove()
        }
        if (memoryMisses.size > MAX_MISS_CACHE_ENTRIES) {
            val kept = memoryMisses.entries.sortedByDescending { it.value }.take(PRUNED_MISS_CACHE_ENTRIES)
            memoryMisses.clear()
            for (entry in kept) memoryMisses[entry.key] = entry.value
        }
        return LinkedHashMap(memoryMisses)
    }

    companion object {
        const val PROVIDER_ID = "amll"
        const val DEFAULT_REQUEST_TIMEOUT_MS = 2_000L
        const val DEFAULT_NEGATIVE_TTL_MS = 24L * 3600L * 1000L
        const val DEFAULT_TRANSIENT_COOLDOWN_TTL_MS = 180L * 1000L
        private const val MAX_MEMORY_CACHE_ENTRIES = 64
        private const val MAX_MISS_CACHE_ENTRIES = 2048
        private const val PRUNED_MISS_CACHE_ENTRIES = 1024
        private const val ACCEPT_HEADER = "application/ttml+xml, application/xml, text/xml;q=0.9, */*;q=0.1"

        val DEFAULT_MIRRORS: List<(Long) -> String> = listOf(
            { trackId -> "https://cdn.jsdelivr.net/gh/amll-dev/amll-ttml-db@main/ncm-lyrics/$trackId.ttml" },
            { trackId -> "https://raw.githubusercontent.com/amll-dev/amll-ttml-db/main/ncm-lyrics/$trackId.ttml" },
        )
    }
}
