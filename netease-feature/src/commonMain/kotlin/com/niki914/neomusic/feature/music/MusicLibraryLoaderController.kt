package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class MusicLibraryLoaderController(
    private val catalogGateway: CatalogGateway,
    private val persistence: MusicLibraryPersistence,
    private val artworkLoader: ScopedArtworkLoader,
    private val favorites: MusicFavoritesController,
    private val sessionScope: SessionScope,
    private val clock: FeatureClock,
    private val runAuthorizedValue: suspend (suspend (AuthCredential) -> Any?) -> Any?,
    private val userIdProvider: () -> Long?,
    private val stateProvider: () -> MusicState,
    private val updateState: (MusicState.() -> MusicState) -> Unit,
    private val saveSummary: () -> Unit,
) {
    val details = mutableMapOf<Long, PlaylistDetail>()
    val restoredPlaylists = mutableSetOf<Long>()
    val detailDatesMs = mutableMapOf<Long, Long>()
    val writingPlaylistIds = mutableSetOf<Long>()
    val detailTasks = mutableMapOf<Long, Deferred<Boolean>>()

    private val failedLoads = mutableMapOf<Long, PlaylistLoadMode>()
    private val detailTaskModes = mutableMapOf<Long, PlaylistLoadMode>()
    private var refreshedAtMs: Long? = null
    private var refreshTask: Job? = null
    private var refreshIsForced: Boolean = false
    var listWriteRevision: Long = 0L

    fun resetBeforeDrain() {
        detailTasks.clear()
        detailTaskModes.clear()
        refreshTask = null
        refreshIsForced = false
        writingPlaylistIds.clear()
    }

    fun resetAfterDrain() {
        details.clear()
        restoredPlaylists.clear()
        detailDatesMs.clear()
        failedLoads.clear()
        refreshedAtMs = null
    }

    fun presentedDetail(id: Long): PlaylistDetail? =
        details[id]?.let { favorites.presentedDetail(it, userIdProvider()) }

    fun hasReceivedPlaylistPage(id: Long): Boolean =
        presentedDetail(id)?.hasInitialPage == true

    fun hasMorePlaylist(id: Long): Boolean {
        val detail = presentedDetail(id)
        if (detail != null) return !detail.isComplete
        return stateProvider().playlists.firstOrNull { it.id == id }?.let { it.trackCount > 0 } ?: false
    }

    fun playlistTotalCount(id: Long): Int =
        presentedDetail(id)?.orderedTrackIds?.size
            ?: stateProvider().playlists.firstOrNull { it.id == id }?.trackCount
            ?: 0

    suspend fun refresh(force: Boolean = false) {
        val ownerId = userIdProvider() ?: return
        currentCoroutineContext().ensureActive()
        val revision = sessionScope.revision
        while (refreshTask != null) {
            val existing = refreshTask ?: break
            val existingForced = refreshIsForced
            existing.join()
            if (!sessionScope.isCurrentActive(revision)) return
            if (!force || existingForced) return
        }
        val lastRefreshed = refreshedAtMs
        if (!force && lastRefreshed != null && clock.nowEpochMillis() - lastRefreshed < NeteaseMusicStore.TTL_MS) {
            return
        }
        val job = sessionScope.launchTracked {
            updateState { copy(isLoading = true, error = null) }
            try {
                val (listsOk, likesOk) = coroutineScope {
                    val lists = async { refreshPlaylists(ownerId, revision) }
                    val likes = async { refreshLikes(ownerId, revision) }
                    lists.await() to likes.await()
                }
                if (!sessionScope.isCurrentActive(revision)) return@launchTracked
                if (listsOk && likesOk) {
                    refreshedAtMs = clock.nowEpochMillis()
                }
                val favoritesPlaylist = stateProvider().playlists.firstOrNull { it.isFavorites }
                if (favoritesPlaylist != null) {
                    loadPlaylist(favoritesPlaylist.id, force = force)
                }
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    refreshTask = null
                    refreshIsForced = false
                    updateState { copy(isLoading = false) }
                }
            }
        }
        refreshTask = job
        refreshIsForced = force
        job.join()
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun refreshPlaylists(ownerId: Long, revision: Long): Boolean {
        val start = listWriteRevision
        return try {
            val value = runAuthorizedValue { cred -> catalogGateway.playlists(ownerId, cred) } as List<Playlist>
            if (!sessionScope.isCurrentActive(revision)) return false
            if (listWriteRevision != start) return true
            updateState { copy(playlists = value) }
            saveSummary()
            artworkLoader.request(
                value.take(ArtworkPrefetchLimits.PLAYLIST_COVERS).mapNotNull { it.artworkUrl },
                demand = ArtworkDemand.PREFETCH,
            )
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch refresh failure populates error state
            if (sessionScope.isCurrent(revision)) updateState { copy(error = error.message) }
            false
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun refreshLikes(ownerId: Long, revision: Long): Boolean {
        val read = favorites.favoriteWriteRevision
        return try {
            val value = runAuthorizedValue { cred -> catalogGateway.likedIds(ownerId, cred) } as Set<Long>
            if (!sessionScope.isCurrentActive(revision)) return false
            favorites.applyRefreshedLikes(value, read)
            saveSummary()
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch refresh failure populates error state
            if (sessionScope.isCurrent(revision)) updateState { copy(error = error.message) }
            false
        }
    }

    suspend fun loadFavorites(force: Boolean = false) {
        val favoritesId = loadFavoritesPreview(force = force) ?: return
        completePlaylist(favoritesId)
    }

    suspend fun loadFavoritesPreview(force: Boolean = false): Long? {
        if (userIdProvider() == null) return null
        currentCoroutineContext().ensureActive()
        val revision = sessionScope.revision
        refresh(force = force)
        if (!sessionScope.isCurrentActive(revision)) return null
        val favoritesPlaylist = stateProvider().playlists.firstOrNull { it.isFavorites } ?: return null
        if (force && stateProvider().playlistErrors[favoritesPlaylist.id] != null) return null
        loadPlaylist(favoritesPlaylist.id, force = false)
        if (!sessionScope.isCurrentActive(revision) || stateProvider().playlistErrors[favoritesPlaylist.id] != null) {
            return null
        }
        return favoritesPlaylist.id
    }

    suspend fun loadPlaylist(id: Long, force: Boolean = false) {
        currentCoroutineContext().ensureActive()
        val revision = sessionScope.revision
        detailTasks[id]?.let { existing ->
            val mode = detailTaskModes[id]
            existing.await()
            if (!sessionScope.isCurrentActive(revision)) return
            if (!force || mode == PlaylistLoadMode.REFRESH) return
        }
        val failed = failedLoads[id]
        if (!force && failed != null) {
            load(id, failed)
            return
        }
        val cachedAt = detailDatesMs[id]
        if (!force && hasReceivedPlaylistPage(id) && cachedAt != null &&
            clock.nowEpochMillis() - cachedAt < NeteaseMusicStore.TTL_MS
        ) {
            return
        }
        load(id, PlaylistLoadMode.REFRESH)
    }

    suspend fun loadMorePlaylist(id: Long) {
        val revision = sessionScope.revision
        val offset = details[id]?.nextOffset
        detailTasks[id]?.let { existing ->
            existing.await()
            if (!sessionScope.isCurrentActive(revision)) return
            if (details[id]?.nextOffset != offset) return
        }
        currentCoroutineContext().ensureActive()
        if (details[id]?.isComplete != false) return
        load(id, PlaylistLoadMode.MORE)
    }

    suspend fun completePlaylist(id: Long): Boolean {
        val revision = sessionScope.revision
        currentCoroutineContext().ensureActive()
        if (details[id]?.isComplete == true) return true
        detailTasks[id]?.await()
        if (!sessionScope.isCurrentActive(revision)) return false
        if (details[id]?.isComplete == true) return true
        val completed = load(id, PlaylistLoadMode.COMPLETE)
        return completed && sessionScope.isCurrentActive(revision)
    }

    suspend fun resolveReferencedTracks(ids: Set<Long>): List<Track> =
        MusicTrackResolver.resolveReferencedTracks(
            ids, catalogGateway, userIdProvider(), stateProvider, updateState, runAuthorizedValue,
        )

    suspend fun restoreCachedTracks(ids: Set<Long>): List<Track> =
        MusicTrackResolver.restoreCachedTracks(
            ids, persistence, userIdProvider(), stateProvider, runAuthorizedValue,
        )

    suspend fun restorePlaylist(id: Long) {
        currentCoroutineContext().ensureActive()
        if (id in restoredPlaylists) return
        val ownerId = userIdProvider() ?: return
        val cacheScope = ownerId.toString()
        val read = favorites.favoriteWriteRevision
        val cached = runAuthorizedValue { persistence.loadPlaylist(cacheScope, id) } as PlaylistDetail?
        if (!restoredPlaylists.add(id)) return
        if (cached != null) apply(cached, persist = false, favoriteRead = read)
    }

    suspend fun prepareEditingTracks(id: Long): List<Long> {
        restorePlaylist(id)
        details[id]?.trackIds?.let { return it }
        val loaded = load(id, PlaylistLoadMode.REFRESH)
        val ids = details[id]?.trackIds
        if (!loaded || ids == null) {
            throw PlaylistWriteFailure.Message("请联网载入一次歌单后再编辑。")
        }
        return ids
    }

    fun adoptCachedPlaylist(detail: PlaylistDetail, ownerId: Long) {
        val id = detail.playlist.id
        if (ownerId != userIdProvider() || details[id] != null || detailTasks[id] != null) return
        restoredPlaylists.add(id)
        apply(detail, persist = false)
    }

    fun apply(incoming: PlaylistDetail, persist: Boolean = true, favoriteRead: Int? = null) {
        var detail = incoming
        val ownerId = userIdProvider()
        if (favoriteRead != null && incoming.playlist.isFavorites && incoming.playlist.creatorId == ownerId) {
            detail = favorites.applyProtectedEdits(incoming, favoriteRead)
        }
        val id = detail.playlist.id
        val existing = details[id]
        if (detail.tracks.isEmpty() && detail.orderedTrackIds.isNotEmpty() && existing != null && existing.tracks.isNotEmpty()) {
            detail = MusicTrackResolver.preserveExistingTracks(existing, detail)
        }
        val isOwnedFavorites = detail.playlist.isFavorites && detail.playlist.creatorId == ownerId
        val prevTracks = stateProvider().tracks
        val likedIds = stateProvider().likedIds
        val likedContentChanged = detail.tracks.any { track ->
            (isOwnedFavorites || track.id in likedIds) && prevTracks[track.id] != track
        }
        details[id] = detail
        val updatedPlaylists = if (ownerId != null && detail.playlist.isManageable(ownerId)) {
            val currentPlaylists = stateProvider().playlists
            val index = currentPlaylists.indexOfFirst { it.id == id }
            if (index >= 0 && (persist || currentPlaylists[index].privacy == null)) {
                currentPlaylists.toMutableList().apply { set(index, detail.playlist) }
            } else {
                null
            }
        } else {
            null
        }
        val updatedTracks = prevTracks.toMutableMap()
        for (track in detail.tracks) {
            if (track.unavailable && updatedTracks[track.id]?.unavailable == false) continue
            updatedTracks[track.id] = track
        }
        updateState {
            copy(
                playlists = updatedPlaylists ?: playlists,
                tracks = updatedTracks,
                playlistTracks = if (isOwnedFavorites) playlistTracks - id else playlistTracks + (id to detail.tracks.map { it.id }),
                likedTrackRevision = if (likedContentChanged) likedTrackRevision + 1 else likedTrackRevision,
                morePlaylistIds = if (detail.isComplete) morePlaylistIds - id else morePlaylistIds + id,
            )
        }
        if (updatedPlaylists != null && persist) saveSummary()
        if (isOwnedFavorites) {
            favorites.mergeConfirmedLikeDates(detail.addedTimesMs)
            favorites.publishFavorites(playlistId = id)
        }
        if (persist) {
            restoredPlaylists.add(id)
            val revision = sessionScope.revision
            val scopeKey = ownerId?.toString()
            if (scopeKey != null) {
                persistence.savePlaylist(scopeKey, detail) {
                    sessionScope.isCurrent(revision) && userIdProvider() == ownerId
                }
            }
            if (detail.playlist.isFavorites) saveSummary()
        }
    }

    private suspend fun load(id: Long, mode: PlaylistLoadMode): Boolean {
        if (id in writingPlaylistIds) return false
        currentCoroutineContext().ensureActive()
        detailTasks[id]?.let { return it.await() }
        val revision = sessionScope.revision
        detailTaskModes[id] = mode
        val deferred = sessionScope.asyncTracked {
            try {
                performLoadPlaylist(id, mode)
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    detailTasks.remove(id)
                    detailTaskModes.remove(id)
                }
            }
        }
        detailTasks[id] = deferred
        return deferred.await()
    }

    private suspend fun performLoadPlaylist(id: Long, mode: PlaylistLoadMode): Boolean {
        updateState {
            copy(
                loadingPlaylists = loadingPlaylists + id,
                playlistErrors = playlistErrors - id,
            )
        }
        failedLoads.remove(id)
        val revision = sessionScope.revision
        return try {
            restorePlaylist(id)
            val existing = details[id]
            if (mode != PlaylistLoadMode.REFRESH && existing?.isComplete == true) return true
            val read = favorites.favoriteWriteRevision
            val detail = runAuthorizedValue { cred ->
                when (mode) {
                    PlaylistLoadMode.REFRESH -> catalogGateway.playlistDetail(
                        id = id,
                        credential = cred,
                        trackLimit = maxOf(PlaylistDetail.INITIAL_PAGE_SIZE, existing?.nextOffset ?: 0),
                        prefetched = existing?.tracks.orEmpty(),
                    )
                    PlaylistLoadMode.MORE -> {
                        val current = existing ?: throw DomainError.InvalidResponse("Missing playlist detail")
                        catalogGateway.loadMorePlaylistTracks(current, cred)
                    }
                    PlaylistLoadMode.COMPLETE -> {
                        if (existing == null) catalogGateway.playlistDetail(id, cred)
                        else catalogGateway.completePlaylistTracks(existing, cred)
                    }
                }
            } as PlaylistDetail
            if (!sessionScope.isCurrentActive(revision)) return false
            apply(detail, persist = true, favoriteRead = read)
            if (mode == PlaylistLoadMode.REFRESH) detailDatesMs[id] = clock.nowEpochMillis()
            val urls = buildList {
                detail.playlist.artworkUrl?.let(::add)
                detail.tracks.take(ArtworkPrefetchLimits.DETAIL_SONGS).mapNotNullTo(this) { it.artworkUrl }
            }
            if (urls.isNotEmpty()) artworkLoader.request(urls, demand = ArtworkDemand.PREFETCH)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch playlist load error populates playlistErrors
            if (sessionScope.isCurrent(revision)) {
                updateState {
                    copy(playlistErrors = playlistErrors + (id to (error.message ?: error::class.simpleName.orEmpty())))
                }
                failedLoads[id] = mode
            }
            false
        } finally {
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(loadingPlaylists = loadingPlaylists - id) }
            }
        }
    }
}
