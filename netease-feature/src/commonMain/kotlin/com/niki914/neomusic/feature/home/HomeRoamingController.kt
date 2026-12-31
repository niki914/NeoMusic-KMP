package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeActionError
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.UuidGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal class HomeRoamingController(
    private val catalogGateway: CatalogGateway,
    private val persistence: HomePersistenceController,
    private val sessionScope: SessionScope,
    private val artworkLoader: ScopedArtworkLoader,
    private val clock: FeatureClock,
    private val uuidGenerator: UuidGenerator,
    private val credentialProvider: () -> AuthCredential?,
    private val isRestored: () -> Boolean,
    private val addReferencedTracks: (List<Track>) -> Unit,
    private val rebuildCatalog: () -> Unit,
    private val notifyChanged: () -> Unit,
) {
    var roamingCache: RoamingCache? = null
    private var roamingTask: Deferred<RoamingCache>? = null
    private val roamingWaiters = mutableSetOf<String>()

    fun clear() {
        roamingTask = null
        roamingWaiters.clear()
        roamingCache = null
    }

    suspend fun refreshRoaming(force: Boolean) {
        if (credentialProvider() == null) return
        val cached = roamingCache
        if (!force && cached != null && clock.nowEpochMillis() - cached.updatedAtMs < FRESHNESS_TTL_MS) {
            return
        }
        try {
            prepareRoaming(refresh = true)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch background roaming warmup is non-fatal
        }
    }

    suspend fun prepareRoaming(refresh: Boolean = false): RoamingCache {
        coroutineContext.ensureActive()
        while (true) {
            val pending = roamingTask ?: break
            try {
                val value = awaitRoamingTask(pending)
                coroutineContext.ensureActive()
                return value
            } catch (error: CancellationException) {
                coroutineContext.ensureActive()
                if (!pending.isCancelled) throw error
            }
        }
        val cached = roamingCache
        if (!refresh && cached != null && !cached.consumed) return cached
        val activeCredential = credentialProvider() ?: throw HomeActionError.LoginRequired
        val revision = sessionScope.revision
        val task = sessionScope.asyncTracked {
            try {
                val tracks = catalogGateway.personalFm(activeCredential, mode = ROAMING_MODE, limit = ROAMING_LIMIT)
                coroutineContext.ensureActive()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                val valid = HomeRoamingHelpers.deduplicateValidTracks(tracks)
                if (valid.isEmpty()) throw HomeActionError.EmptySongs
                val value = RoamingCache(
                    id = uuidGenerator.nextUuid(),
                    tracks = valid,
                    updatedAtMs = clock.nowEpochMillis(),
                    consumed = false,
                )
                roamingCache = value
                persistence.saveRoaming(value)
                rebuildCatalog()
                notifyChanged()
                valid.firstOrNull()?.artworkUrl?.let { coverUrl ->
                    artworkLoader.request(listOf(coverUrl), notifyCached = false, demand = ArtworkDemand.PREFETCH)
                }
                value
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch auth error reported before rethrowing
                sessionScope.reportAuthError(error, revision, signedIn = true)
                throw error
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    roamingTask = null
                    roamingWaiters.clear()
                }
            }
        }
        roamingTask = task
        val value = awaitRoamingTask(task)
        coroutineContext.ensureActive()
        return value
    }

    private suspend fun awaitRoamingTask(task: Deferred<RoamingCache>): RoamingCache {
        val waiterId = uuidGenerator.nextUuid()
        roamingWaiters.add(waiterId)
        try {
            return task.await()
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                roamingWaiters.remove(waiterId)
                if (roamingWaiters.isEmpty() && roamingTask === task) {
                    task.cancel()
                }
            }
            throw error
        } finally {
            roamingWaiters.remove(waiterId)
        }
    }

    fun consumeRoamingBatch(id: String) {
        val current = roamingCache ?: return
        if (current.id != id || current.consumed) return
        val updated = current.copy(consumed = true)
        roamingCache = updated
        persistence.saveRoaming(updated)
    }

    suspend fun nextRoamingTracks(): List<Track> {
        if (!isRestored()) throw HomeActionError.LoginRequired
        val activeCredential = credentialProvider() ?: throw HomeActionError.LoginRequired
        return continuationBatch(signedIn = true) {
            catalogGateway.personalFm(activeCredential, mode = ROAMING_MODE, limit = ROAMING_LIMIT)
        }
    }

    suspend fun continuationBatch(
        signedIn: Boolean,
        fetch: suspend () -> List<Track>,
    ): List<Track> {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        val task = sessionScope.asyncTracked { fetch() }
        val tracks = try {
            task.await()
        } catch (error: CancellationException) {
            task.cancel()
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch auth error reported before rethrowing
            sessionScope.reportAuthError(error, revision, signedIn = signedIn)
            throw error
        }
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        return HomeRoamingHelpers.deduplicateValidTracks(tracks)
    }

    suspend fun autoplaySimilarTracks(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        excluding: Set<Long> = emptySet(),
    ): List<Track> {
        val activeCredential = credentialProvider() ?: throw DomainError.AuthenticationRequired
        val ids = HomeRoamingHelpers.uniqueValidIds(sourceIds).take(PARENT_BATCH_SIZE)
        if (ids.isEmpty()) return emptyList()
        val tracks = nextSimilarRoamingTracks(sourceType = sourceType, sourceIds = ids, excluding = excluding)
        if (tracks.isNotEmpty()) return tracks
        val radio = continuationBatch(signedIn = true) {
            catalogGateway.similarRoamingFm(sourceType = sourceType, sourceIds = ids, credential = activeCredential)
        }
        return radio.filterNot { it.id in excluding }
    }

    suspend fun nextSimilarRoamingTracks(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        relaySeedIds: List<Long> = emptyList(),
        excluding: Set<Long> = emptySet(),
    ): List<Track> {
        coroutineContext.ensureActive()
        val activeCredential = credentialProvider() ?: throw DomainError.AuthenticationRequired
        val revision = sessionScope.revision
        try {
            val valid = when (sourceType) {
                SimilarRoamingSourceType.SONG -> nextSimilarSongBatch(
                    activeCredential, revision, sourceIds, relaySeedIds, excluding,
                )
                SimilarRoamingSourceType.ARTIST -> nextSimilarArtistBatch(
                    activeCredential, revision, sourceIds, relaySeedIds, excluding,
                )
            }
            if (valid.isNotEmpty()) {
                addReferencedTracks(valid)
                rebuildCatalog()
            }
            return valid
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch auth error reported before rethrowing
            sessionScope.reportAuthError(error, revision, signedIn = true)
            throw error
        }
    }

    private suspend fun nextSimilarSongBatch(
        activeCredential: AuthCredential,
        revision: Long,
        sourceIds: List<Long>,
        relaySeedIds: List<Long>,
        excluding: Set<Long>,
    ): List<Track> {
        val parentIds = HomeRoamingHelpers.uniqueValidIds(relaySeedIds + sourceIds)
        if (parentIds.isEmpty()) return emptyList()
        var anySucceeded = false
        var lastError: Throwable? = null
        for (batch in parentIds.chunked(PARENT_BATCH_SIZE)) {
            val results = HomeRoamingHelpers.fetchSimilarTrackBuckets(
                parentIds = batch,
                catalogGateway = catalogGateway,
                credential = activeCredential,
                limit = HomeRoamingHelpers.SIMILAR_QUERY_LIMIT,
            )
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            val buckets = mutableListOf<List<Track>>()
            for (result in results) {
                when (result) {
                    is FetchOutcome.Success -> {
                        anySucceeded = true
                        buckets.add(result.value)
                    }
                    is FetchOutcome.Failure -> {
                        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                        if (HomeRoamingHelpers.shouldRethrowSimilarError(result.error)) throw result.error
                        lastError = result.error
                        buckets.add(emptyList())
                    }
                }
            }
            val fresh = HomeRoamingHelpers.interleaveSimilarTrackBuckets(
                buckets = buckets,
                excluding = excluding,
                limit = MAX_BATCH_SIZE,
            )
            if (fresh.isNotEmpty()) return fresh
        }
        if (!anySucceeded && lastError != null) throw lastError
        return emptyList()
    }

    private suspend fun nextSimilarArtistBatch(
        activeCredential: AuthCredential,
        revision: Long,
        sourceIds: List<Long>,
        relaySeedIds: List<Long>,
        excluding: Set<Long>,
    ): List<Track> {
        val parentArtistIds = HomeRoamingHelpers.uniqueValidIds(relaySeedIds + sourceIds)
        if (parentArtistIds.isEmpty()) return emptyList()
        val knownQueueArtists = parentArtistIds.toSet()
        val fetchedHotSongArtists = mutableSetOf<Long>()
        var anySucceeded = false
        var lastError: Throwable? = null

        for (batch in parentArtistIds.chunked(PARENT_BATCH_SIZE)) {
            val relatedResults = HomeRoamingHelpers.fetchSimilarArtistsByArtist(batch, catalogGateway, activeCredential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            val relatedLists = mutableListOf<List<Long>>()
            for (parentId in batch) {
                val outcome = relatedResults[parentId] ?: continue
                when (outcome) {
                    is FetchOutcome.Success -> {
                        anySucceeded = true
                        relatedLists.add(outcome.value)
                    }
                    is FetchOutcome.Failure -> {
                        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                        if (HomeRoamingHelpers.shouldRethrowSimilarError(outcome.error)) throw outcome.error
                        lastError = outcome.error
                    }
                }
            }
            val interleavedRelated = HomeRoamingHelpers.interleaveArtistIds(relatedLists, excluding = fetchedHotSongArtists)
            val novelCandidates = interleavedRelated.filter { it !in knownQueueArtists }
            val returningCandidates = interleavedRelated.filter { it in knownQueueArtists }
            val candidateArtistIds = (novelCandidates + returningCandidates).take(MAX_HOT_SONG_ARTISTS_PER_BATCH)
            if (candidateArtistIds.isEmpty()) continue

            fetchedHotSongArtists.addAll(candidateArtistIds)
            val (fresh, batchSucceeded, batchError) = fetchAndInterleaveHotTracks(
                candidateArtistIds, activeCredential, revision, excluding,
            )
            if (batchSucceeded) anySucceeded = true
            if (batchError != null) lastError = batchError
            if (fresh.isNotEmpty()) return fresh
        }

        val remainingParents = HomeRoamingHelpers.uniqueValidIds(sourceIds + relaySeedIds)
            .filter { it !in fetchedHotSongArtists }
            .take(MAX_HOT_SONG_ARTISTS_PER_BATCH)
        if (remainingParents.isNotEmpty()) {
            val (fresh, batchSucceeded, batchError) = fetchAndInterleaveHotTracks(
                remainingParents, activeCredential, revision, excluding,
            )
            if (batchSucceeded) anySucceeded = true
            if (batchError != null) lastError = batchError
            if (fresh.isNotEmpty()) return fresh
        }

        if (!anySucceeded && lastError != null) throw lastError
        return emptyList()
    }

    private suspend fun fetchAndInterleaveHotTracks(
        artistIds: List<Long>,
        credential: AuthCredential,
        revision: Long,
        excluding: Set<Long>,
    ): Triple<List<Track>, Boolean, Throwable?> {
        val hotSongResults = HomeRoamingHelpers.fetchHotTracksByArtist(artistIds, catalogGateway, credential)
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        var anySucceeded = false
        var lastError: Throwable? = null
        val buckets = mutableListOf<List<Track>>()
        for (artistId in artistIds) {
            val outcome = hotSongResults[artistId] ?: continue
            when (outcome) {
                is FetchOutcome.Success -> {
                    anySucceeded = true
                    buckets.add(outcome.value)
                }
                is FetchOutcome.Failure -> {
                    if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                    if (HomeRoamingHelpers.shouldRethrowSimilarError(outcome.error)) throw outcome.error
                    lastError = outcome.error
                    buckets.add(emptyList())
                }
            }
        }
        val fresh = HomeRoamingHelpers.interleaveSimilarTrackBuckets(
            buckets = buckets,
            excluding = excluding,
            limit = MAX_BATCH_SIZE,
        )
        return Triple(fresh, anySucceeded, lastError)
    }

    companion object {
        const val FRESHNESS_TTL_MS = 300_000L
        const val ROAMING_MODE = "EXPLORE"
        const val ROAMING_LIMIT = 30
        const val MAX_BATCH_SIZE = 12
        const val PARENT_BATCH_SIZE = 3
        const val MAX_HOT_SONG_ARTISTS_PER_BATCH = 4
    }
}
