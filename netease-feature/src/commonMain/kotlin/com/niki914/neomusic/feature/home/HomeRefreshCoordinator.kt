package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.UuidGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class HomeRefreshCoordinator(
    private val content: HomeContentController,
    private val details: HomeDetailController,
    private val roaming: HomeRoamingController,
    private val sessionScope: SessionScope,
    private val clock: FeatureClock,
    private val uuidGenerator: UuidGenerator,
    private val stateProvider: () -> HomeState,
    private val updateState: (HomeState.() -> HomeState) -> Unit,
    private val credentialProvider: () -> AuthCredential?,
    private val notifyChanged: () -> Unit,
) {
    private var refreshTask: Job? = null
    private var refreshId: String? = null
    private var refreshIsForced = false
    private var lastRefreshMs: Long? = null
    private val sourceTasks = mutableMapOf<HomeRetrySource, Job>()
    private val sourceTaskIds = mutableMapOf<HomeRetrySource, String>()

    internal val hasActiveRefresh: Boolean get() = refreshTask?.isActive == true

    fun clear() {
        refreshTask = null
        refreshId = null
        refreshIsForced = false
        lastRefreshMs = null
        sourceTasks.clear()
        sourceTaskIds.clear()
    }

    suspend fun refresh(force: Boolean = true) {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        val pending = refreshTask
        if (pending != null) {
            if (!force || refreshIsForced) {
                pending.join()
                return
            }
            pending.cancel()
            pending.join()
            if (!sessionScope.isCurrentActive(revision)) return
            refreshTask?.let {
                it.join()
                return
            }
        }
        val lastMs = lastRefreshMs
        val nowMs = clock.nowEpochMillis()
        val today = content.today()
        val state = stateProvider()
        if (!force &&
            lastMs != null &&
            nowMs - lastMs < FRESHNESS_TTL_MS &&
            (state.userId == null || state.daily?.date == today)
        ) {
            return
        }
        val activeCredential = credentialProvider()
        val id = uuidGenerator.nextUuid()
        refreshId = id
        refreshIsForced = force
        val job = sessionScope.launchTracked {
            try {
                coroutineScope {
                    val dailyJob = async { content.refreshDaily(activeCredential, revision) }
                    val styleDailyJob = async { content.refreshStyleDaily(activeCredential, revision) }
                    val styleConfigJob = async { content.refreshStyleCategoriesIfNeeded(activeCredential, revision, force) }
                    val roamingJob = async { roaming.refreshRoaming(force) }
                    val feedJob = async { refreshSource(HomeRetrySource.FEED, activeCredential, revision, force) }
                    val chartsJob = async { refreshSource(HomeRetrySource.CHARTS, activeCredential, revision, force) }
                    feedJob.await()
                    val feedPreviewsJob = async { details.refreshFeedPreviewCovers(revision, force) }
                    val followedFallbackJob = async { refreshFollowedFallbackIfNeeded(activeCredential, revision, force) }
                    chartsJob.await()
                    if (sessionScope.isCurrentActive(revision)) {
                        details.refreshChartPreviewCovers(force)
                    }
                    awaitAll(dailyJob, styleDailyJob, styleConfigJob, roamingJob, feedPreviewsJob, followedFallbackJob)
                }
            } finally {
                if (sessionScope.isCurrent(revision) && refreshId == id) {
                    refreshTask = null
                    refreshId = null
                    val finalState = stateProvider()
                    if (finalState.dailyError == null && finalState.feedError == null) {
                        lastRefreshMs = clock.nowEpochMillis()
                    }
                }
            }
        }
        refreshTask = job
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        }
    }

    suspend fun retry(source: HomeRetrySource) {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        val state = stateProvider()
        val shouldRetryFailedFeedDuringRefresh = source == HomeRetrySource.FEED &&
            state.feedError != null &&
            HomeRetrySource.FEED !in state.refreshingSources
        val activeRefresh = refreshTask
        if (activeRefresh != null && activeRefresh.isActive && !shouldRetryFailedFeedDuringRefresh) {
            activeRefresh.join()
            return
        }
        refreshSource(source, credentialProvider(), revision, force = true)
        if (source != HomeRetrySource.FEED || !sessionScope.isCurrentActive(revision) || stateProvider().feedError != null) {
            return
        }
        coroutineScope {
            val feedPreviews = async { details.refreshFeedPreviewCovers(revision, force = false) }
            val chartPreviews = async { details.refreshChartPreviewCovers(force = false) }
            awaitAll(feedPreviews, chartPreviews)
        }
        val finalState = stateProvider()
        if (sessionScope.isCurrentActive(revision) && finalState.dailyError == null && finalState.feedError == null) {
            lastRefreshMs = clock.nowEpochMillis()
        }
    }

    private suspend fun refreshFollowedFallbackIfNeeded(
        activeCredential: AuthCredential?,
        revision: Long,
        force: Boolean,
    ) {
        val state = stateProvider()
        if (!sessionScope.isCurrentActive(revision) ||
            state.feedError != null ||
            !state.feed?.heroCards.isNullOrEmpty()
        ) {
            return
        }
        refreshSource(HomeRetrySource.FOLLOWED_RELEASES, activeCredential, revision, force)
    }

    private suspend fun refreshSource(
        source: HomeRetrySource,
        activeCredential: AuthCredential?,
        revision: Long,
        force: Boolean,
    ) {
        while (true) {
            val pending = sourceTasks[source] ?: break
            pending.join()
            if (!pending.isCancelled || !sessionScope.isCurrentActive(revision)) return
        }
        if (!sessionScope.isCurrentActive(revision)) return
        val id = uuidGenerator.nextUuid()
        sourceTaskIds[source] = id
        updateState { copy(refreshingSources = refreshingSources + source) }
        val job = sessionScope.launchTracked {
            try {
                if (!sessionScope.isCurrentActive(revision)) return@launchTracked
                when (source) {
                    HomeRetrySource.FEED -> content.refreshFeed(activeCredential, revision, force)
                    HomeRetrySource.RECOMMENDATIONS -> content.refreshRecommendations(activeCredential, revision)
                    HomeRetrySource.CHARTS -> content.refreshCharts(activeCredential, revision)
                    HomeRetrySource.FOLLOWED_RELEASES -> content.refreshFollowed(activeCredential, revision)
                    HomeRetrySource.NEW_SONGS -> content.refreshNewSongs(activeCredential, revision)
                }
            } finally {
                if (sessionScope.isCurrent(revision) && sourceTaskIds[source] == id) {
                    sourceTasks.remove(source)
                    sourceTaskIds.remove(source)
                    updateState { copy(refreshingSources = refreshingSources - source) }
                    notifyChanged()
                }
            }
        }
        sourceTasks[source] = job
        notifyChanged()
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        }
    }

    companion object {
        const val FRESHNESS_TTL_MS = 300_000L

        internal fun collectRestoreDetailIds(state: HomeState): List<Long> = buildSet {
            state.hotChart?.numericId?.let(::add)
            state.radarPlaylist?.numericId?.let(::add)
            state.heroRadarPlaylistId?.let(::add)
            addAll(state.memoryPlaylistIds)
            addAll(state.rankPlaylistIds)
        }.filter { it !in state.cachedDetails }

        internal fun collectDisplayedArtworkUrls(
            state: HomeState,
            fallbackSimilarSeedTrack: Track?,
            quickActionArtwork: (HomeQuickAction) -> String?,
        ): List<String> = buildList {
            state.heroCards.mapNotNullTo(this) { it.artworkUrl }
            state.heroCards.forEach { it.artists.orEmpty().mapNotNullTo(this) { artist -> artist.artworkUrl } }
            state.heroReleaseCandidates.mapNotNullTo(this) { it.resource.artworkUrl }
            state.heroFeaturedPlaylists.mapNotNullTo(this) { it.artworkUrl }
            fallbackSimilarSeedTrack?.artworkUrl?.let(::add)
            state.memoryPlaylistIds.mapNotNullTo(this) { state.cachedDetails[it]?.playlist?.artworkUrl }
            state.displayFeedBlocks.forEach { it.resources.mapNotNullTo(this) { resource -> resource.artworkUrl } }
            HomeQuickAction.entries.mapNotNullTo(this) { quickActionArtwork(it) }
        }

        internal fun buildTrackCatalog(
            state: HomeState,
            snapshots: Map<String, DailySnapshot>,
            actionTracks: List<Track>,
            roamingTracks: List<Track>,
            referencedTracks: Collection<Track>,
        ): List<Track> {
            val byId = mutableMapOf<Long, Track>()
            fun addAll(tracks: List<Track>) {
                for (track in tracks) {
                    if (track.id !in byId) byId[track.id] = track
                }
            }
            state.cachedDetails.values.forEach { addAll(it.tracks) }
            snapshots.values.forEach { addAll(it.tracks) }
            state.styleDaily?.tracks?.let(::addAll)
            state.displayFeedBlocks.forEach { block -> block.resources.mapNotNull { it.track }.let(::addAll) }
            state.heroCards.mapNotNull { it.seedTrack }.let(::addAll)
            addAll(actionTracks)
            addAll(roamingTracks)
            addAll(referencedTracks.toList())
            return byId.values.sortedBy { it.id }
        }
    }
}
