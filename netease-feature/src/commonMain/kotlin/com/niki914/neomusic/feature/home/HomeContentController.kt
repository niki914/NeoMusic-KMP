package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeActionError
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.infra.AsiaShanghaiCalendar
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.UuidGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class HomeContentController(
    private val catalogGateway: CatalogGateway,
    private val persistence: HomePersistenceController,
    private val sessionScope: SessionScope,
    private val artworkLoader: ScopedArtworkLoader,
    private val clock: FeatureClock,
    private val uuidGenerator: UuidGenerator,
    private val stateProvider: () -> HomeState,
    private val updateState: (HomeState.() -> HomeState) -> Unit,
    private val credentialProvider: () -> AuthCredential?,
    private val scopeProvider: () -> String,
    private val putDailySnapshot: (String, DailySnapshot) -> Unit,
    private val getDailySnapshot: (String) -> DailySnapshot?,
    private val rebuildCatalog: () -> Unit,
    private val requestDisplayedArtwork: () -> Unit,
    private val notifyChanged: () -> Unit,
) {
    private var dailyRefresh: Pair<String, Job>? = null

    internal val hasActiveDailyRefresh: Boolean get() = dailyRefresh?.second?.isActive == true

    fun clear() {
        dailyRefresh = null
    }

    fun today(): String = AsiaShanghaiCalendar.todayString(clock.nowEpochMillis())

    suspend fun refreshCharts(credential: AuthCredential?, revision: Long) {
        try {
            val value = catalogGateway.homeCharts(credential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            updateState { copy(charts = value, chartsError = null) }
            persistence.saveCharts(value)
            notifyChanged()
            requestDisplayedArtwork()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate chartsError state
            sessionScope.reportAuthError(error, revision, signedIn = credential != null)
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(chartsError = error.message ?: error::class.simpleName.orEmpty()) }
                notifyChanged()
            }
        }
    }

    suspend fun refreshFollowed(credential: AuthCredential?, revision: Long) {
        if (credential == null) return
        try {
            val value = catalogGateway.followedArtistReleases(
                credential = credential,
                cached = stateProvider().followedReleases,
            )
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            updateState { copy(followedReleases = value, followedReleasesError = null) }
            persistence.saveFollowed(value)
            notifyChanged()
            requestDisplayedArtwork()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate followedReleasesError state
            sessionScope.reportAuthError(error, revision, signedIn = true)
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(followedReleasesError = error.message ?: error::class.simpleName.orEmpty()) }
                notifyChanged()
            }
        }
    }

    suspend fun refreshFeed(credential: AuthCredential?, revision: Long, force: Boolean) {
        try {
            val shouldShuffle = force && stateProvider().feed?.heroCards != null
            val value = catalogGateway.homeRecommendFeed(credential, refresh = shouldShuffle)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            persistence.saveFeed(value)
            updateState { copy(feed = value, feedError = null) }
            rebuildCatalog()
            notifyChanged()
            requestDisplayedArtwork()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate feedError state
            sessionScope.reportAuthError(error, revision, signedIn = credential != null)
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(feedError = error.message ?: error::class.simpleName.orEmpty()) }
                notifyChanged()
            }
        }
    }

    suspend fun refreshRecommendations(credential: AuthCredential?, revision: Long) {
        if (stateProvider().feedHasRecommendedPlaylists) {
            updateState { copy(recommendationsError = null) }
            return
        }
        try {
            coroutineContext.ensureActive()
            val items = catalogGateway.homeRecommendations(credential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            updateState { copy(recommendations = items, recommendationsError = null) }
            persistence.saveRecommendations(items)
            notifyChanged()
            requestDisplayedArtwork()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate recommendationsError state
            sessionScope.reportAuthError(error, revision, signedIn = credential != null)
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(recommendationsError = error.message ?: error::class.simpleName.orEmpty()) }
                notifyChanged()
            }
        }
    }

    suspend fun refreshNewSongs(credential: AuthCredential?, revision: Long) {
        if (stateProvider().feedHasNewSongs) {
            updateState { copy(newSongsError = null) }
            return
        }
        try {
            val tracks = catalogGateway.newTracks(credential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            val resources = tracks.filter { it.id > 0L && !it.unavailable }.map {
                HomeResource(
                    resourceType = "song",
                    resourceId = it.id.toString(),
                    track = it,
                )
            }
            val value = HomeBlock(
                blockCode = NEW_SONGS_BLOCK_CODE,
                uiElement = HomeElement(subTitle = HomeTextTitle("新歌速递")),
                creatives = listOf(HomeCreative(creativeId = NEW_SONGS_BLOCK_CODE, resources = resources)),
            )
            updateState { copy(newSongs = value, newSongsError = null) }
            persistence.saveNewSongs(value)
            rebuildCatalog()
            notifyChanged()
            requestDisplayedArtwork()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate newSongsError state
            sessionScope.reportAuthError(error, revision, signedIn = credential != null)
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(newSongsError = error.message ?: error::class.simpleName.orEmpty()) }
                notifyChanged()
            }
        }
    }

    suspend fun refreshDaily(credential: AuthCredential?, revision: Long) {
        if (credential == null || !sessionScope.isCurrent(revision)) return
        val date = today()
        val pending = dailyRefresh
        if (pending != null && pending.first == date) {
            pending.second.join()
            return
        }
        dailyRefresh?.second?.cancel()
        val job = sessionScope.launchTracked {
            try {
                loadDaily(credential, revision, date)
            } finally {
                if (sessionScope.isCurrent(revision) && dailyRefresh?.first == date) {
                    dailyRefresh = null
                }
            }
        }
        dailyRefresh = date to job
        job.join()
    }

    private suspend fun loadDaily(credential: AuthCredential, revision: Long, date: String) {
        try {
            coroutineContext.ensureActive()
            val tracks = catalogGateway.dailyRecommendations(credential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            val previous = getDailySnapshot(date)
            val snapshotId = if (previous?.tracks?.map { it.id } == tracks.map { it.id }) {
                previous.id
            } else {
                uuidGenerator.nextUuid()
            }
            val snapshot = DailySnapshot(date = date, tracks = tracks, id = snapshotId)
            val userId = stateProvider().userId ?: 0L
            persistence.writeDailyArchive(userId, snapshot)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            putDailySnapshot(snapshot.id, snapshot)
            putDailySnapshot(date, snapshot)
            updateState { copy(daily = snapshot, dailyError = null) }
            rebuildCatalog()
            persistence.saveDaily(snapshot, snapshot.id)
            persistence.saveDaily(snapshot, date)
            notifyChanged()
            requestDisplayedArtwork()
            val urls = tracks.take(ArtworkPrefetchLimits.DETAIL_SONGS).mapNotNull { it.artworkUrl }
            if (urls.isNotEmpty()) {
                artworkLoader.request(urls, notifyCached = false, demand = ArtworkDemand.PREFETCH)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate dailyError state
            sessionScope.reportAuthError(error, revision, signedIn = true)
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(dailyError = error.message ?: error::class.simpleName.orEmpty()) }
                notifyChanged()
            }
        }
    }

    suspend fun refreshStyleDaily(credential: AuthCredential?, revision: Long) {
        if (credential == null) return
        try {
            coroutineContext.ensureActive()
            val date = today()
            val (tags, tracks) = catalogGateway.styleDailyRecommendations(credential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) return
            val previous = stateProvider().styleDaily
            val sameContent = previous?.date == date &&
                previous.tracks.map { it.id } == tracks.map { it.id } &&
                previous.activeTags == tags
            val snapshotId = if (sameContent) previous.id else uuidGenerator.nextUuid()
            val snapshot = StyleDailySnapshot(
                date = date,
                activeTags = tags,
                tracks = tracks,
                id = snapshotId,
            )
            updateState { copy(styleDaily = snapshot, styleDailyError = null) }
            rebuildCatalog()
            persistence.saveStyleDaily(snapshot, date)
            notifyChanged()
            requestDisplayedArtwork()
            val urls = tracks.take(ArtworkPrefetchLimits.DETAIL_SONGS).mapNotNull { it.artworkUrl }
            if (urls.isNotEmpty()) {
                artworkLoader.request(urls, notifyCached = false, demand = ArtworkDemand.PREFETCH)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate styleDailyError state
            sessionScope.reportAuthError(error, revision, signedIn = true)
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(styleDailyError = error.message ?: error::class.simpleName.orEmpty()) }
                notifyChanged()
            }
        }
    }

    suspend fun refreshStyleCategoriesIfNeeded(credential: AuthCredential?, revision: Long, force: Boolean) {
        if (credential == null) return
        if (!force && stateProvider().styleCategories.isNotEmpty()) return
        try {
            coroutineContext.ensureActive()
            val categories = catalogGateway.styleDailyConfigs(credential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision) || categories.isEmpty()) return
            updateState { copy(styleCategories = categories) }
            persistence.saveStyleCategories(categories)
            notifyChanged()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch style category fetch is optional
        }
    }

    suspend fun ensureStyleCategoriesLoaded() {
        val activeCredential = credentialProvider() ?: return
        if (stateProvider().styleCategories.isNotEmpty()) return
        refreshStyleCategoriesIfNeeded(activeCredential, sessionScope.revision, force = true)
    }

    suspend fun loadStyleDailySnapshot(force: Boolean = false): StyleDailySnapshot {
        val activeCredential = credentialProvider() ?: throw HomeActionError.LoginRequired
        val revision = sessionScope.revision
        if (stateProvider().styleCategories.isEmpty()) {
            sessionScope.launchTracked { ensureStyleCategoriesLoaded() }
        }
        val date = today()
        if (!force) {
            stateProvider().currentStyleDailySnapshot(date)?.takeIf { it.tracks.isNotEmpty() }?.let { return it }
        }
        refreshStyleDaily(activeCredential, revision)
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        stateProvider().currentStyleDailySnapshot(today())?.takeIf { it.tracks.isNotEmpty() }?.let { return it }
        stateProvider().styleDailyError?.let { throw HomeActionError.RequestFailed(it) }
        throw HomeActionError.EmptySongs
    }

    suspend fun selectStyleDailyTag(categoryId: Long, tagIds: List<Long>, fallbackTags: List<StyleTag> = emptyList()): StyleDailySnapshot {
        val activeCredential = credentialProvider() ?: throw HomeActionError.LoginRequired
        val revision = sessionScope.revision
        updateState { copy(isSwitchingStyleTag = true) }
        notifyChanged()
        try {
            catalogGateway.saveStyleDailyTag(categoryId, tagIds, activeCredential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            val (tags, tracks) = catalogGateway.styleDailyRecommendations(activeCredential)
            coroutineContext.ensureActive()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            val date = today()
            val resolvedTags = tags.ifEmpty { fallbackTags }
            val snapshot = StyleDailySnapshot(date = date, activeTags = resolvedTags, tracks = tracks)
            updateState { copy(styleDaily = snapshot, styleDailyError = null) }
            rebuildCatalog()
            persistence.saveStyleDaily(snapshot, date)
            notifyChanged()
            val urls = tracks.take(ArtworkPrefetchLimits.DETAIL_SONGS).mapNotNull { it.artworkUrl }
            if (urls.isNotEmpty()) {
                artworkLoader.request(urls, notifyCached = false, demand = ArtworkDemand.PREFETCH)
            }
            return snapshot
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch auth error reported before rethrowing
            sessionScope.reportAuthError(error, revision, signedIn = true)
            throw error
        } finally {
            if (sessionScope.isCurrent(revision)) {
                updateState { copy(isSwitchingStyleTag = false) }
                notifyChanged()
            }
        }
    }

    suspend fun loadDailySnapshot(id: String): DailySnapshot? {
        coroutineContext.ensureActive()
        if (stateProvider().userId == null || !AsiaShanghaiCalendar.isValidDailySnapshotKey(id)) return null
        getDailySnapshot(id)?.let { return it }
        val revision = sessionScope.revision
        val owner = scopeProvider()
        val snapshot = persistence.loadDailySnapshot(owner, id)
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
        getDailySnapshot(id)?.let { return it }
        if (snapshot == null) return null
        putDailySnapshot(id, snapshot)
        putDailySnapshot(snapshot.id, snapshot)
        rebuildCatalog()
        persistence.saveDaily(snapshot, id)
        notifyChanged()
        return snapshot
    }

    suspend fun restoreCachedTracks(ids: Set<Long>, catalogProvider: () -> List<Track>): List<Track> {
        if (stateProvider().userId == null || ids.isEmpty()) return emptyList()
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        val owner = scopeProvider()
        val loaded = catalogProvider().filter { it.id in ids }
        val loadedIds = loaded.mapTo(mutableSetOf()) { it.id }
        val missing = ids - loadedIds
        if (missing.isEmpty()) return loaded
        val recovered = persistence.readCachedTracks(missing, owner)
        coroutineContext.ensureActive()
        if (!sessionScope.isCurrent(revision)) return emptyList()
        return loaded + recovered
    }

    companion object {
        const val NEW_SONGS_BLOCK_CODE = "NEOMUSIC_NEW_SONGS"
    }
}
