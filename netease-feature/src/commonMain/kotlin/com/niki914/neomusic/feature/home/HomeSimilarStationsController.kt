package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.HomeActionError
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class HomeSimilarStationsController(
    private val catalogGateway: CatalogGateway,
    private val sessionScope: SessionScope,
    private val updateState: (HomeState.() -> HomeState) -> Unit,
    private val credentialProvider: () -> AuthCredential?,
    private val catalogProvider: () -> List<Track>,
    private val likedTrackProvider: (Long) -> Track?,
    private val getReferencedTrack: (Long) -> Track?,
    private val setActionTracks: (List<Track>) -> Unit,
    private val rebuildCatalog: () -> Unit,
    private val notifyChanged: () -> Unit,
) {
    private val stationTasks = mutableMapOf<String, Deferred<List<Track>>>()

    fun clear() {
        stationTasks.clear()
    }

    suspend fun performSimilarArtistStation(cardId: String, artistIds: List<Long>): List<Track> =
        runSimilarStation(cardId) { activeCredential, revision ->
            var tracks = emptyList<Track>()
            var stationError: Throwable? = null
            try {
                tracks = catalogGateway.similarArtistStationTracks(
                    artistIds = artistIds,
                    credential = activeCredential,
                    limit = SIMILAR_ARTIST_STATION_LIMIT,
                )
            } catch (_: HomeActionError.EmptySongs) {
                tracks = emptyList()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch transient station errors allow signed-in fallback
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                if (HomeRoamingHelpers.shouldRethrowSimilarError(error)) throw error
                stationError = error
            }
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            if (tracks.isEmpty()) {
                if (activeCredential != null) {
                    tracks = catalogGateway.similarRoamingFm(
                        sourceType = SimilarRoamingSourceType.ARTIST,
                        sourceIds = artistIds,
                        credential = activeCredential,
                        limit = ROAMING_FM_FALLBACK_LIMIT,
                    )
                } else if (stationError != null) {
                    throw stationError
                }
            }
            tracks
        }

    suspend fun performSimilarSongStation(cardId: String, trackIds: List<Long>): List<Track> =
        runSimilarStation(cardId) { activeCredential, revision ->
            val uniqueSeedIds = HomeRoamingHelpers.uniqueValidIds(trackIds)
            val primarySeedIds = uniqueSeedIds.take(MAX_SONG_SEEDS)
            val cachedSeeds = mutableMapOf<Long, Track>()
            for (id in primarySeedIds) {
                val track = getReferencedTrack(id)
                    ?: likedTrackProvider(id)
                    ?: catalogProvider().firstOrNull { it.id == id }
                if (track != null && !track.unavailable) cachedSeeds[id] = track
            }
            val missingSeedIds = primarySeedIds.filter { it !in cachedSeeds }

            val (fetchedSeedDetails, hop1Results) = coroutineScope {
                val seedDeferred = async {
                    if (missingSeedIds.isEmpty()) emptyList()
                    else try {
                        catalogGateway.tracks(missingSeedIds, activeCredential)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) { // githooks:ignore bare-catch seed metadata is best effort
                        emptyList()
                    }
                }
                val hop1Deferred = async {
                    HomeRoamingHelpers.fetchSimilarTrackBuckets(
                        parentIds = primarySeedIds,
                        catalogGateway = catalogGateway,
                        credential = activeCredential,
                        limit = HomeRoamingHelpers.SIMILAR_QUERY_LIMIT,
                    )
                }
                seedDeferred.await() to hop1Deferred.await()
            }
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")

            val seedLookup = cachedSeeds.toMutableMap()
            for (track in fetchedSeedDetails) {
                if (track.id > 0L && !track.unavailable) seedLookup[track.id] = track
            }
            val seedTracks = primarySeedIds.mapNotNull { seedLookup[it] }

            val hop1Buckets = mutableListOf<List<Track>>()
            var firstHop1Error: Throwable? = null
            for (result in hop1Results) {
                when (result) {
                    is FetchOutcome.Success -> hop1Buckets.add(result.value)
                    is FetchOutcome.Failure -> {
                        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                        if (HomeRoamingHelpers.shouldRethrowSimilarError(result.error)) throw result.error
                        if (firstHop1Error == null) firstHop1Error = result.error
                        hop1Buckets.add(emptyList())
                    }
                }
            }

            val seedIdSet = seedTracks.mapTo(mutableSetOf()) { it.id }
            val hop1Tracks = HomeRoamingHelpers.interleaveSimilarTrackBuckets(
                buckets = hop1Buckets,
                excluding = seedIdSet,
            )
            val collected = (seedTracks + hop1Tracks).toMutableList()

            if (collected.size < HOP2_TRIGGER_THRESHOLD && hop1Tracks.isNotEmpty()) {
                val hop2Parents = hop1Tracks.take(HOP2_PARENT_COUNT).map { it.id }
                val hop2Results = HomeRoamingHelpers.fetchSimilarTrackBuckets(
                    parentIds = hop2Parents,
                    catalogGateway = catalogGateway,
                    credential = activeCredential,
                    limit = HomeRoamingHelpers.SIMILAR_QUERY_LIMIT,
                )
                coroutineContext.ensureActive()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                val hop2Buckets = mutableListOf<List<Track>>()
                for (result in hop2Results) {
                    when (result) {
                        is FetchOutcome.Success -> hop2Buckets.add(result.value)
                        is FetchOutcome.Failure -> {
                            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                            if (HomeRoamingHelpers.shouldRethrowSimilarError(result.error)) throw result.error
                            hop2Buckets.add(emptyList())
                        }
                    }
                }
                val remainingCap = maxOf(0, HOP2_RESULT_CAP - collected.size)
                val existingIds = collected.mapTo(mutableSetOf()) { it.id }
                val hop2Tracks = HomeRoamingHelpers.interleaveSimilarTrackBuckets(
                    buckets = hop2Buckets,
                    excluding = existingIds,
                    limit = remainingCap,
                )
                collected.addAll(hop2Tracks)
            }

            if (hop1Tracks.isEmpty()) {
                if (activeCredential != null && uniqueSeedIds.isNotEmpty()) {
                    val roamingTracks = catalogGateway.similarRoamingFm(
                        sourceType = SimilarRoamingSourceType.SONG,
                        sourceIds = uniqueSeedIds,
                        credential = activeCredential,
                        limit = ROAMING_FM_FALLBACK_LIMIT,
                    )
                    coroutineContext.ensureActive()
                    if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                    collected.addAll(roamingTracks)
                } else if (firstHop1Error != null && collected.isEmpty()) {
                    throw firstHop1Error
                }
            }
            collected
        }

    private suspend fun runSimilarStation(
        cardId: String,
        operation: suspend (AuthCredential?, Long) -> List<Track>,
    ): List<Track> {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        val activeCredential = credentialProvider()
        while (true) {
            val existing = stationTasks[cardId] ?: break
            try {
                val tracks = existing.await()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                return tracks
            } catch (error: CancellationException) {
                if (!sessionScope.isCurrent(revision)) throw error
                if (existing.isCancelled) continue
                throw error
            }
        }
        updateState { copy(similarArtistStates = similarArtistStates + (cardId to HomeQuickActionState.Loading)) }
        notifyChanged()
        val task = sessionScope.asyncTracked {
            try {
                val tracks = operation(activeCredential, revision)
                coroutineContext.ensureActive()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                val valid = HomeRoamingHelpers.deduplicateValidTracks(tracks)
                if (valid.isEmpty()) throw HomeActionError.EmptySongs
                setActionTracks(valid)
                rebuildCatalog()
                updateState { copy(similarArtistStates = similarArtistStates - cardId) }
                notifyChanged()
                valid
            } catch (error: CancellationException) {
                if (sessionScope.isCurrent(revision)) {
                    updateState { copy(similarArtistStates = similarArtistStates - cardId) }
                    notifyChanged()
                }
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate similarArtistStates
                sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                if (sessionScope.isCurrent(revision)) {
                    val message = error.message ?: error::class.simpleName.orEmpty()
                    updateState {
                        copy(similarArtistStates = similarArtistStates + (cardId to HomeQuickActionState.Failed(message)))
                    }
                    notifyChanged()
                }
                throw error
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    stationTasks.remove(cardId)
                }
            }
        }
        stationTasks[cardId] = task
        return try {
            val tracks = task.await()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            tracks
        } catch (error: CancellationException) {
            task.cancel()
            throw error
        }
    }

    companion object {
        const val MAX_SONG_SEEDS = 3
        const val HOP2_TRIGGER_THRESHOLD = 10
        const val HOP2_PARENT_COUNT = 2
        const val HOP2_RESULT_CAP = 14
        const val SIMILAR_ARTIST_STATION_LIMIT = 20
        const val ROAMING_FM_FALLBACK_LIMIT = 9
    }
}
