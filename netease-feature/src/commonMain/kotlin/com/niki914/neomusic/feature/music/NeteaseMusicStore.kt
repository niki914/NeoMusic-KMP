package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.gateway.PlaybackGateway
import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.*
import com.niki914.neomusic.feature.account.MusicSessionPort
import com.niki914.neomusic.feature.cache.NeteasePlaybackReportStore
import com.niki914.neomusic.feature.cache.OnlineAudioCacheStore
import com.niki914.neomusic.feature.cache.OnlineStreamCachePlan
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.NetworkPathMonitor
import com.niki914.neomusic.feature.infra.RandomUuidGenerator
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.SessionTaskBag
import com.niki914.neomusic.feature.infra.SystemFeatureClock
import com.niki914.neomusic.feature.infra.UuidGenerator
import com.niki914.neomusic.feature.mvi.MviStore
import com.niki914.neomusic.feature.persistence.KeyValueStore
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class NeteaseMusicStore(
    catalogGateway: CatalogGateway,
    playlistWriteGateway: PlaylistWriteGateway,
    playbackGateway: PlaybackGateway,
    lyricsGateway: LyricsGateway,
    pageCache: PageCacheStore,
    preferences: KeyValueStore,
    scope: CoroutineScope,
    private val onlineAudioCacheStore: OnlineAudioCacheStore? = null,
    private val playbackReportStore: NeteasePlaybackReportStore? = null,
    artworkCache: ArtworkCachePort? = null,
    networkPathMonitor: NetworkPathMonitor? = null,
    private val clock: FeatureClock = SystemFeatureClock,
    uuidGenerator: UuidGenerator = RandomUuidGenerator,
    networkTypeDebounceMs: Long = DEFAULT_NETWORK_TYPE_DEBOUNCE_MS,
    ownsScope: Boolean = false,
) : MviStore<MusicIntent, MusicState, MusicEffect>(MusicState(), scope, ownsScope), MusicSessionPort {

    private val supervisorJob = SupervisorJob(scope.coroutineContext[Job])
    private val storeScope = CoroutineScope(scope.coroutineContext + supervisorJob)

    val sessionScope = SessionScope(storeScope)
    override val currentUserId: Long? get() = userId

    private var userId: Long? = null
    private var credential: AuthCredential? = null
    private var restored: Boolean = false

    private val cacheWriter = KeyedCacheWriter(pageCache, storeScope) { error ->
        updateState { copy(error = "缓存保存失败：${error.message ?: "unknown"}") }
    }
    private val persistence = MusicLibraryPersistence(pageCache, cacheWriter)
    private val artworkLoader = ScopedArtworkLoader(
        sessionScope, storeScope, artworkCache, { userId?.toString() }, { restored },
        onChange = { sendEffect(MusicEffect.ArtworkChanged(it)) },
    )
    private val favorites: MusicFavoritesController = MusicFavoritesController(
        catalogGateway, playlistWriteGateway, sessionScope, clock, ::runAuthorized,
        { runAuthorizedValue { c -> catalogGateway.likedIds(it, c) } },
        { runAuthorizedValue { c -> catalogGateway.tracks(it, c) } },
        { userId }, { restored }, { currentState.playlists }, ::loaderDetail,
        { currentState.tracks }, ::cacheKnownTrack, ::restorePlaylistById,
        ::applyDetailInternal, ::saveSummary, ::sendEffect, ::applyFavoritesState,
    )
    private val loader: MusicLibraryLoaderController = MusicLibraryLoaderController(
        catalogGateway, persistence, artworkLoader, favorites, sessionScope, clock,
        ::runAuthorizedValue, { userId }, { currentState }, ::updateState, ::saveSummary,
    )
    private val writes = MusicPlaylistWritesController(
        catalogGateway, playlistWriteGateway, sessionScope, clock, ::runAuthorized, ::runAuthorizedValue,
        { userId }, { currentState }, ::updateState, loader.details, loader.detailDatesMs, loader.detailTasks,
        loader.writingPlaylistIds, { loader.listWriteRevision }, { loader.listWriteRevision += 1L },
        { loader.restorePlaylist(it) }, { d, p, r -> loader.apply(d, p, r) }, ::saveSummary,
        { o, r -> loader.refreshPlaylists(o, r) },
    )
    private val mediaAndReports = MusicMediaAndReportsController(
        playbackGateway, lyricsGateway, persistence, onlineAudioCacheStore, playbackReportStore,
        sessionScope, clock, uuidGenerator, { userId }, { credential }, { currentState.isOffline },
        { currentState.isCellular }, { currentState.isImmediateCellular }, { currentState.playbackQuality }, ::runAuthorized,
    )
    private val networkPrefs = MusicNetworkPreferencesController(
        preferences, storeScope, networkPathMonitor, networkTypeDebounceMs, { currentState }, ::updateState,
        ::sendEffect, ::flushReportsFromNetwork,
    )

    override fun close() {
        networkPrefs.close()
        artworkLoader.close()
        supervisorJob.cancel()
        super.close()
    }

    override fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) {
        sessionScope.onAuthenticationRequired = handler
    }

    override suspend fun handleIntent(intent: MusicIntent) = routeMusicIntent(intent, ::launchIntent)

    override suspend fun activate(session: SavedSession?, refresh: Boolean) =
        activateMusic(session, refresh, preservePriorOwnerDiskState = false)

    override suspend fun activateMusic(
        session: SavedSession?,
        refresh: Boolean,
        preservePriorOwnerDiskState: Boolean,
    ) {
        currentCoroutineContext().ensureActive()
        if (session == null) {
            invalidate(preserveDiskState = preservePriorOwnerDiskState)
            return
        }
        val nextUserId = session.profile.userId
        val nextCredential = session.credential
        if (!restored || userId != nextUserId || credential != nextCredential) {
            val preserveOwner = if (preservePriorOwnerDiskState || userId == nextUserId) userId else null
            val revision = resetSession(preserveDiskOwner = preserveOwner)
            if (!sessionScope.isCurrent(revision)) return
            userId = nextUserId
            credential = nextCredential
            updateState { copy(userId = nextUserId, sessionRevision = revision) }
            onlineAudioCacheStore?.open(nextUserId)
            val cacheScope = nextUserId.toString()
            val summary = persistence.loadSummary(cacheScope)
            if (!sessionScope.isCurrentActive(revision)) return
            var backfillFavoritesPreview = false
            if (summary != null) {
                updateState { copy(playlists = summary.playlists) }
                favorites.restoreSummary(summary)
                val fav = summary.playlists.firstOrNull { it.isFavorites }
                if (fav != null) {
                    val read = favorites.favoriteWriteRevision
                    val preview = summary.favoritesPreview ?: persistence.loadPlaylist(cacheScope, fav.id)
                    if (!sessionScope.isCurrentActive(revision)) return
                    if (preview != null && preview.playlist.id == fav.id && fav.id !in loader.restoredPlaylists) {
                        loader.apply(MusicLibraryPersistence.firstPage(preview), persist = false, favoriteRead = read)
                    }
                    backfillFavoritesPreview = summary.favoritesPreview == null
                }
            }
            if (!sessionScope.isCurrentActive(revision)) return
            restored = true
            updateState { copy(restored = true) }
            if (backfillFavoritesPreview) saveSummary()
            artworkLoader.flushPending()
            mediaAndReports.promoteDraftOnActivate(nextUserId)
            mediaAndReports.flushPendingPlaybackReports(promoteDraft = false)
        }
        if (refresh) refresh(force = false)
    }

    override suspend fun purgeDiskState(ownerId: Long) {
        if (userId == ownerId) return
        onlineAudioCacheStore?.remove(ownerId)
        playbackReportStore?.removeAll(ownerId)
    }

    override suspend fun flushPendingPlaybackReportsBeforeLogout(whileCurrent: () -> Boolean) =
        mediaAndReports.flushPendingPlaybackReportsBeforeLogout(whileCurrent)

    override suspend fun refreshAfterLogin() = refresh(force = false)

    @Throws(Exception::class) suspend fun invalidate(preserveDiskState: Boolean = false) {
        resetSession(preserveDiskOwner = if (preserveDiskState) userId else null)
    }
    @Throws(Exception::class) suspend fun loadPreferences() = networkPrefs.loadPreferences()
    @Throws(Exception::class) suspend fun setWifiQuality(quality: AudioQuality) = networkPrefs.setWifiQuality(quality)
    @Throws(Exception::class) suspend fun setCellularQuality(quality: AudioQuality) = networkPrefs.setCellularQuality(quality)
    fun applyMonitoredNetworkPath(isOffline: Boolean, isCellular: Boolean?) = networkPrefs.applyMonitoredNetworkPath(isOffline, isCellular)
    fun knownFavorite(trackId: Long): Boolean? = favorites.knownFavorite(userId, trackId, currentState.likedIds)
    fun hasReceivedPlaylistPage(id: Long): Boolean = loader.hasReceivedPlaylistPage(id)
    fun hasMorePlaylist(id: Long): Boolean = loader.hasMorePlaylist(id)
    fun playlistTotalCount(id: Long): Int = loader.playlistTotalCount(id)
    fun fullTrackIds(id: Long): List<Long>? = loader.details[id]?.trackIds
    fun loadedPlaylistCover(id: Long): String? = loader.details[id]?.displayArtworkUrl(isChart = false)
    fun requestArtwork(urls: List<String>, notifyCached: Boolean = true, demand: ArtworkDemand = ArtworkDemand.STANDARD) = artworkLoader.request(urls, notifyCached, demand)

    @Throws(Exception::class) suspend fun refresh(force: Boolean = false) = loader.refresh(force)
    @Throws(Exception::class) suspend fun loadFavorites(force: Boolean = false) = loader.loadFavorites(force)
    @Throws(Exception::class) suspend fun loadFavoritesPreview(force: Boolean = false): Long? = loader.loadFavoritesPreview(force)
    @Throws(Exception::class) suspend fun loadPlaylist(id: Long, force: Boolean = false) = loader.loadPlaylist(id, force)
    @Throws(Exception::class) suspend fun loadMorePlaylist(id: Long) = loader.loadMorePlaylist(id)
    @Throws(Exception::class) suspend fun completePlaylist(id: Long): Boolean = loader.completePlaylist(id)
    @Throws(Exception::class) suspend fun resolveReferencedTracks(ids: Set<Long>): List<Track> = loader.resolveReferencedTracks(ids)
    @Throws(Exception::class) suspend fun restoreCachedTracks(ids: Set<Long>): List<Track> = loader.restoreCachedTracks(ids)
    @Throws(Exception::class) suspend fun setLiked(trackId: Long, liked: Boolean, track: Track? = null) = favorites.setLiked(trackId, liked, track)
    @Throws(Exception::class) suspend fun setPlaylistSubscribed(id: Long, subscribed: Boolean) = writes.setPlaylistSubscribed(id, subscribed)
    @Throws(Exception::class) suspend fun prepareEditingTracks(playlistId: Long): List<Long> = loader.prepareEditingTracks(playlistId)
    @Throws(Exception::class) suspend fun confirmedEditingOrder(playlistId: Long): List<Long> = writes.confirmedEditingOrder(playlistId)
    @Throws(Exception::class) suspend fun createAccountPlaylist(name: String, isPublic: Boolean, creatorName: String): Long = writes.createAccountPlaylist(name, isPublic, creatorName)
    @Throws(Exception::class) suspend fun changeAccountPlaylist(playlistId: Long, change: PlaylistChange) = writes.changeAccountPlaylist(playlistId, change)
    @Throws(Exception::class) suspend fun stream(trackId: Long): PlaybackStream = mediaAndReports.stream(trackId)
    @Throws(Exception::class) suspend fun accompanimentStream(trackId: Long): PlaybackStream? = mediaAndReports.accompanimentStream(trackId)
    @Throws(Exception::class) suspend fun cachedStreamFilePath(ownerId: Long, trackId: Long, stream: PlaybackStream): String? = mediaAndReports.cachedStreamFilePath(ownerId, trackId, stream)
    @Throws(Exception::class) suspend fun cachedAccompanimentFilePath(ownerId: Long, trackId: Long): String? = mediaAndReports.cachedAccompanimentFilePath(ownerId, trackId)
    fun streamCacheConfiguration(ownerId: Long, trackId: Long, stream: PlaybackStream): OnlineStreamCachePlan? = mediaAndReports.streamCacheConfiguration(ownerId, trackId, stream)
    @Throws(Exception::class) suspend fun lyrics(trackId: Long): RawLyrics = mediaAndReports.lyrics(trackId)
    fun recordPlaybackStart(ownerId: String, trackId: Long, sourceId: Long?) = mediaAndReports.recordPlaybackStart(ownerId, trackId, sourceId)
    @Throws(Exception::class) suspend fun recordPlaybackDuration(
        ownerId: String, trackId: Long, sourceId: Long?, sourceType: PlaybackReportSource = PlaybackReportSource.LIST,
        seconds: Int, endReason: PlaybackReportEndReason = PlaybackReportEndReason.PLAY_END,
        downloaded: Boolean = false, recordedAtMs: Long = clock.nowEpochMillis(),
    ) = mediaAndReports.recordPlaybackDuration(ownerId, trackId, sourceId, sourceType, seconds, endReason, downloaded, recordedAtMs)
    @Throws(Exception::class) suspend fun savePlaybackReportDraft(
        ownerId: String, trackId: Long, sourceId: Long?, sourceType: PlaybackReportSource = PlaybackReportSource.LIST,
        seconds: Int, downloaded: Boolean = false, recordedAtMs: Long = clock.nowEpochMillis(),
    ) = mediaAndReports.savePlaybackReportDraft(ownerId, trackId, sourceId, sourceType, seconds, downloaded, recordedAtMs)
    @Throws(Exception::class) suspend fun clearPlaybackReportDraft() = mediaAndReports.clearPlaybackReportDraft()
    @Throws(Exception::class) suspend fun waitForPlaybackReports() { mediaAndReports.playbackReportChain?.join() }
    fun flushPendingPlaybackReports(promoteDraft: Boolean = false, nowMs: Long = clock.nowEpochMillis()) = mediaAndReports.flushPendingPlaybackReports(promoteDraft, nowMs)
    @Throws(Exception::class) suspend fun awaitPlaybackReports() = mediaAndReports.awaitPlaybackReports()
    @Throws(Exception::class) suspend fun waitForCacheWrites() = persistence.flush()

    private fun applyFavoritesState(
        likedIds: Set<Long>,
        likedAtMs: Map<Long, Long>,
        favoritesTrackIds: List<Long>?,
        forceBumpRevision: Boolean,
    ) {
        updateState {
            val nextFavIds = favoritesTrackIds ?: this.favoritesTrackIds
            val changed = nextFavIds != this.favoritesTrackIds || forceBumpRevision
            copy(
                likedIds = likedIds,
                likedAtMs = likedAtMs,
                hasCompleteLikes = favorites.hasCompleteLikes,
                favoritesTrackIds = nextFavIds,
                likedTrackRevision = if (changed) likedTrackRevision + 1 else likedTrackRevision,
            )
        }
    }

    fun cacheKnownTrack(track: Track) {
        if (track.id <= 0L) return
        val existing = currentState.tracks[track.id]
        if (existing != null && !existing.unavailable && track.unavailable) return
        if (existing == null || (existing.artworkUrl == null && track.artworkUrl != null) || (existing.unavailable && !track.unavailable)) {
            updateState { copy(tracks = tracks + (track.id to track)) }
        }
    }

    fun adoptCachedPlaylist(detail: PlaylistDetail, ownerId: Long) {
        loader.adoptCachedPlaylist(detail, ownerId)
    }

    private fun loaderDetail(id: Long): PlaylistDetail? = loader.details[id]
    private suspend fun restorePlaylistById(id: Long): Unit = loader.restorePlaylist(id)
    private fun applyDetailInternal(d: PlaylistDetail, p: Boolean, r: Int?): Unit = loader.apply(d, p, r)
    private fun flushReportsFromNetwork(): Unit = mediaAndReports.flushPendingPlaybackReports()
    private fun saveSummary() {
        val ownerId = userId ?: return
        val revision = sessionScope.revision
        val favPreview = currentState.playlists.firstOrNull { it.isFavorites }
            ?.let { loader.details[it.id] }?.let(MusicLibraryPersistence::firstPage)
        val summary = MusicLibrarySummary(currentState.playlists, favorites.confirmedLikes, favorites.confirmedLikeDatesMs, favPreview, favorites.hasCompleteLikes, favorites.individuallyKnownLikes)
        persistence.saveSummary(ownerId.toString(), summary) { sessionScope.isCurrent(revision) && userId == ownerId }
    }

    private suspend fun resetSession(preserveDiskOwner: Long?): Long {
        val hadSession = restored || userId != null
        val priorOwner = userId
        onlineAudioCacheStore?.revoke()
        val revision = sessionScope.advance()
        credential = null
        userId = null
        restored = false
        val pending = SessionTaskBag()
        loader.resetBeforeDrain()
        favorites.reset()
        mediaAndReports.reset(pending)
        artworkLoader.takePending(pending)
        persistence.takePending(pending)
        if (hadSession) sendEffect(MusicEffect.SessionInvalidated)
        sessionScope.cancelAndDrain(pending)
        if (priorOwner != null && priorOwner != preserveDiskOwner && userId != priorOwner) {
            onlineAudioCacheStore?.remove(priorOwner)
            playbackReportStore?.removeAll(priorOwner)
        }
        if (!sessionScope.isCurrent(revision)) return revision
        loader.resetAfterDrain()
        updateState {
            MusicState(sessionRevision = revision, wifiQuality = wifiQuality, cellularQuality = cellularQuality,
                isOffline = isOffline, isCellular = isCellular, isImmediateCellular = isImmediateCellular)
        }
        return revision
    }

    private suspend fun runAuthorized(operation: suspend (AuthCredential) -> Unit) = runAuthorizedValue(operation)

    private suspend fun <T> runAuthorizedValue(operation: suspend (AuthCredential) -> T): T {
        currentCoroutineContext().ensureActive()
        val activeCredential = credential ?: throw DomainError.AuthenticationRequired
        val revision = sessionScope.revision
        val deferred = sessionScope.asyncTracked { operation(activeCredential) }
        return try {
            val value = deferred.await()
            currentCoroutineContext().ensureActive()
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session invalidated")
            value
        } catch (error: CancellationException) {
            deferred.cancel()
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch reports auth errors and rethrows
            if (!sessionScope.isCurrent(revision)) throw CancellationException("Session invalidated")
            sessionScope.reportAuthError((error as? DomainError.PartialTrackWrite)?.cause ?: error, revision, true)
            throw error
        }
    }

    private fun launchIntent(block: suspend () -> Unit) {
        storeScope.launch {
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
        const val TTL_MS: Long = 300_000L
        const val TRACK_BATCH_SIZE: Int = 100
        const val DEFAULT_NETWORK_TYPE_DEBOUNCE_MS: Long = 3_000L
    }
}
