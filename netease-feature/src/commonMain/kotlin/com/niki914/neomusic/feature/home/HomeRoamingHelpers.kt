package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal sealed interface FetchOutcome<out T> {
    data class Success<T>(val value: T) : FetchOutcome<T>
    data class Failure(val error: Throwable) : FetchOutcome<Nothing>
}

internal object HomeRoamingHelpers {
    const val SIMILAR_QUERY_LIMIT = 10

    fun uniqueValidIds(ids: List<Long>): List<Long> {
        val seen = mutableSetOf<Long>()
        return ids.filter { it > 0L && seen.add(it) }
    }

    fun deduplicateValidTracks(tracks: List<Track>): List<Track> {
        val seen = mutableSetOf<Long>()
        return tracks.filter { it.id > 0L && !it.unavailable && seen.add(it.id) }
    }

    fun shouldRethrowSimilarError(error: Throwable): Boolean =
        error is CancellationException || error is DomainError.AuthenticationRequired

    fun interleaveSimilarTrackBuckets(
        buckets: List<List<Track>>,
        excluding: Set<Long> = emptySet(),
        limit: Int? = null,
    ): List<Track> {
        val seen = excluding.toMutableSet()
        val result = mutableListOf<Track>()
        val cursors = IntArray(buckets.size)
        var progressed = true
        while (progressed) {
            progressed = false
            for (bucketIndex in buckets.indices) {
                val bucket = buckets[bucketIndex]
                while (cursors[bucketIndex] < bucket.size) {
                    val track = bucket[cursors[bucketIndex]]
                    cursors[bucketIndex] += 1
                    if (track.id <= 0L || track.unavailable || !seen.add(track.id)) continue
                    result.add(track)
                    progressed = true
                    if (limit != null && result.size >= limit) return result
                    break
                }
            }
        }
        return result
    }

    fun interleaveArtistIds(
        lists: List<List<Long>>,
        excluding: Set<Long> = emptySet(),
    ): List<Long> {
        val seen = excluding.toMutableSet()
        val result = mutableListOf<Long>()
        val cursors = IntArray(lists.size)
        var progressed = true
        while (progressed) {
            progressed = false
            for (listIndex in lists.indices) {
                val list = lists[listIndex]
                while (cursors[listIndex] < list.size) {
                    val id = list[cursors[listIndex]]
                    cursors[listIndex] += 1
                    if (id <= 0L || !seen.add(id)) continue
                    result.add(id)
                    progressed = true
                    break
                }
            }
        }
        return result
    }

    suspend fun fetchSimilarTrackBuckets(
        parentIds: List<Long>,
        catalogGateway: CatalogGateway,
        credential: AuthCredential?,
        limit: Int = SIMILAR_QUERY_LIMIT,
    ): List<FetchOutcome<List<Track>>> {
        if (parentIds.isEmpty()) return emptyList()
        return coroutineScope {
            parentIds.map { parentId ->
                async {
                    try {
                        FetchOutcome.Success(catalogGateway.similarTracks(parentId, credential, limit = limit))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) { // githooks:ignore bare-catch per-parent error handled by caller
                        FetchOutcome.Failure(error)
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun fetchSimilarArtistsByArtist(
        ids: List<Long>,
        catalogGateway: CatalogGateway,
        credential: AuthCredential,
    ): Map<Long, FetchOutcome<List<Long>>> = coroutineScope {
        ids.map { id ->
            async {
                val outcome = try {
                    FetchOutcome.Success(catalogGateway.similarArtists(id, credential).map { it.id })
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) { // githooks:ignore bare-catch per-artist error handled by caller
                    FetchOutcome.Failure(error)
                }
                id to outcome
            }
        }.awaitAll().toMap()
    }

    suspend fun fetchHotTracksByArtist(
        ids: List<Long>,
        catalogGateway: CatalogGateway,
        credential: AuthCredential,
    ): Map<Long, FetchOutcome<List<Track>>> = coroutineScope {
        ids.map { id ->
            async {
                val outcome = try {
                    FetchOutcome.Success(catalogGateway.artistDetail(id, credential).tracks)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) { // githooks:ignore bare-catch per-artist error handled by caller
                    FetchOutcome.Failure(error)
                }
                id to outcome
            }
        }.awaitAll().toMap()
    }
}
