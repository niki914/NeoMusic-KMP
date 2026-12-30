package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object MusicTrackResolver {
    suspend fun resolveReferencedTracks(
        ids: Set<Long>,
        catalogGateway: CatalogGateway,
        userId: Long?,
        stateProvider: () -> MusicState,
        updateState: (MusicState.() -> MusicState) -> Unit,
        runAuthorizedValue: suspend (suspend (AuthCredential) -> Any?) -> Any?,
    ): List<Track> {
        if (userId == null) return emptyList()
        currentCoroutineContext().ensureActive()
        val requested = ids.filter { it > 0L }.toSet()
        val currentTracks = stateProvider().tracks
        val available = requested.mapNotNull { id ->
            currentTracks[id]?.takeIf { !it.unavailable && it.artworkUrl != null }
        }
        val missing = (requested - available.mapTo(mutableSetOf()) { it.id }).sorted()
        if (missing.isEmpty()) return available
        return try {
            val resolved = mutableListOf<Track>()
            for (batch in missing.chunked(NeteaseMusicStore.TRACK_BATCH_SIZE)) {
                @Suppress("UNCHECKED_CAST")
                val values = runAuthorizedValue { cred -> catalogGateway.tracks(batch, cred) } as List<Track>
                resolved.addAll(values.filter { it.id in requested && !it.unavailable })
            }
            val updated = stateProvider().tracks.toMutableMap()
            var changed = false
            var likedChanged = false
            val likedIds = stateProvider().likedIds
            for (track in resolved) {
                if (updated[track.id] != track) {
                    updated[track.id] = track
                    if (track.id in likedIds) likedChanged = true
                    changed = true
                }
            }
            if (changed) {
                updateState {
                    copy(
                        tracks = updated,
                        likedTrackRevision = if (likedChanged) likedTrackRevision + 1 else likedTrackRevision,
                    )
                }
            }
            available + resolved
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) { // githooks:ignore bare-catch referenced track resolution returns empty on error
            emptyList()
        }
    }

    suspend fun restoreCachedTracks(
        ids: Set<Long>,
        persistence: MusicLibraryPersistence,
        userId: Long?,
        stateProvider: () -> MusicState,
        runAuthorizedValue: suspend (suspend (AuthCredential) -> Any?) -> Any?,
    ): List<Track> {
        val ownerId = userId ?: return emptyList()
        currentCoroutineContext().ensureActive()
        val available = ids.sorted().mapNotNull { stateProvider().tracks[it] }
        val missing = ids - available.mapTo(mutableSetOf()) { it.id }
        if (missing.isEmpty()) return available
        val cacheScope = ownerId.toString()
        return try {
            @Suppress("UNCHECKED_CAST")
            val restoredTracks = runAuthorizedValue {
                persistence.findCachedTracks(cacheScope, missing)
            } as List<Track>
            available + restoredTracks
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) { // githooks:ignore bare-catch cache lookup returns empty on error
            emptyList()
        }
    }

    fun preserveExistingTracks(existing: PlaylistDetail, detail: PlaylistDetail): PlaylistDetail {
        val existingById = buildMap<Long, Track>(existing.tracks.size) {
            for (track in existing.tracks) {
                if (!containsKey(track.id)) put(track.id, track)
            }
        }
        val preservedLimit = maxOf(PlaylistDetail.INITIAL_PAGE_SIZE, existing.nextOffset)
        val pageIds = detail.orderedTrackIds.take(minOf(detail.orderedTrackIds.size, preservedLimit))
        val preserved = pageIds.mapNotNull { existingById[it] }
        if (preserved.isEmpty()) return detail
        val addedTimes = existing.addedTimesMs.toMutableMap().apply { putAll(detail.addedTimesMs) }
        val existingLoaded = existing.orderedTrackIds.take(existing.nextOffset).toSet()
        val loadedInPage = pageIds.count { it in existingById || it in existingLoaded }
        val loadedCount = if (loadedInPage == pageIds.size) {
            maxOf(detail.nextOffset, pageIds.size)
        } else {
            maxOf(detail.nextOffset, minOf(loadedInPage, maxOf(0, detail.initialPageCount - 1)))
        }
        return PlaylistDetail(
            playlist = detail.playlist,
            tracks = preserved,
            addedTimesMs = addedTimes,
            trackIds = detail.orderedTrackIds,
            loadedTrackCount = loadedCount,
        )
    }
}
