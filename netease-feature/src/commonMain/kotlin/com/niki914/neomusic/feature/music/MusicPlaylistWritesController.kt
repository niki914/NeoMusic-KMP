package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DomainErrorPolicy
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistChange
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.TrackChange
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class MusicPlaylistWritesController(
    private val catalogGateway: CatalogGateway,
    private val playlistWriteGateway: PlaylistWriteGateway,
    private val sessionScope: SessionScope,
    private val clock: FeatureClock,
    private val runAuthorized: suspend (suspend (AuthCredential) -> Unit) -> Unit,
    private val runAuthorizedValue: suspend (suspend (AuthCredential) -> Any?) -> Any?,
    private val userIdProvider: () -> Long?,
    private val stateProvider: () -> MusicState,
    private val updateState: (MusicState.() -> MusicState) -> Unit,
    private val details: MutableMap<Long, PlaylistDetail>,
    private val detailDatesMs: MutableMap<Long, Long>,
    private val detailTasks: MutableMap<Long, Deferred<Boolean>>,
    private val writingPlaylistIds: MutableSet<Long>,
    private val getListWriteRevision: () -> Long,
    private val bumpListWriteRevision: () -> Unit,
    private val restorePlaylist: suspend (Long) -> Unit,
    private val applyDetail: (PlaylistDetail, Boolean, Int?) -> Unit,
    private val saveSummary: () -> Unit,
    private val refreshPlaylists: suspend (Long, Long) -> Boolean,
) {
    suspend fun setPlaylistSubscribed(id: Long, subscribed: Boolean) {
        val ownerId = userIdProvider() ?: throw DomainError.AuthenticationRequired
        val existing = stateProvider().playlists.firstOrNull { it.id == id }
        if (existing != null && (existing.creatorId == ownerId || existing.isFavorites)) {
            return
        }
        val revision = sessionScope.revision
        if (!writingPlaylistIds.add(id)) {
            throw PlaylistWriteFailure.Message("Playlist write already in progress")
        }
        try {
            var writeFailure: Throwable? = null
            try {
                runAuthorized { cred -> playlistWriteGateway.setPlaylistSubscribed(id, subscribed, cred) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch reconciles transient write failures
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session invalidated")
                if (!DomainErrorPolicy.shouldReconcileWrite(error)) throw error
                writeFailure = error
            }
            val readVersion = getListWriteRevision()
            if (writeFailure != null) {
                val value = fetchPlaylists(ownerId)
                if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
                val confirmed = value.firstOrNull { it.id == id && it.isSubscribed == true }
                if ((confirmed != null) != subscribed) throw writeFailure
                applyPlaylistSubscriptionUpdate(id, subscribed, value, confirmed, readVersion)
                return
            }
            val fetched = try {
                fetchPlaylists(ownerId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) { // githooks:ignore bare-catch post-write refresh is best effort
                null
            }
            if (!sessionScope.isCurrentActive(revision)) return
            val confirmed = fetched?.firstOrNull { it.id == id && it.isSubscribed == true }
            applyPlaylistSubscriptionUpdate(id, subscribed, fetched, confirmed, readVersion)
        } finally {
            if (sessionScope.isCurrent(revision)) writingPlaylistIds.remove(id)
        }
    }

    suspend fun createAccountPlaylist(name: String, isPublic: Boolean, creatorName: String): Long {
        val ownerId = userIdProvider() ?: throw DomainError.AuthenticationRequired
        if (stateProvider().isOffline) {
            throw PlaylistWriteFailure.Message("Creating a playlist requires network connectivity")
        }
        val revision = sessionScope.revision
        val id = try {
            runAuthorizedValue { cred ->
                playlistWriteGateway.createPlaylist(name, isPublic, cred)
            } as Long
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch unconfirmed creation triggers playlist refresh
            if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
            if (isUnconfirmedCreationError(error)) {
                refreshPlaylists(ownerId, revision)
                if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
                throw PlaylistWriteFailure.CreationUnconfirmed
            }
            throw error
        }
        if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
        val item = Playlist(
            id = id,
            title = name,
            creator = creatorName,
            creatorId = ownerId,
            artworkUrl = null,
            trackCount = 0,
            isFavorites = false,
            createTimeMs = clock.nowEpochMillis(),
            privacy = if (isPublic) 0 else 10,
            specialType = 0,
        )
        bumpListWriteRevision()
        val updatedPlaylists = listOf(item) + stateProvider().playlists.filterNot { it.id == id }
        updateState { copy(playlists = updatedPlaylists) }
        applyDetail(PlaylistDetail(item, emptyList(), emptyMap(), emptyList(), 0), true, null)
        saveSummary()
        return id
    }

    suspend fun changeAccountPlaylist(playlistId: Long, change: PlaylistChange) {
        val ownerId = userIdProvider()
        if (ownerId == null || stateProvider().playlists.none { it.id == playlistId && it.isManageable(ownerId) }) {
            throw DomainError.AuthenticationRequired
        }
        if (stateProvider().isOffline) {
            throw PlaylistWriteFailure.Message("Editing a playlist requires network connectivity")
        }
        val revision = sessionScope.revision
        if (!writingPlaylistIds.add(playlistId)) {
            throw PlaylistWriteFailure.Message("Playlist write already in progress")
        }
        try {
            detailTasks[playlistId]?.await()
            if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
            restorePlaylist(playlistId)
            if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
            val existing = details[playlistId]
            val prefetched = prefetchedTracksForChange(change, existing, stateProvider().tracks)
            try {
                val detail = runAuthorizedValue { cred ->
                    playlistWriteGateway.writePlaylist(change, playlistId, ownerId, cred, existing, prefetched)
                } as PlaylistDetail?
                if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
                if (detail != null) {
                    val updatedPlaylists = stateProvider().playlists.map {
                        if (it.id == playlistId) detail.playlist else it
                    }
                    updateState { copy(playlists = updatedPlaylists) }
                    applyDetail(detail, true, null)
                    if (detail.hasInitialPage) {
                        detailDatesMs[playlistId] = clock.nowEpochMillis()
                    } else {
                        detailDatesMs.remove(playlistId)
                    }
                } else {
                    details.remove(playlistId)
                    updateState {
                        copy(
                            playlists = playlists.filterNot { it.id == playlistId },
                            playlistTracks = playlistTracks - playlistId,
                            morePlaylistIds = morePlaylistIds - playlistId,
                        )
                    }
                }
                bumpListWriteRevision()
                saveSummary()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch reconciles playlist detail before rethrowing
                if (!sessionScope.isCurrentActive(revision)) throw CancellationException("Session invalidated")
                val fresh = try {
                    runAuthorizedValue { cred ->
                        catalogGateway.playlistDetail(
                            id = playlistId,
                            credential = cred,
                            trackLimit = maxOf(PlaylistDetail.INITIAL_PAGE_SIZE, existing?.nextOffset ?: 0),
                            prefetched = existing?.tracks.orEmpty(),
                        )
                    } as PlaylistDetail
                } catch (reconcileError: CancellationException) {
                    throw reconcileError
                } catch (_: Throwable) { // githooks:ignore bare-catch original write error takes precedence
                    null
                }
                if (fresh != null && sessionScope.isCurrent(revision)) {
                    applyDetail(fresh, true, null)
                    val updatedPlaylists = stateProvider().playlists.map {
                        if (it.id == playlistId) fresh.playlist else it
                    }
                    updateState { copy(playlists = updatedPlaylists) }
                    bumpListWriteRevision()
                    saveSummary()
                }
                throw error
            }
        } finally {
            if (sessionScope.isCurrent(revision)) writingPlaylistIds.remove(playlistId)
        }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun confirmedEditingOrder(id: Long): List<Long> {
        val ownerId = userIdProvider() ?: throw DomainError.AuthenticationRequired
        val revision = sessionScope.revision
        val existing = details[id]
        val detail = runAuthorizedValue { cred ->
            catalogGateway.playlistDetail(
                id = id,
                credential = cred,
                trackLimit = maxOf(existing?.nextOffset ?: 0, PlaylistDetail.INITIAL_PAGE_SIZE),
                prefetched = existing?.tracks.orEmpty(),
            )
        } as PlaylistDetail
        currentCoroutineContext().ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session invalidated")
        val ids = detail.trackIds
        if (detail.playlist.id != id || !detail.playlist.isManageable(ownerId) ||
            ids == null || ids.size != detail.playlist.trackCount
        ) {
            throw PlaylistWriteFailure.Message("无法确认歌单的编辑权限或完整曲序，请刷新后再试。")
        }
        applyDetail(detail, true, null)
        return ids
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun fetchPlaylists(ownerId: Long): List<Playlist> =
        runAuthorizedValue { cred -> catalogGateway.playlists(ownerId, cred) } as List<Playlist>

    private fun applyPlaylistSubscriptionUpdate(
        id: Long,
        subscribed: Boolean,
        fetched: List<Playlist>?,
        confirmed: Playlist?,
        readVersion: Long,
    ) {
        val current = stateProvider().playlists
        val next = if (subscribed) {
            if (fetched != null && confirmed != null && getListWriteRevision() == readVersion) {
                fetched
            } else if (confirmed != null) {
                val index = current.indexOfFirst { it.id == id }
                if (index >= 0) current.toMutableList().apply { set(index, confirmed) } else current + confirmed
            } else {
                val ownerId = userIdProvider()
                val index = current.indexOfFirst { it.id == id }
                if (index >= 0) {
                    val item = current[index]
                    if (item.creatorId != ownerId && !item.isFavorites) {
                        current.toMutableList().apply { set(index, item.copy(isSubscribed = true)) }
                    } else {
                        current
                    }
                } else {
                    details[id]?.playlist?.let { cached ->
                        val updated = if (cached.creatorId != ownerId && !cached.isFavorites) {
                            cached.copy(isSubscribed = true)
                        } else {
                            cached
                        }
                        current + updated
                    } ?: current
                }
            }
        } else {
            if (fetched != null && confirmed == null && getListWriteRevision() == readVersion) {
                fetched
            } else {
                current.filterNot { it.id == id && it.isSubscribed == true }
            }
        }
        updateState { copy(playlists = next) }
        bumpListWriteRevision()
        saveSummary()
    }

    companion object {
        internal fun isUnconfirmedCreationError(error: Throwable): Boolean = when (error) {
            is DomainError.Http -> error.statusCode in 500..599 || error.statusCode == 408
            is DomainError.Network,
            is DomainError.InvalidResponse,
            is DomainError.EmptyResponse,
            -> true
            else -> false
        }

        internal fun prefetchedTracksForChange(
            change: PlaylistChange,
            existing: PlaylistDetail?,
            storeTracks: Map<Long, Track>,
        ): List<Track> {
            val trackChange = (change as? PlaylistChange.Tracks)?.change ?: return emptyList()
            val referenced = when (trackChange) {
                is TrackChange.Prepend -> trackChange.trackIds
                is TrackChange.Edit -> trackChange.desired
                is TrackChange.Remove -> emptyList()
            }
            val seen = existing?.tracks?.mapTo(mutableSetOf()) { it.id } ?: mutableSetOf()
            return referenced.mapNotNull { id ->
                if (seen.add(id)) storeTracks[id] else null
            }
        }
    }
}
