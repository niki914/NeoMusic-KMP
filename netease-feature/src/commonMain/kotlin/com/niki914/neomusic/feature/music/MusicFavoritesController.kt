package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DomainErrorPolicy
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class FavoriteEdit(
    val trackId: Long,
    val liked: Boolean,
    val dateMs: Long?,
    val revision: Int,
)

internal class MusicFavoritesController(
    private val catalogGateway: CatalogGateway,
    private val playlistWriteGateway: PlaylistWriteGateway,
    private val sessionScope: SessionScope,
    private val clock: FeatureClock,
    private val runAuthorized: suspend (suspend (AuthCredential) -> Unit) -> Unit,
    private val fetchLikedIds: suspend (Long) -> Set<Long>,
    private val fetchTracks: suspend (List<Long>) -> List<Track>,
    private val userIdProvider: () -> Long?,
    private val restoredProvider: () -> Boolean,
    private val playlistsProvider: () -> List<Playlist>,
    private val detailProvider: (Long) -> PlaylistDetail?,
    private val knownTracksProvider: () -> Map<Long, Track>,
    private val cacheKnownTrack: (Track) -> Unit,
    private val restorePlaylist: suspend (Long) -> Unit,
    private val applyDetail: (PlaylistDetail, Boolean, Int?) -> Unit,
    private val saveSummary: () -> Unit,
    private val emitEffect: (MusicEffect) -> Unit,
    private val publishFavoritesState: (Set<Long>, Map<Long, Long>, List<Long>?, Boolean) -> Unit,
) {
    var confirmedLikes: Set<Long> = emptySet()
        private set
    var confirmedLikeDatesMs: Map<Long, Long> = emptyMap()
        private set
    var hasCompleteLikes: Boolean = false
        private set
    var individuallyKnownLikes: Set<Long> = emptySet()
        private set
    var favoriteWriteRevision: Int = 0
        private set

    private val pendingLikes = mutableMapOf<Long, FavoriteEdit>()
    private val favoriteTasks = mutableMapOf<Long, Job>()
    private val favoriteRevisions = mutableMapOf<Long, Int>()

    fun knownFavorite(userId: Long?, trackId: Long, currentLikedIds: Set<Long>): Boolean? {
        if (userId == null) return null
        if (trackId in currentLikedIds) return true
        if (hasCompleteLikes || trackId in pendingLikes || trackId in individuallyKnownLikes) return false
        return null
    }

    fun restoreSummary(summary: MusicLibrarySummary) {
        confirmedLikes = summary.liked
        confirmedLikeDatesMs = summary.times
        hasCompleteLikes = summary.hasCompleteLikes ?: false
        individuallyKnownLikes = summary.individuallyKnownLikes ?: emptySet()
        publishFavorites()
    }

    fun reset() {
        favoriteTasks.clear()
        pendingLikes.clear()
        favoriteRevisions.clear()
        favoriteWriteRevision = 0
        confirmedLikes = emptySet()
        confirmedLikeDatesMs = emptyMap()
        hasCompleteLikes = false
        individuallyKnownLikes = emptySet()
    }

    fun mergeConfirmedLikeDates(addedTimesMs: Map<Long, Long>) {
        if (addedTimesMs.isEmpty()) return
        val merged = confirmedLikeDatesMs.toMutableMap()
        merged.putAll(addedTimesMs)
        confirmedLikeDatesMs = merged
    }

    fun protectedFavorites(sinceRevision: Int): Set<Long> =
        favoriteRevisions.mapNotNullTo(mutableSetOf()) { (trackId, rev) ->
            if (rev > sinceRevision) trackId else null
        }

    fun applyRefreshedLikes(incoming: Set<Long>, readRevision: Int) {
        val merged = incoming.toMutableSet()
        for (id in protectedFavorites(readRevision)) {
            if (id in confirmedLikes) merged.add(id) else merged.remove(id)
        }
        confirmedLikes = merged
        confirmedLikeDatesMs = confirmedLikeDatesMs.filterKeys { it in merged }
        hasCompleteLikes = true
        individuallyKnownLikes = emptySet()
        publishFavorites()
    }

    fun presentedDetail(detail: PlaylistDetail, userId: Long?): PlaylistDetail {
        if (!detail.playlist.isFavorites || detail.playlist.creatorId != userId || pendingLikes.isEmpty()) {
            return detail
        }
        return updatingFavoriteDetail(detail, pendingLikes.values.toList(), knownTracksProvider())
    }

    fun applyProtectedEdits(incoming: PlaylistDetail, favoriteRead: Int): PlaylistDetail {
        val protected = protectedFavorites(favoriteRead)
        if (protected.isEmpty()) return incoming
        val edits = protected.map { id ->
            FavoriteEdit(
                trackId = id,
                liked = id in confirmedLikes,
                dateMs = confirmedLikeDatesMs[id],
                revision = favoriteRevisions[id] ?: 0,
            )
        }
        return updatingFavoriteDetail(incoming, edits, knownTracksProvider())
    }

    fun publishFavorites(playlistId: Long? = null, forceBumpRevision: Boolean = false) {
        val ids = confirmedLikes.toMutableSet()
        val dates = confirmedLikeDatesMs.toMutableMap()
        for (edit in pendingLikes.values) {
            if (edit.liked) ids.add(edit.trackId) else ids.remove(edit.trackId)
            val date = edit.dateMs
            if (date != null) dates[edit.trackId] = date else dates.remove(edit.trackId)
        }
        val favoritesId = playlistId ?: playlistsProvider().firstOrNull { it.isFavorites }?.id
        val userId = userIdProvider()
        val projected = favoritesId?.let { id ->
            detailProvider(id)?.let { detail ->
                if (detail.playlist.isFavorites && detail.playlist.creatorId == userId) {
                    presentedDetail(detail, userId).tracks.map { it.id }
                } else {
                    null
                }
            }
        }
        publishFavoritesState(ids, dates, projected, forceBumpRevision)
    }

    suspend fun setLiked(trackId: Long, liked: Boolean, track: Track?) {
        currentCoroutineContext().ensureActive()
        val userId = userIdProvider()
        if (userId == null || !restoredProvider()) {
            throw DomainError.AuthenticationRequired
        }
        if (track != null && track.id == trackId) {
            cacheKnownTrack(track)
        }
        val session = sessionScope.revision
        val previous = favoriteTasks[trackId]
        favoriteWriteRevision += 1
        val existingDate = if (trackId in confirmedLikes || pendingLikes[trackId]?.liked == true) {
            pendingLikes[trackId]?.dateMs ?: confirmedLikeDatesMs[trackId]
        } else {
            null
        }
        val edit = FavoriteEdit(
            trackId = trackId,
            liked = liked,
            dateMs = if (liked) existingDate ?: clock.nowEpochMillis() else null,
            revision = favoriteWriteRevision,
        )
        pendingLikes[trackId] = edit
        var failure: Throwable? = null
        var isLatest = false
        val job = sessionScope.launchTracked {
            previous?.join()
            if (!sessionScope.isCurrent(session)) return@launchTracked
            try {
                currentCoroutineContext().ensureActive()
                writeFavorite(edit, userId)
            } catch (error: CancellationException) {
                failure = error
            } catch (error: Throwable) { // githooks:ignore bare-catch rethrown to caller after restoring optimistic state
                failure = error
            }
            if (!sessionScope.isCurrent(session)) return@launchTracked
            val latest = pendingLikes[trackId]?.revision == edit.revision
            isLatest = latest
            if (latest) {
                favoriteTasks.remove(trackId)
                pendingLikes.remove(trackId)
            }
            if (failure == null) {
                commitFavorite(edit)
                if (latest && !edit.liked) {
                    val favorites = playlistsProvider().firstOrNull { it.isFavorites }
                    if (favorites != null) {
                        emitEffect(MusicEffect.PlaylistTracksRemoved(userId, favorites.id, setOf(trackId)))
                    }
                }
            } else {
                publishFavorites()
            }
        }
        favoriteTasks[trackId] = job
        publishFavorites()
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        }
        if (!sessionScope.isCurrent(session)) throw CancellationException("Session invalidated")
        val recordedFailure = failure
        if (recordedFailure != null) {
            throw recordedFailure
        }
        if (!isLatest) {
            throw CancellationException("Superseded by newer favorite write")
        }
    }

    private suspend fun writeFavorite(edit: FavoriteEdit, ownerId: Long) {
        val favorites = playlistsProvider().firstOrNull { it.isFavorites }
        if (favorites != null) {
            restorePlaylist(favorites.id)
        }
        try {
            runAuthorized { credential ->
                playlistWriteGateway.setLiked(edit.trackId, edit.liked, credential)
            }
        } catch (writeError: CancellationException) {
            throw writeError
        } catch (writeError: Throwable) { // githooks:ignore bare-catch fallback and write reconciliation follow Swift semantics
            currentCoroutineContext().ensureActive()
            var finalError: Throwable = writeError
            var succeeded = false
            if (favorites != null && shouldFallbackFavoriteToPlaylistWrite(writeError)) {
                try {
                    runAuthorized { credential ->
                        playlistWriteGateway.setLikedInPlaylist(
                            playlistId = favorites.id,
                            trackId = edit.trackId,
                            liked = edit.liked,
                            credential = credential,
                        )
                    }
                    succeeded = true
                } catch (fallbackError: CancellationException) {
                    throw fallbackError
                } catch (fallbackError: DomainError.AuthenticationRequired) {
                    throw fallbackError
                } catch (fallbackError: Throwable) { // githooks:ignore bare-catch preserves write error unless reconcilable
                    finalError = fallbackError
                }
            }
            if (!succeeded) {
                currentCoroutineContext().ensureActive()
                if (!DomainErrorPolicy.shouldReconcileWrite(finalError)) {
                    throw writeError
                }
                val ids = try {
                    fetchLikedIds(ownerId)
                } catch (reconcileError: CancellationException) {
                    throw reconcileError
                } catch (_: Throwable) { // githooks:ignore bare-catch reconciliation failure rethrows original write error
                    null
                }
                if (ids == null || (edit.trackId in ids) != edit.liked) {
                    throw writeError
                }
            }
        }
        if (edit.liked && knownTracksProvider()[edit.trackId]?.unavailable != false) {
            val resolved = try {
                fetchTracks(listOf(edit.trackId))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) { // githooks:ignore bare-catch metadata backfill is best effort
                emptyList()
            }
            val currentTracks = knownTracksProvider()
            var changed = false
            for (track in resolved) {
                if ((!track.unavailable || currentTracks[track.id] == null) && currentTracks[track.id] != track) {
                    cacheKnownTrack(track)
                    changed = true
                }
            }
            if (changed) {
                publishFavorites(forceBumpRevision = true)
            }
        }
    }

    private fun commitFavorite(edit: FavoriteEdit) {
        favoriteWriteRevision += 1
        favoriteRevisions[edit.trackId] = favoriteWriteRevision
        confirmedLikes = if (edit.liked) confirmedLikes + edit.trackId else confirmedLikes - edit.trackId
        confirmedLikeDatesMs = if (edit.dateMs != null) {
            confirmedLikeDatesMs + (edit.trackId to edit.dateMs)
        } else {
            confirmedLikeDatesMs - edit.trackId
        }
        if (!hasCompleteLikes) {
            individuallyKnownLikes = individuallyKnownLikes + edit.trackId
        }
        val favorites = playlistsProvider().firstOrNull { it.isFavorites }
        val detail = favorites?.let { detailProvider(it.id) }
        if (detail != null) {
            applyDetail(updatingFavoriteDetail(detail, listOf(edit), knownTracksProvider()), true, null)
        } else {
            publishFavorites()
            saveSummary()
        }
    }

    companion object {
        fun shouldFallbackFavoriteToPlaylistWrite(error: Throwable): Boolean =
            error is DomainError.Server && error.code != -460

        internal fun updatingFavoriteDetail(
            detail: PlaylistDetail,
            edits: List<FavoriteEdit>,
            knownTracks: Map<Long, Track>,
        ): PlaylistDetail {
            if (edits.isEmpty()) return detail
            val order = detail.orderedTrackIds.toMutableList()
            val times = detail.addedTimesMs.toMutableMap()
            val loaded = detail.tracks.mapTo(mutableSetOf()) { it.id }
            val fetched = order.take(detail.nextOffset).toMutableSet()
            val unfetchedAdded = mutableSetOf<Long>()
            val existing = buildMap<Long, Track>(detail.tracks.size) {
                for (track in detail.tracks) {
                    if (!containsKey(track.id)) put(track.id, track)
                }
            }
            for (edit in edits.sortedBy { it.revision }) {
                val id = edit.trackId
                if (edit.dateMs != null) times[id] = edit.dateMs else times.remove(id)
                if (edit.liked) {
                    val wasPresent = id in order
                    if (!wasPresent) {
                        val date = edit.dateMs ?: Long.MIN_VALUE
                        val insertAt = order.indexOfFirst { (times[it] ?: Long.MIN_VALUE) <= date }
                        if (insertAt >= 0) order.add(insertAt, id) else order.add(id)
                    }
                    if (id in existing || id in knownTracks) {
                        loaded.add(id)
                        fetched.add(id)
                        unfetchedAdded.remove(id)
                    } else if (!wasPresent) {
                        unfetchedAdded.add(id)
                    }
                } else {
                    order.removeAll { it == id }
                    loaded.remove(id)
                    fetched.remove(id)
                    unfetchedAdded.remove(id)
                }
            }
            val values = order.mapNotNull { id ->
                if (id in loaded) existing[id] ?: knownTracks[id] else null
            }
            val leadingPrefix = order.takeWhile { it in fetched || it in unfetchedAdded }
            val loadedCount = leadingPrefix.count { it in fetched }
            return PlaylistDetail(
                playlist = detail.playlist,
                tracks = values,
                addedTimesMs = times,
                trackIds = order,
                loadedTrackCount = loadedCount,
            )
        }
    }
}
