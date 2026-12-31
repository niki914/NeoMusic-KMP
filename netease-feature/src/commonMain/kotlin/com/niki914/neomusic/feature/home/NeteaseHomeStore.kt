// githooks:ignore-file file-token-limit
package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeQuickActionResult
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.account.RefreshableSessionPort
import com.niki914.neomusic.feature.cache.DailyHistoryStore
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.infra.ArtworkUrlPolicy
import com.niki914.neomusic.feature.infra.AsiaShanghaiCalendar
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.RandomUuidGenerator
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.SessionTaskBag
import com.niki914.neomusic.feature.infra.SystemFeatureClock
import com.niki914.neomusic.feature.infra.UuidGenerator
import com.niki914.neomusic.feature.mvi.MviStore
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

class NeteaseHomeStore(
    catalogGateway: CatalogGateway,
    pageCache: PageCacheStore,
    scope: CoroutineScope,
    dailyHistoryStore: DailyHistoryStore? = null,
    artworkCache: ArtworkCachePort? = null,
    private val clock: FeatureClock = SystemFeatureClock,
    private val uuidGenerator: UuidGenerator = RandomUuidGenerator,
) : MviStore<HomeIntent, HomeState, HomeEffect>(
    HomeState(),
    CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job])),
    ownsScope = true,
), RefreshableSessionPort {

    val sessionScope = SessionScope(this.scope)

    private var credential: AuthCredential? = null
    private val queueArtworkTasks = mutableMapOf<String, Job>()
    private val snapshots = mutableMapOf<String, DailySnapshot>()
    private var actionTracks: List<Track> = emptyList()
    private val referencedTracks = mutableMapOf<Long, Track>()
    private var trackCatalog: List<Track> = emptyList()
    private var cachedPlaylistCategories: Map<Long, HomeCategory>? = null
    private var cachedFeedRef = currentState.feed

    private val cacheWriter = KeyedCacheWriter(cache = pageCache, scope = this.scope)
    private val artworkLoader = ScopedArtworkLoader(
        sessionScope = sessionScope,
        scope = this.scope,
        cache = artworkCache,
        scopeProvider = ::currentScope,
        isReady = { currentState.restored },
        onChange = { urls -> sendEffect(HomeEffect.ArtworkChanged(urls)) },
    )
    private val persistence = HomePersistenceController(
        pageCache, cacheWriter, dailyHistoryStore, sessionScope, ::currentScope,
    )
    private val details = HomeDetailController(
        catalogGateway, persistence, sessionScope, artworkLoader, clock,
        { currentState }, ::currentScope, { credential }, ::setDetail,
        ::rebuildTrackCatalog, ::notifyChanged, { sendEffect(HomeEffect.DetailChanged(it)) },
    )
    private val content = HomeContentController(
        catalogGateway, persistence, sessionScope, artworkLoader, clock, uuidGenerator,
        { currentState }, ::updateState, { credential }, ::currentScope,
        { key, snap -> snapshots[key] = snap }, { snapshots[it] },
        ::rebuildTrackCatalog, ::requestDisplayedArtwork, ::notifyChanged,
    )
    private val roaming = HomeRoamingController(
        catalogGateway, persistence, sessionScope, artworkLoader, clock, uuidGenerator,
        { credential }, { currentState.restored },
        { tracks -> tracks.forEach { referencedTracks[it.id] = it } },
        ::rebuildTrackCatalog, ::notifyChanged,
    )
    private val refreshCoordinator = HomeRefreshCoordinator(
        content, details, roaming, sessionScope, clock, uuidGenerator,
        { currentState }, ::updateState, { credential }, ::notifyChanged,
    )
    private val quickActions = HomeQuickActionsController(
        catalogGateway, persistence, content, roaming, sessionScope, artworkLoader,
        { currentState }, ::updateState, { credential }, { trackCatalog },
        { actionTracks = it }, { referencedTracks[it.id] = it }, { referencedTracks[it] },
        refreshCoordinator::refresh, ::rebuildTrackCatalog, ::notifyChanged,
    )
    private val similarStations = HomeSimilarStationsController(
        catalogGateway, sessionScope, ::updateState, { credential }, { trackCatalog },
        quickActions::likedTrack, { referencedTracks[it] }, { actionTracks = it },
        ::rebuildTrackCatalog, ::notifyChanged,
    )

    override fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) {
        sessionScope.onAuthenticationRequired = handler
    }

    override fun close() {
        artworkLoader.close()
        super.close()
    }

    override suspend fun handleIntent(intent: HomeIntent) {
        when (intent) {
            is HomeIntent.Activate -> activate(intent.session, intent.refresh)
            is HomeIntent.Refresh -> launchIntent { refresh(intent.force) }
            is HomeIntent.Retry -> launchIntent { retry(intent.source) }
            HomeIntent.EnsureStyleCategoriesLoaded -> launchIntent { ensureStyleCategoriesLoaded() }
            is HomeIntent.SelectStyleDailyTag -> launchIntent {
                selectStyleDailyTag(intent.tag.categoryId, listOf(intent.tag.tagId), listOf(intent.tag))
            }
            is HomeIntent.ConsumeRoamingBatch -> consumeRoamingBatch(intent.id)
            is HomeIntent.PerformQuickAction -> launchIntent {
                try {
                    performQuickAction(intent.action, intent.currentTrackId, intent.prependSeedIfNotPlaying)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) { // githooks:ignore bare-catch dispatched quick action failures emit effect
                    sendEffect(HomeEffect.ActionFailed(intent.action, error.message ?: error::class.simpleName.orEmpty()))
                }
            }
        }
    }

    fun currentScope(): String = currentState.userId?.toString() ?: PUBLIC_SCOPE
    val canRequestAutoplay: Boolean get() = currentState.userId != null && credential != null
    val canRequestHeartRecommendations: Boolean get() = quickActions.canRequestHeartRecommendations
    val fallbackSimilarSeedTrack: Track? get() = quickActions.fallbackSimilarSeedTrack
    val cachedTracks: List<Track> get() = if (currentState.userId == null) emptyList() else trackCatalog
    val canRequestQueueArtwork: Boolean get() = currentState.restored && currentState.userId != null

    val dailyArtworkExpiresAtEpochMillis: Long?
        get() {
            val nowMs = clock.nowEpochMillis()
            return if (currentState.daily?.date == AsiaShanghaiCalendar.todayString(nowMs)) {
                AsiaShanghaiCalendar.nextMidnightEpochMillis(nowMs)
            } else null
        }

    fun dailySnapshot(key: String): DailySnapshot? = snapshots[key]
    fun cachedDetail(id: Long): PlaylistDetail? = currentState.cachedDetails[id]
    fun quickActionArtwork(action: HomeQuickAction): String? = quickActions.quickActionArtwork(action)

    fun officialPlaylistCategory(id: Long): HomeCategory? {
        val feed = currentState.feed ?: return null
        if (cachedFeedRef !== feed || cachedPlaylistCategories == null) {
            cachedFeedRef = feed
            cachedPlaylistCategories = HomeSelectors.computePlaylistCategories(currentState)
        }
        return cachedPlaylistCategories?.get(id)
    }

    override suspend fun activate(session: SavedSession?, refresh: Boolean) {
        coroutineContext.ensureActive()
        val nextUserId = session?.profile?.userId
        val nextCredential = session?.credential
        if (!currentState.restored || currentState.userId != nextUserId || credential != nextCredential) {
            val revision = sessionScope.advance()
            val pending = SessionTaskBag()
            artworkLoader.takePending(pending)
            persistence.takePending(pending)
            content.clear()
            refreshCoordinator.clear()
            queueArtworkTasks.clear()
            quickActions.clear()
            similarStations.clear()
            roaming.clear()
            details.clear()
            snapshots.clear()
            actionTracks = emptyList()
            referencedTracks.clear()
            trackCatalog = emptyList()
            cachedPlaylistCategories = null
            cachedFeedRef = null
            credential = null
            updateState { HomeState(sessionRevision = revision) }
            notifyChanged()
            sessionScope.cancelAndDrain(pending)
            if (!sessionScope.isCurrentActive(revision)) return

            credential = nextCredential
            val owner = nextUserId?.toString() ?: PUBLIC_SCOPE
            val date = content.today()
            val signedIn = nextUserId != null
            val restored = persistence.restoreHome(owner, date, signedIn)
            if (!sessionScope.isCurrentActive(revision)) return

            val restoredSnapshots = mutableMapOf<String, DailySnapshot>()
            if (restored.daily != null && HomePersistenceController.matchesDailySnapshot(restored.daily, date)) {
                restoredSnapshots[date] = restored.daily
                restoredSnapshots[restored.daily.id] = restored.daily
            }
            snapshots.putAll(restoredSnapshots)
            roaming.roamingCache = restored.roaming
            updateState {
                copy(
                    userId = nextUserId,
                    sessionRevision = revision,
                    recommendations = restored.recommendations,
                    feed = restored.feed,
                    charts = restored.charts,
                    followedReleases = restored.followed,
                    newSongs = restored.newSongs,
                    styleDaily = restored.styleDaily?.takeIf { it.date == date },
                    styleCategories = restored.categories,
                    daily = if (signedIn) restoredSnapshots[date] else null,
                )
            }
            cachedFeedRef = restored.feed
            cachedPlaylistCategories = null

            val restoreIds = HomeRefreshCoordinator.collectRestoreDetailIds(currentState)
            val restoredDetails = persistence.restorePlaylistDetails(owner, restoreIds)
            if (!sessionScope.isCurrentActive(revision)) return

            val insertedIds = mutableListOf<Long>()
            for ((id, detail) in restoredDetails) {
                if (id !in currentState.cachedDetails) {
                    setDetail(id, detail)
                    insertedIds.add(id)
                }
            }
            rebuildTrackCatalog()
            updateState { copy(restored = true) }
            notifyChanged()
            insertedIds.forEach { sendEffect(HomeEffect.DetailChanged(it)) }
            requestDisplayedArtwork()
            val dailyUrls = currentState.daily?.tracks
                ?.take(ArtworkPrefetchLimits.DETAIL_SONGS)
                ?.mapNotNull { it.artworkUrl }.orEmpty()
            if (dailyUrls.isNotEmpty()) {
                artworkLoader.request(dailyUrls, notifyCached = false, demand = ArtworkDemand.PREFETCH)
            }
        }
        if (refresh) refresh(force = false)
    }

    override suspend fun refreshAfterLogin() = refresh(force = true)
    @Throws(Exception::class)
    suspend fun refreshMissingDailyOnForeground() {
        val activeCredential = credential ?: return
        if (!currentState.restored) return
        val hasTodayDaily = currentState.currentDailySnapshot(content.today())?.tracks?.isNotEmpty() == true
        if (hasTodayDaily || refreshCoordinator.hasActiveRefresh || content.hasActiveDailyRefresh) return
        content.refreshDaily(activeCredential, sessionScope.revision)
    }

    @Throws(Exception::class)
    suspend fun refresh(force: Boolean = true) = refreshCoordinator.refresh(force)
    @Throws(Exception::class)
    suspend fun retry(source: HomeRetrySource) = refreshCoordinator.retry(source)

    fun updateLikedTracks(
        playlistId: Long?,
        tracks: List<Track>,
        likedAtMs: Map<Long, Long>,
        likedIds: Set<Long>,
        orderedLikedIds: List<Long> = emptyList(),
    ) = quickActions.updateLikedTracks(playlistId, tracks, likedAtMs, likedIds, orderedLikedIds)

    fun retainReferencedTracks(ids: Set<Long>, adding: List<Track> = emptyList()): Boolean {
        if (currentState.userId == null) return false
        val retained = mutableMapOf<Long, Track>()
        for (track in trackCatalog) {
            if (track.id in ids && track.id !in retained) retained[track.id] = track
        }
        for (track in adding) {
            if (track.id in ids) retained[track.id] = track
        }
        if (referencedTracks == retained) return false
        referencedTracks.clear()
        referencedTracks.putAll(retained)
        rebuildTrackCatalog()
        return true
    }

    @Throws(Exception::class)
    suspend fun restoreCachedTracks(ids: Set<Long>): List<Track> = content.restoreCachedTracks(ids) { trackCatalog }
    @Throws(Exception::class)
    suspend fun loadDailySnapshot(id: String): DailySnapshot? = content.loadDailySnapshot(id)
    @Throws(Exception::class)
    suspend fun loadStyleDailySnapshot(force: Boolean = false): StyleDailySnapshot = content.loadStyleDailySnapshot(force)
    @Throws(Exception::class)
    suspend fun selectStyleDailyTag(categoryId: Long, tagIds: List<Long>, fallbackTags: List<StyleTag> = emptyList()): StyleDailySnapshot =
        content.selectStyleDailyTag(categoryId, tagIds, fallbackTags)
    @Throws(Exception::class)
    suspend fun ensureStyleCategoriesLoaded() = content.ensureStyleCategoriesLoaded()

    @Throws(Exception::class)
    suspend fun restoreCachedDetail(id: Long, publish: Boolean = true): PlaylistDetail? = details.restoreCachedDetail(id, publish)
    @Throws(Exception::class)
    suspend fun detail(id: Long, force: Boolean = false): PlaylistDetail = details.detail(id, force)
    @Throws(Exception::class)
    suspend fun loadMoreDetail(id: Long): PlaylistDetail = details.loadMoreDetail(id)
    @Throws(Exception::class)
    suspend fun completeDetail(id: Long): PlaylistDetail = details.completeDetail(id)
    @Throws(Exception::class)
    suspend fun playlistArtworkFile(id: Long): String? = details.playlistArtworkFile(id)
    @Throws(Exception::class)
    suspend fun cachedPlaylistCoverFile(id: Long, owner: Long): String? = details.cachedPlaylistCoverFile(id, owner)

    @Throws(Exception::class)
    suspend fun performQuickAction(
        action: HomeQuickAction,
        currentTrackId: Long? = null,
        prependSeedIfNotPlaying: Boolean = false,
    ): HomeQuickActionResult = quickActions.performQuickAction(action, currentTrackId, prependSeedIfNotPlaying)

    @Throws(Exception::class)
    suspend fun performSimilarArtistStation(cardId: String, artistIds: List<Long>): List<Track> =
        similarStations.performSimilarArtistStation(cardId, artistIds)

    @Throws(Exception::class)
    suspend fun performSimilarSongStation(cardId: String, trackIds: List<Long>): List<Track> =
        similarStations.performSimilarSongStation(cardId, trackIds)

    @Throws(Exception::class)
    suspend fun heartRecommendations(seedId: Long): List<Track> = quickActions.heartRecommendations(seedId)
    @Throws(Exception::class)
    suspend fun nextRoamingTracks(): List<Track> = roaming.nextRoamingTracks()
    fun consumeRoamingBatch(id: String) = roaming.consumeRoamingBatch(id)

    @Throws(Exception::class)
    suspend fun autoplaySimilarTracks(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        excluding: Set<Long> = emptySet(),
    ): List<Track> = roaming.autoplaySimilarTracks(sourceType, sourceIds, excluding)

    @Throws(Exception::class)
    suspend fun nextSimilarRoamingTracks(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        relaySeedIds: List<Long> = emptyList(),
        excluding: Set<Long> = emptySet(),
    ): List<Track> = roaming.nextSimilarRoamingTracks(sourceType, sourceIds, relaySeedIds, excluding)

    fun cachedArtworkUrl(remote: String): String? = artworkLoader.cachedUrl(remote)
    @Throws(Exception::class)
    suspend fun cachedArtworkFile(remote: String): String? = artworkLoader.cachedFilePath(remote)
    @Throws(Exception::class)
    suspend fun resolveArtworkFile(remote: String, cachedOnly: Boolean = false): String? =
        artworkLoader.resolveFile(remote, cachedOnly)

    fun requestDisplayedArtwork() {
        val urls = HomeRefreshCoordinator.collectDisplayedArtworkUrls(
            state = currentState,
            fallbackSimilarSeedTrack = fallbackSimilarSeedTrack,
            quickActionArtwork = ::quickActionArtwork,
        )
        if (urls.isNotEmpty()) {
            artworkLoader.request(urls, notifyCached = false, demand = ArtworkDemand.PREFETCH)
        }
    }

    fun requestArtwork(urls: List<String>, notifyCached: Boolean = true, demand: ArtworkDemand = ArtworkDemand.STANDARD) =
        artworkLoader.request(urls, notifyCached, demand)

    fun requestQueueArtwork(remote: String, foreground: Boolean, after: Job? = null): Job? {
        if (!canRequestQueueArtwork || !ArtworkUrlPolicy.isHttpsUrl(remote)) {
            after?.cancel()
            return null
        }
        if (after == null && cachedArtworkUrl(remote) != null) {
            sendEffect(HomeEffect.ArtworkChanged(setOf(remote)))
            return null
        }
        val revision = sessionScope.revision
        val id = uuidGenerator.nextUuid()
        val job = sessionScope.launchTracked {
            try {
                if (after != null) {
                    try {
                        after.join()
                    } catch (error: CancellationException) {
                        after.cancel()
                        throw error
                    }
                    if (!sessionScope.isCurrentActive(revision) || cachedArtworkUrl(remote) != null) return@launchTracked
                }
                artworkLoader.resolveFile(remote, cachedOnly = false, demand = if (foreground) ArtworkDemand.FOREGROUND else ArtworkDemand.PREFETCH)
            } finally {
                if (sessionScope.isCurrent(revision)) queueArtworkTasks.remove(id)
            }
        }
        queueArtworkTasks[id] = job
        return job
    }

    @Throws(Exception::class)
    suspend fun flush() = persistence.flush()

    fun setDetail(id: Long, detail: PlaylistDetail) {
        updateState { copy(cachedDetails = cachedDetails + (id to detail), detailsRevision = detailsRevision + 1L) }
    }

    private fun rebuildTrackCatalog() {
        val next = HomeRefreshCoordinator.buildTrackCatalog(
            state = currentState,
            snapshots = snapshots,
            actionTracks = actionTracks,
            roamingTracks = roaming.roamingCache?.tracks.orEmpty(),
            referencedTracks = referencedTracks.values,
        )
        if (next != trackCatalog) {
            trackCatalog = next
            updateState { copy(trackCatalogRevision = trackCatalogRevision + 1L) }
        }
    }

    private fun notifyChanged() = sendEffect(HomeEffect.Changed)

    private fun launchIntent(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch dispatched intent errors route to onError
                onError(error)
            }
        }
    }

    companion object {
        const val PUBLIC_SCOPE = "public"
        const val FRESHNESS_TTL_MS = 300_000L
    }
}
