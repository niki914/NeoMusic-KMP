package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.HomeActionError
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeQuickActionResult
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class HomeQuickActionsController(
    private val catalogGateway: CatalogGateway,
    private val persistence: HomePersistenceController,
    private val content: HomeContentController,
    private val roaming: HomeRoamingController,
    private val sessionScope: SessionScope,
    private val artworkLoader: ScopedArtworkLoader,
    private val stateProvider: () -> HomeState,
    private val updateState: (HomeState.() -> HomeState) -> Unit,
    private val credentialProvider: () -> AuthCredential?,
    private val catalogProvider: () -> List<Track>,
    private val setActionTracks: (List<Track>) -> Unit,
    private val putReferencedTrack: (Track) -> Unit,
    private val getReferencedTrack: (Long) -> Track?,
    private val refreshAll: suspend (Boolean) -> Unit,
    private val rebuildCatalog: () -> Unit,
    private val notifyChanged: () -> Unit,
) {
    private var likedTrackIds: Set<Long> = emptySet()
    private var likedSeedId: Long? = null
    private var likedTracks: MutableMap<Long, Track> = mutableMapOf()
    private val quickActionTasks = mutableMapOf<HomeQuickAction, Deferred<HomeQuickActionResult>>()

    fun clear() {
        likedTrackIds = emptySet()
        likedSeedId = null
        likedTracks.clear()
        quickActionTasks.clear()
    }

    fun likedTrack(id: Long): Track? = likedTracks[id]

    val canRequestHeartRecommendations: Boolean
        get() = stateProvider().userId != null &&
            credentialProvider() != null &&
            (stateProvider().heroHeartPlaylistId ?: 0L) > 0L

    val fallbackSimilarSeedTrack: Track?
        get() {
            val state = stateProvider()
            if (state.userId == null) return null
            likedSeedId?.let { likedTracks[it] }?.takeIf { it.id > 0L && !it.unavailable }?.let { return it }
            state.currentDailySnapshot(content.today())?.tracks?.firstOrNull { it.id > 0L && !it.unavailable }?.let { return it }
            return state.fallbackFeedSong
        }

    fun quickActionArtwork(action: HomeQuickAction): String? {
        val state = stateProvider()
        val today = content.today()
        return when (action) {
            HomeQuickAction.DAILY_SONGS -> state.currentDailySnapshot(today)?.tracks?.firstOrNull()?.artworkUrl
            HomeQuickAction.STYLE_DAILY_SONGS -> state.currentStyleDailySnapshot(today)?.tracks?.firstOrNull()?.artworkUrl
            HomeQuickAction.HOT_SONGS -> state.hotChart?.numericId?.let { state.chartFirstSongArtworkUrl(it) }
            HomeQuickAction.HEART_MODE -> likedSeedId?.let { likedTracks[it]?.artworkUrl }
            HomeQuickAction.PRIVATE_RADAR -> state.radarPlaylist?.artworkUrl
            HomeQuickAction.PRIVATE_ROAMING -> roaming.roamingCache?.tracks?.firstOrNull()?.artworkUrl
            HomeQuickAction.SIMILAR_SONGS -> fallbackSimilarSeedTrack?.artworkUrl
        }
    }

    fun updateLikedTracks(
        playlistId: Long?,
        tracks: List<Track>,
        likedAtMs: Map<Long, Long>,
        likedIds: Set<Long>,
        orderedLikedIds: List<Long> = emptyList(),
    ) {
        if (stateProvider().userId == null) return
        val previousSeedId = likedSeedId
        val previousSeedArtwork = previousSeedId?.let { likedTracks[it]?.artworkUrl }
        updateState { copy(likedPlaylistId = playlistId) }
        val nextLiked = mutableMapOf<Long, Track>()
        for (track in tracks) {
            if (track.id > 0L && !track.unavailable && track.id !in nextLiked) {
                nextLiked[track.id] = track
            }
        }
        likedTracks = nextLiked
        val unavailable = tracks.filter { it.unavailable }.mapTo(mutableSetOf()) { it.id }
        val availableIds = likedIds.filterTo(mutableSetOf()) { it > 0L && it !in unavailable }
        val datedSeed = likedAtMs.entries
            .filter { it.key in availableIds }
            .maxByOrNull { it.value }
            ?.key
        likedTrackIds = availableIds
        likedSeedId = datedSeed
            ?: orderedLikedIds.firstOrNull { it in availableIds }
            ?: likedSeedId?.takeIf { it in availableIds }
        val currentSeedArtwork = likedSeedId?.let { likedTracks[it]?.artworkUrl }
        if ((previousSeedId != likedSeedId || previousSeedArtwork != currentSeedArtwork) && currentSeedArtwork != null) {
            artworkLoader.request(listOf(currentSeedArtwork))
        }
    }

    suspend fun loadLikedSeed(credential: AuthCredential): Track {
        var seedId = likedSeedId
        if (seedId == null) {
            if (likedTrackIds.isEmpty()) throw HomeActionError.NoLikedSongs
            val playlistId = stateProvider().likedPlaylistId ?: throw HomeActionError.NoFavoritePlaylist
            val detail = catalogGateway.playlistDetail(playlistId, credential, trackLimit = 1)
            seedId = detail.addedTimesMs.entries
                .filter { it.key in likedTrackIds }
                .maxByOrNull { it.value }
                ?.key
                ?: detail.orderedTrackIds.firstOrNull { it in likedTrackIds }
            detail.tracks.firstOrNull { it.id == seedId && !it.unavailable }?.let { return it }
        }
        val resolvedId = seedId ?: throw HomeActionError.NoLikedSongs
        likedTracks[resolvedId]?.let { return it }
        return catalogGateway.tracks(listOf(resolvedId), credential)
            .firstOrNull { it.id == resolvedId && !it.unavailable }
            ?: throw HomeActionError.NoLikedSongs
    }

    suspend fun heartRecommendations(seedId: Long): List<Track> {
        val activeCredential = credentialProvider() ?: throw HomeActionError.NoFavoritePlaylist
        val playlistId = stateProvider().heroHeartPlaylistId?.takeIf { it > 0L }
            ?: throw HomeActionError.NoFavoritePlaylist
        if (seedId <= 0L) throw HomeActionError.NoFavoritePlaylist
        val tracks = roaming.continuationBatch(signedIn = true) {
            catalogGateway.intelligenceModeTracks(playlistId, seedId, activeCredential)
        }
        if (stateProvider().heroHeartPlaylistId != playlistId) {
            throw CancellationException("Heart playlist changed")
        }
        setActionTracks(tracks)
        rebuildCatalog()
        return tracks
    }

    suspend fun performQuickAction(
        action: HomeQuickAction,
        currentTrackId: Long? = null,
        prependSeedIfNotPlaying: Boolean = false,
    ): HomeQuickActionResult {
        coroutineContext.ensureActive()
        val revision = sessionScope.revision
        val activeCredential = credentialProvider()
        while (true) {
            val pending = quickActionTasks[action] ?: break
            try {
                val result = pending.await()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                return result
            } catch (error: CancellationException) {
                if (!sessionScope.isCurrent(revision)) throw error
                if (pending.isCancelled) continue
                throw error
            }
        }
        updateState { copy(quickActionStates = quickActionStates + (action to HomeQuickActionState.Loading)) }
        notifyChanged()
        val task = sessionScope.asyncTracked {
            try {
                val result = executeQuickAction(action, activeCredential, revision, currentTrackId, prependSeedIfNotPlaying)
                coroutineContext.ensureActive()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                val playable = if (result is HomeQuickActionResult.Tracks) {
                    val valid = HomeRoamingHelpers.deduplicateValidTracks(result.tracks)
                    if (valid.isEmpty()) throw HomeActionError.EmptySongs
                    setActionTracks(valid)
                    rebuildCatalog()
                    HomeQuickActionResult.Tracks(valid)
                } else {
                    result
                }
                updateState { copy(quickActionStates = quickActionStates - action) }
                notifyChanged()
                playable
            } catch (error: CancellationException) {
                if (sessionScope.isCurrent(revision)) {
                    updateState { copy(quickActionStates = quickActionStates - action) }
                    notifyChanged()
                }
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate quickActionStates
                sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                if (sessionScope.isCurrent(revision)) {
                    val message = error.message ?: error::class.simpleName.orEmpty()
                    updateState {
                        copy(quickActionStates = quickActionStates + (action to HomeQuickActionState.Failed(message)))
                    }
                    notifyChanged()
                }
                throw error
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    quickActionTasks.remove(action)
                }
            }
        }
        quickActionTasks[action] = task
        return try {
            val result = task.await()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
            result
        } catch (error: CancellationException) {
            task.cancel()
            throw error
        }
    }

    private suspend fun executeQuickAction(
        action: HomeQuickAction,
        activeCredential: AuthCredential?,
        revision: Long,
        currentTrackId: Long?,
        prependSeedIfNotPlaying: Boolean,
    ): HomeQuickActionResult {
        if (action != HomeQuickAction.HOT_SONGS && activeCredential == null) {
            throw HomeActionError.LoginRequired
        }
        return when (action) {
            HomeQuickAction.DAILY_SONGS -> {
                if (stateProvider().currentDailySnapshot(content.today())?.tracks.isNullOrEmpty()) {
                    content.refreshDaily(activeCredential, revision)
                }
                coroutineContext.ensureActive()
                val snapshot = stateProvider().currentDailySnapshot(content.today())
                if (snapshot == null || snapshot.tracks.isEmpty()) {
                    stateProvider().dailyError?.let { throw HomeActionError.RequestFailed(it) }
                    throw HomeActionError.EmptySongs
                }
                HomeQuickActionResult.Daily(snapshot)
            }
            HomeQuickAction.STYLE_DAILY_SONGS -> {
                if (stateProvider().currentStyleDailySnapshot(content.today())?.tracks.isNullOrEmpty()) {
                    content.refreshStyleDaily(activeCredential, revision)
                }
                coroutineContext.ensureActive()
                val snapshot = stateProvider().currentStyleDailySnapshot(content.today())
                if (snapshot == null || snapshot.tracks.isEmpty()) {
                    stateProvider().styleDailyError?.let { throw HomeActionError.RequestFailed(it) }
                    throw HomeActionError.EmptySongs
                }
                HomeQuickActionResult.StyleDaily(snapshot)
            }
            HomeQuickAction.HOT_SONGS -> {
                if (stateProvider().hotChart == null) {
                    val value = catalogGateway.homeCharts(activeCredential)
                    coroutineContext.ensureActive()
                    if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                    updateState { copy(charts = value, chartsError = null) }
                    persistence.saveCharts(value)
                }
                val resource = stateProvider().hotChart ?: throw HomeActionError.NoHotChart
                val playlist = HomeSelectors.playlist(resource) ?: throw HomeActionError.NoHotChart
                HomeQuickActionResult.PlaylistItem(playlist)
            }
            HomeQuickAction.PRIVATE_RADAR -> {
                if (stateProvider().radarPlaylist == null) {
                    refreshAll(true)
                }
                coroutineContext.ensureActive()
                val resource = stateProvider().radarPlaylist ?: run {
                    stateProvider().feedError?.let { throw HomeActionError.RequestFailed(it) }
                    throw HomeActionError.NoRadar
                }
                val playlist = HomeSelectors.playlist(resource) ?: throw HomeActionError.NoRadar
                HomeQuickActionResult.PlaylistItem(playlist)
            }
            HomeQuickAction.HEART_MODE -> {
                val credential = activeCredential ?: throw HomeActionError.LoginRequired
                val playlistId = stateProvider().heroHeartPlaylistId?.takeIf { it > 0L }
                    ?: throw HomeActionError.NoFavoritePlaylist
                val seed = resolveHeartSeed(credential)
                coroutineContext.ensureActive()
                if (!sessionScope.isCurrent(revision)) throw CancellationException("Session changed")
                likedSeedId = seed.id
                likedTracks[seed.id] = seed
                putReferencedTrack(seed)
                val intelligence = catalogGateway.intelligenceModeTracks(playlistId, seed.id, credential)
                HomeQuickActionResult.Tracks(listOf(seed) + intelligence)
            }
            HomeQuickAction.PRIVATE_ROAMING -> {
                val batch = roaming.prepareRoaming()
                HomeQuickActionResult.Roaming(batch.id, batch.tracks)
            }
            HomeQuickAction.SIMILAR_SONGS -> executeSimilarSongs(activeCredential, currentTrackId, prependSeedIfNotPlaying)
        }
    }

    private suspend fun executeSimilarSongs(
        activeCredential: AuthCredential?,
        currentTrackId: Long?,
        prependSeedIfNotPlaying: Boolean,
    ): HomeQuickActionResult {
        var resolvedSeedId = currentTrackId?.takeIf { it > 0L } ?: fallbackSimilarSeedTrack?.id
        if (resolvedSeedId == null && activeCredential != null &&
            likedTrackIds.isNotEmpty() && (stateProvider().likedPlaylistId ?: 0L) > 0L
        ) {
            val loadedSeed = try {
                loadLikedSeed(activeCredential)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch fallback seed lookup is best effort
                null
            }
            if (loadedSeed != null) {
                likedSeedId = loadedSeed.id
                likedTracks[loadedSeed.id] = loadedSeed
                resolvedSeedId = loadedSeed.id
            }
        }
        val seedId = resolvedSeedId?.takeIf { it > 0L } ?: throw HomeActionError.NoCurrentOnlineSong
        val similar = catalogGateway.similarTracks(seedId, activeCredential)
        if (similar.isEmpty()) throw HomeActionError.EmptySongs
        val seedModel = if (prependSeedIfNotPlaying) {
            (likedTracks[seedId] ?: catalogProvider().firstOrNull { it.id == seedId && !it.unavailable })
                ?.takeIf { !it.unavailable }
        } else {
            null
        }
        return HomeQuickActionResult.Tracks(if (seedModel != null) listOf(seedModel) + similar else similar)
    }

    private suspend fun resolveHeartSeed(credential: AuthCredential): Track {
        val state = stateProvider()
        state.heroHeartSeedTrack?.let { return it }
        val cardSeedId = state.heroHeartSeedTrackId
        if (cardSeedId != null) {
            val cached = likedTracks[cardSeedId]
                ?: getReferencedTrack(cardSeedId)
                ?: catalogProvider().firstOrNull { it.id == cardSeedId && !it.unavailable }
            if (cached != null && !cached.unavailable) return cached
            val fetched = try {
                catalogGateway.tracks(listOf(cardSeedId), credential)
                    .firstOrNull { it.id == cardSeedId && !it.unavailable }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch falls back to liked playlist seed
                null
            }
            if (fetched != null) return fetched
        }
        return loadLikedSeed(credential)
    }
}
