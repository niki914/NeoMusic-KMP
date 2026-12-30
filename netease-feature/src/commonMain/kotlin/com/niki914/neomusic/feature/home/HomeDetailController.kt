package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class HomeDetailController(
    private val catalogGateway: CatalogGateway,
    private val persistence: HomePersistenceController,
    private val sessionScope: SessionScope,
    private val artworkLoader: ScopedArtworkLoader,
    private val clock: FeatureClock,
    private val stateProvider: () -> HomeState,
    private val scopeProvider: () -> String,
    private val credentialProvider: () -> AuthCredential?,
    private val setDetail: (Long, PlaylistDetail) -> Unit,
    private val rebuildCatalog: () -> Unit,
    private val notifyChanged: () -> Unit,
    private val notifyDetailChanged: (Long) -> Unit,
) {
    private val detailTasks = mutableMapOf<Long, Deferred<PlaylistDetail>>()
    private val refreshedDetails = mutableMapOf<Long, Long>()

    fun clear() {
        detailTasks.clear()
        refreshedDetails.clear()
    }

    suspend fun restoreCachedDetail(id: Long, publish: Boolean = true): PlaylistDetail? {
        coroutineContext.ensureActive()
        stateProvider().cachedDetails[id]?.let { return it }
        val revision = sessionScope.revision
        val owner = scopeProvider()
        val detail = persistence.loadDetail(owner, id)
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        stateProvider().cachedDetails[id]?.let { return it }
        if (detail == null) return null
        setDetail(id, detail)
        rebuildCatalog()
        if (publish) notifyDetailChanged(id)
        return detail
    }

    suspend fun cachedPlaylistCoverFile(id: Long, owner: Long): String? {
        coroutineContext.ensureActive()
        val isChart = stateProvider().isChartPlaylist(id)
        val detail = persistence.loadDetail(owner.toString(), id) ?: return null
        val remote = detail.displayArtworkUrl(isChart = isChart) ?: return null
        coroutineContext.ensureActive()
        return artworkLoader.cachedFilePath(remote)
    }

    suspend fun playlistArtworkFile(id: Long): String? {
        val revision = sessionScope.revision
        restoreCachedDetail(id = id, publish = false)
        joinDetail(id)
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        val existing = stateProvider().cachedDetails[id]
        val detail = if (existing != null && (existing.orderedTrackIds.isEmpty() || existing.nextOffset > 0)) {
            existing
        } else {
            val activeCredential = credentialProvider()
            fetchDetail(id = id, preloadArtwork = false, publish = false) {
                catalogGateway.playlistDetail(id, activeCredential, trackLimit = 1)
            }
        }
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        val remote = detail.displayArtworkUrl(isChart = stateProvider().isChartPlaylist(id, detail.playlist))
            ?: return null
        val file = artworkLoader.resolveFile(remote, cachedOnly = false, demand = ArtworkDemand.FOREGROUND)
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        return file
    }

    suspend fun detail(id: Long, force: Boolean = false): PlaylistDetail {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        restoreCachedDetail(id)
        val joined = joinDetail(id)
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        val cached = stateProvider().cachedDetails[id]
        val isFresh = refreshedDetails[id]?.let { clock.nowEpochMillis() - it < FRESHNESS_TTL_MS } == true
        if (cached != null && (joined != null || (!force && isFresh))) {
            if (cached.hasInitialPage) return cached
            val activeCredential = credentialProvider()
            return fetchDetail(id = id, markRefreshed = true) {
                catalogGateway.loadMorePlaylistTracks(
                    detail = cached,
                    credential = activeCredential,
                    limit = cached.initialPageCount - cached.nextOffset,
                )
            }
        }
        val limit = maxOf(PlaylistDetail.INITIAL_PAGE_SIZE, cached?.nextOffset ?: 0)
        val activeCredential = credentialProvider()
        return fetchDetail(id = id, markRefreshed = true) {
            catalogGateway.playlistDetail(id, activeCredential, trackLimit = limit)
        }
    }

    suspend fun loadMoreDetail(id: Long): PlaylistDetail {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        restoreCachedDetail(id)
        val previousOffset = stateProvider().cachedDetails[id]?.nextOffset ?: 0
        val joined = joinDetail(id)
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        if (joined != null && (joined.isComplete || joined.nextOffset > previousOffset)) return joined
        val cached = stateProvider().cachedDetails[id] ?: return detail(id)
        if (cached.isComplete) return cached
        val activeCredential = credentialProvider()
        return fetchDetail(id = id) {
            catalogGateway.loadMorePlaylistTracks(cached, activeCredential)
        }
    }

    suspend fun completeDetail(id: Long): PlaylistDetail {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        restoreCachedDetail(id)
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        stateProvider().cachedDetails[id]?.takeIf { it.isComplete }?.let { return it }
        joinDetail(id)
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        val cached = stateProvider().cachedDetails[id] ?: detail(id)
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        if (cached.isComplete) return cached
        if (detailTasks[id] != null) {
            joinDetail(id)
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            return completeDetail(id)
        }
        val activeCredential = credentialProvider()
        return fetchDetail(id = id) {
            catalogGateway.completePlaylistTracks(cached, activeCredential)
        }
    }

    suspend fun refreshFeedPreviewCovers(revision: Long, force: Boolean) {
        if (!sessionScope.isCurrentActive(revision)) return
        val state = stateProvider()
        val radarId = state.heroRadarPlaylistId
        val memoryIds = state.memoryPlaylistIds
        coroutineScope {
            val radarJob = async {
                refreshQuickActionPreview(id = radarId, trackLimit = RADAR_PREVIEW_LIMIT, force = force)
            }
            val memoryJobs = memoryIds.map { id ->
                async {
                    refreshQuickActionPreview(id = id, trackLimit = MEMORY_PREVIEW_LIMIT, force = force)
                }
            }
            radarJob.await()
            memoryJobs.awaitAll()
        }
    }

    suspend fun refreshChartPreviewCovers(force: Boolean) {
        val state = stateProvider()
        val hotId = state.hotChart?.numericId
        val otherIds = state.rankPlaylistIds.filter { it != hotId }.take(MAX_OTHER_RANK_CHARTS)
        coroutineScope {
            val hotJob = async {
                refreshQuickActionPreview(id = hotId, trackLimit = HOT_CHART_PREVIEW_LIMIT, force = force)
            }
            val chartJobs = otherIds.map { id ->
                async {
                    refreshQuickActionPreview(id = id, trackLimit = CHART_COVER_PREVIEW_LIMIT, force = force)
                }
            }
            hotJob.await()
            chartJobs.awaitAll()
        }
    }

    suspend fun refreshQuickActionPreview(id: Long?, trackLimit: Int, force: Boolean) {
        if (id == null) return
        val revision = sessionScope.revision
        val activeCredential = credentialProvider()
        try {
            restoreCachedDetail(id)
            if (joinDetail(id) == null) {
                val cached = stateProvider().cachedDetails[id]
                val hasEnoughTracks = cached != null && cached.nextOffset >= minOf(trackLimit, cached.orderedTrackIds.size)
                val isFresh = refreshedDetails[id]?.let { clock.nowEpochMillis() - it < FRESHNESS_TTL_MS } == true
                if (!force && hasEnoughTracks && isFresh) return
                val previous = stateProvider().cachedDetails[id]
                fetchDetail(id = id, markRefreshed = true, preloadArtwork = false) {
                    val preview = catalogGateway.playlistDetail(id, activeCredential, trackLimit = trackLimit)
                    mergePreservingFullerTracks(previous, preview)
                }
            }
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            stateProvider().resolvedPlaylistArtworkUrl(id)?.let { coverUrl ->
                artworkLoader.request(listOf(coverUrl), notifyCached = false, demand = ArtworkDemand.STANDARD)
            }
            notifyChanged()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch preview refresh errors are non-fatal
            sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
        }
    }

    private suspend fun joinDetail(id: Long): PlaylistDetail? {
        val task = detailTasks[id] ?: return null
        val revision = sessionScope.revision
        return try {
            awaitExisting(task, revision)
        } catch (error: CancellationException) {
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) throw error
            null
        }
    }

    private suspend fun awaitExisting(task: Deferred<PlaylistDetail>, revision: Long): PlaylistDetail {
        val value = task.await()
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        return value
    }

    private suspend fun fetchDetail(
        id: Long,
        markRefreshed: Boolean = false,
        preloadArtwork: Boolean = true,
        publish: Boolean = true,
        operation: suspend () -> PlaylistDetail,
    ): PlaylistDetail {
        val revision = sessionScope.revision
        val activeCredential = credentialProvider()
        val task = sessionScope.asyncTracked {
            try {
                val value = try {
                    operation()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) { // githooks:ignore bare-catch auth error reported before rethrowing
                    sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                    coroutineContext.ensureActive()
                    if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                    throw error
                }
                coroutineContext.ensureActive()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                setDetail(id, value)
                if (markRefreshed) refreshedDetails[id] = clock.nowEpochMillis()
                rebuildCatalog()
                persistence.saveDetail(id, value)
                if (publish) notifyDetailChanged(id)
                if (preloadArtwork) {
                    val urls = buildList {
                        value.playlist.artworkUrl?.let(::add)
                        value.tracks.take(ArtworkPrefetchLimits.DETAIL_SONGS).mapNotNullTo(this) { it.artworkUrl }
                    }
                    if (urls.isNotEmpty()) {
                        artworkLoader.request(urls, notifyCached = false, demand = ArtworkDemand.PREFETCH)
                    }
                }
                value
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    detailTasks.remove(id)
                }
            }
        }
        detailTasks[id] = task
        return awaitExisting(task, revision)
    }

    companion object {
        const val FRESHNESS_TTL_MS = 300_000L
        const val RADAR_PREVIEW_LIMIT = 18
        const val HOT_CHART_PREVIEW_LIMIT = 12
        const val MEMORY_PREVIEW_LIMIT = 12
        const val CHART_COVER_PREVIEW_LIMIT = 1
        const val MAX_OTHER_RANK_CHARTS = 10

        internal fun mergePreservingFullerTracks(
            previous: PlaylistDetail?,
            preview: PlaylistDetail,
        ): PlaylistDetail {
            if (previous == null ||
                previous.orderedTrackIds != preview.orderedTrackIds ||
                previous.nextOffset <= preview.nextOffset
            ) {
                return preview
            }
            val replacement = mutableMapOf<Long, Track>()
            for (track in preview.tracks) {
                if (track.id !in replacement) replacement[track.id] = track
            }
            return PlaylistDetail(
                playlist = preview.playlist,
                tracks = previous.tracks.map { replacement[it.id] ?: it },
                addedTimesMs = preview.addedTimesMs,
                trackIds = preview.orderedTrackIds,
                loadedTrackCount = previous.nextOffset,
            )
        }
    }
}
