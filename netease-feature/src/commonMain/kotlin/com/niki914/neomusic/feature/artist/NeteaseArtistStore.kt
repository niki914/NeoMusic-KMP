package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DomainErrorPolicy
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.SessionTaskBag
import com.niki914.neomusic.feature.infra.SystemFeatureClock
import com.niki914.neomusic.feature.mvi.MviStore
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class NeteaseArtistStore(
    catalogGateway: CatalogGateway,
    private val playlistWriteGateway: PlaylistWriteGateway,
    private val pageCache: PageCacheStore,
    portraitCache: PageCacheStore,
    scope: CoroutineScope,
    artworkCache: ArtworkCachePort? = null,
    private val clock: FeatureClock = SystemFeatureClock,
) : MviStore<ArtistIntent, ArtistState, ArtistEffect>(ArtistState(), scope) {

    private val supervisorJob = SupervisorJob(scope.coroutineContext[Job])
    private val storeScope = CoroutineScope(scope.coroutineContext + supervisorJob)

    val sessionScope = SessionScope(storeScope)

    private var userId: Long? = null
    private var credential: AuthCredential? = null
    private var isReady = false

    private val refreshedAtMs = mutableMapOf<String, Long>()
    private val errors = mutableMapOf<String, String>()
    private val tasks = mutableMapOf<String, Job>()
    private val trackIndex = ArtistTrackIndex()

    private val cacheWriter = KeyedCacheWriter(pageCache, storeScope) { error ->
        errors["cache"] = error.message ?: "Cache write failed"
        publishState()
    }

    private val persistence = ArtistPagePersistence(
        pageCache = pageCache,
        cacheWriter = cacheWriter,
        sessionScope = sessionScope,
        scopeProvider = ::currentCacheScope,
        isReadyProvider = { isReady },
    )

    private val portraitQueue = ArtistPortraitQueue(
        catalogGateway = catalogGateway,
        pageCache = pageCache,
        portraitCache = portraitCache,
        artworkCache = artworkCache,
        sessionScope = sessionScope,
        clock = clock,
        scopeProvider = ::currentCacheScope,
        isReadyProvider = { isReady },
        credentialProvider = { credential },
        knownPortraitUrlProvider = ::knownPortraitUrl,
        onStateChanged = { metadata, files ->
            updateState { copy(portraitMetadata = metadata, portraitFiles = files) }
        },
        onArtworkChanged = ::notifyArtworkChange,
    )

    private val detailLoader = ArtistDetailLoader(
        catalogGateway = catalogGateway,
        persistence = persistence,
        trackIndex = trackIndex,
        portraitQueue = portraitQueue,
        sessionScope = sessionScope,
        refreshedAtMs = refreshedAtMs,
        isReadyProvider = { isReady },
        credentialProvider = { credential },
        isFresh = ::isFresh,
        runKeyed = { key, token, op -> runKeyed(key, token, operation = op) },
        cacheArtwork = { urls, token -> cacheArtwork(urls, token) },
        requestArtwork = ::requestArtwork,
        sendEffect = ::sendEffect,
        publishState = ::publishState,
        checkCurrent = ::checkCurrent,
    )

    private val subscriptions = ArtistSubscriptionState(
        catalogGateway = catalogGateway,
        persistence = persistence,
        clock = clock,
        portraitQueue = portraitQueue,
        refreshedAtMs = refreshedAtMs,
        cacheArtwork = { urls, token -> cacheArtwork(urls, token) },
        publishState = ::publishState,
        checkCurrent = ::checkCurrent,
    )

    private val artworkLoader = ScopedArtworkLoader(
        sessionScope = sessionScope,
        scope = storeScope,
        cache = artworkCache,
        scopeProvider = ::currentCacheScope,
        isReady = { isReady },
        onChange = ::notifyArtworkChange,
        onFailure = { url -> sendEffect(ArtistEffect.ArtworkFailed(url)) },
    )

    fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) {
        sessionScope.onAuthenticationRequired = handler
    }

    override fun close() {
        artworkLoader.close()
        portraitQueue.reset()
        supervisorJob.cancel()
        super.close()
    }

    override suspend fun handleIntent(intent: ArtistIntent) {
        when (intent) {
            is ArtistIntent.Activate -> activate(intent.session, intent.refresh)
            ArtistIntent.Invalidate -> invalidate()
            is ArtistIntent.Refresh -> launchIntent { refresh(intent.force) }
            is ArtistIntent.LoadArtist -> launchIntent { loadArtist(intent.id, intent.force) }
            is ArtistIntent.LoadArtistSongs -> launchIntent { loadArtistSongs(intent.id, intent.force) }
            is ArtistIntent.RetryArtistDetail -> launchIntent { retryArtistDetail(intent.part, intent.id) }
            is ArtistIntent.LoadAlbum -> launchIntent { loadAlbum(intent.id, intent.force) }
            is ArtistIntent.LoadTrack -> launchIntent { track(intent.id) }
            is ArtistIntent.SetArtistSubscribed -> launchIntent { setArtistSubscribed(intent.id, intent.subscribed) }
            is ArtistIntent.SetAlbumSubscribed -> launchIntent { setAlbumSubscribed(intent.id, intent.subscribed) }
            is ArtistIntent.PrepareLibraryPortrait -> launchIntent { prepareLibraryPortrait(intent.artistId) }
        }
    }

    @Throws(Exception::class)
    suspend fun activate(session: SavedSession?, refresh: Boolean = true) {
        if (!currentCoroutineContext().isActive) return
        val targetUserId = session?.profile?.userId
        val targetCredential = session?.credential
        if (!isReady || userId != targetUserId || credential != targetCredential) {
            val token = resetSession()
            if (!sessionScope.isCurrent(token)) return
            userId = targetUserId
            credential = targetCredential
            val cached = persistence.loadSubscriptions(currentCacheScope())
            if (!sessionScope.isCurrentActive(token)) return
            if (cached != null) subscriptions.restore(cached)
            isReady = true
            publishState()
            artworkLoader.flushPending()
            portraitQueue.recordKnownPortraits(subscriptions.subscribedArtists.toList(), token)
            sendEffect(ArtistEffect.Reset)
        }
        if (refresh) {
            val count = ArtistSubscriptionState.SUBSCRIPTION_PREFETCH_COUNT
            val urls = subscriptions.subscribedArtists.take(count).mapNotNull { it.artworkUrl } +
                subscriptions.subscribedAlbums.take(count).mapNotNull { it.artworkUrl }
            requestArtwork(urls, ArtworkDemand.PREFETCH)
            refresh(force = false)
        }
    }

    @Throws(Exception::class)
    suspend fun refreshAfterLogin() {
        if (!isReady || credential == null) return
        refresh(force = true)
    }

    @Throws(Exception::class)
    suspend fun invalidate() {
        resetSession()
    }

    @Throws(Exception::class)
    suspend fun refresh(force: Boolean = false) {
        val activeCredential = credential ?: return
        val token = sessionScope.revision
        coroutineScope {
            val artistsJob = async {
                if (force || !isFresh(SUBSCRIPTIONS_ARTISTS_KEY)) {
                    runKeyed(SUBSCRIPTIONS_ARTISTS_KEY, token) {
                        subscriptions.applyArtistRefresh(activeCredential, token)
                    }
                }
            }
            val albumsJob = async {
                if (force || !isFresh(SUBSCRIPTIONS_ALBUMS_KEY)) {
                    runKeyed(SUBSCRIPTIONS_ALBUMS_KEY, token) {
                        subscriptions.applyAlbumRefresh(activeCredential, token)
                    }
                }
            }
            artistsJob.await()
            albumsJob.await()
        }
    }

    @Throws(Exception::class) suspend fun loadArtist(id: Long, force: Boolean = false) = detailLoader.loadArtist(id, force)
    @Throws(Exception::class) suspend fun loadArtistSongs(id: Long, force: Boolean = false) = detailLoader.loadArtistSongs(id, force)
    @Throws(Exception::class) suspend fun retryArtistDetail(part: ArtistDetailPart, id: Long) = detailLoader.retryArtistDetail(part, id)
    @Throws(Exception::class) suspend fun loadAlbum(id: Long, force: Boolean = false) = detailLoader.loadAlbum(id, force)
    @Throws(Exception::class) suspend fun track(id: Long): Track = detailLoader.track(id)
    @Throws(Exception::class) suspend fun prepareArtistPlayback(id: Long): Boolean = detailLoader.prepareArtistPlayback(id)
    @Throws(Exception::class) suspend fun prepareAlbumPlayback(id: Long): Boolean = detailLoader.prepareAlbumPlayback(id)
    @Throws(Exception::class) suspend fun setArtistSubscribed(id: Long, subscribed: Boolean) = setSubscription(id, subscribed, true)
    @Throws(Exception::class) suspend fun setAlbumSubscribed(id: Long, subscribed: Boolean) = setSubscription(id, subscribed, false)
    fun cachedTrack(id: Long): Track? = trackIndex.get(id)
    fun cachedTracks(): List<Track> = trackIndex.allSorted()
    @Throws(Exception::class) suspend fun restoreCachedTracks(ids: Set<Long>): List<Track> =
        trackIndex.restoreFromCache(ids, pageCache, currentCacheScope(), sessionScope, sessionScope.revision) { isReady }
    fun albumAddedAtMs(albumId: Long): Long? = subscriptions.albumAdditions.dateMs(albumId)
    fun knownPortraitUrl(artistId: Long): String? =
        subscriptions.knownSubscribedArtistPortrait(artistId)
            ?: detailLoader.details[artistId]?.artist?.artworkUrl?.takeIf(ArtistPortraitDownloader::isArtistPortrait)
            ?: subscriptions.knownAlbumCreditPortrait(artistId)
    fun libraryPortraitFile(artistId: Long): String? = portraitQueue.libraryPortraitFile(artistId)
    @Throws(Exception::class) suspend fun prepareLibraryPortrait(artistId: Long) = portraitQueue.prepare(artistId)
    @Throws(Exception::class) suspend fun restoreCachedLibraryPortrait(artistId: Long, expectedRevision: Long = sessionScope.revision): String? =
        portraitQueue.restoreCachedPortrait(artistId, expectedRevision)
    fun cachedArtworkUrl(remote: String): String? = artworkLoader.cachedUrl(remote)
    @Throws(Exception::class) suspend fun cachedArtworkFilePath(remote: String): String? = artworkLoader.cachedFilePath(remote)
    @Throws(Exception::class) suspend fun resolveArtworkFile(remote: String, cachedOnly: Boolean = false): String? = artworkLoader.resolveFile(remote, cachedOnly)
    fun requestArtwork(urls: List<String>, demand: ArtworkDemand = ArtworkDemand.STANDARD) = artworkLoader.request(urls, demand = demand)
    @Throws(Exception::class) suspend fun waitForCacheWrites() {
        cacheWriter.flush()
        portraitQueue.flushPendingSaves()
    }

    private suspend fun resetSession(): Long {
        val token = sessionScope.advance()
        credential = null
        userId = null
        isReady = false
        val pending = SessionTaskBag()
        artworkLoader.takePending(pending)
        cacheWriter.takePending().forEachIndexed { index, job -> pending.insert("cache-$index", job) }
        portraitQueue.reset()
        persistence.clear()
        trackIndex.clear()
        detailLoader.clear()
        tasks.clear()
        refreshedAtMs.clear()
        subscriptions.clear()
        errors.clear()
        publishState()
        sendEffect(ArtistEffect.Reset)
        sessionScope.cancelAndDrain(pending)
        return token
    }

    private suspend fun setSubscription(id: Long, subscribed: Boolean, isArtist: Boolean) {
        val activeCredential = credential ?: throw DomainError.AuthenticationRequired
        val token = sessionScope.revision
        val key = "write:$isArtist:$id"
        while (true) {
            val pending = tasks[key] ?: break
            pending.join()
            checkCurrent(token)
        }
        if (credential != activeCredential) throw CancellationException("Credential changed")
        val failureRef = arrayOfNulls<Throwable>(1)
        runKeyed(key = key, token = token, onFailure = { failureRef[0] = it }) {
            var writeFailure: Throwable? = null
            try {
                if (isArtist) {
                    playlistWriteGateway.setArtistSubscribed(id, subscribed, activeCredential)
                } else {
                    playlistWriteGateway.setAlbumSubscribed(id, subscribed, activeCredential)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch reconciliation policy inspects all write errors
                if (!DomainErrorPolicy.shouldReconcileWrite(error)) throw error
                sessionScope.reportAuthError(error, token, signedIn = true)
                writeFailure = error
            }
            checkCurrent(token)
            val readVersion = subscriptions.writeVersion
            if (isArtist) {
                subscriptions.handleArtistOutcome(
                    id, subscribed, activeCredential, token, readVersion, writeFailure, detailLoader::cachedArtistMetadata,
                )
            } else {
                subscriptions.handleAlbumOutcome(
                    id, subscribed, activeCredential, token, readVersion, writeFailure, detailLoader::cachedAlbumMetadata,
                )
            }
        }
        checkCurrent(token)
        failureRef[0]?.let { throw it }
    }

    private suspend fun runKeyed(
        key: String,
        token: Long,
        onFailure: ((Throwable) -> Unit)? = null,
        operation: suspend () -> ArtistEffect?,
    ) {
        if (!sessionScope.isCurrentActive(token) || !isReady) return
        tasks[key]?.let {
            it.join()
            return
        }
        val job = sessionScope.launchTracked {
            try {
                val effect = operation()
                checkCurrent(token)
                val hadError = errors.remove(key) != null
                refreshedAtMs[key] = clock.nowEpochMillis()
                saveResource(key, token)
                if (hadError) publishState()
                if (effect != null) sendEffect(effect) else if (hadError) sendEffect(ArtistEffect.ErrorChanged(key))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors are mapped to state and optional rethrow
                if (!sessionScope.isCurrent(token)) return@launchTracked
                sessionScope.reportAuthError(error, token, signedIn = credential != null)
                val message = error.message ?: error::class.simpleName.orEmpty()
                if (errors[key] != message) {
                    errors[key] = message
                    publishState()
                    sendEffect(ArtistEffect.ErrorChanged(key))
                }
                onFailure?.invoke(error)
            } finally {
                if (sessionScope.isCurrent(token)) tasks.remove(key)
            }
        }
        tasks[key] = job
        job.join()
    }

    private fun saveResource(resource: String, token: Long) {
        val parts = resource.split(':')
        val prefix = parts.firstOrNull().orEmpty()
        val id = parts.lastOrNull()?.toLongOrNull()
        if (prefix in ArtistPagePersistence.ARTIST_PAGE_PREFIXES && id != null) {
            persistence.saveArtistPage(
                id,
                detailLoader.details[id],
                detailLoader.biographies[id],
                detailLoader.releases[id],
                detailLoader.similar[id],
                refreshedAtMs,
                token,
            )
        } else if (resource.startsWith("album:") && id != null) {
            detailLoader.albums[id]?.let { persistence.saveAlbumPage(resource, it, refreshedAtMs[resource], token) }
        } else if (resource.startsWith("subscriptions") || resource.startsWith("write:")) {
            persistence.saveSubscriptions(
                subscriptions.subscribedArtists,
                subscriptions.subscribedAlbums,
                refreshedAtMs,
                subscriptions.albumAdditions,
                token,
            )
        }
    }

    private fun isFresh(key: String): Boolean {
        if (key == SUBSCRIPTIONS_ARTISTS_KEY && subscriptions.unhydratedSubscribedArtistIds.isNotEmpty()) return false
        if (key == SUBSCRIPTIONS_ALBUMS_KEY && subscriptions.unhydratedSubscribedAlbumIds.isNotEmpty()) return false
        if (key in errors) return false
        val refreshed = refreshedAtMs[key] ?: return false
        return clock.nowEpochMillis() - refreshed < FRESHNESS_TTL_MS
    }

    private fun cacheArtwork(urls: List<String>, token: Long, demand: ArtworkDemand = ArtworkDemand.PREFETCH) {
        if (sessionScope.isCurrent(token)) artworkLoader.request(urls, notifyCached = false, demand = demand)
    }

    private fun notifyArtworkChange(urls: Set<String>) {
        portraitQueue.onArtworkChanged(urls)
        sendEffect(ArtistEffect.ArtworkChanged(urls))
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

    private fun currentCacheScope(): String = userId?.toString() ?: PUBLIC_SCOPE

    private suspend fun checkCurrent(token: Long) {
        if (!sessionScope.isCurrentActive(token)) throw CancellationException("Artist session changed")
    }

    private fun publishState() {
        val snapshot = ArtistState(
            userId = userId,
            isReady = isReady,
            sessionRevision = sessionScope.revision,
            details = detailLoader.details.toMap(),
            releases = detailLoader.releases.toMap(),
            similar = detailLoader.similar.toMap(),
            albums = detailLoader.albums.toMap(),
            subscribedArtists = subscriptions.subscribedArtists.toList(),
            subscribedAlbums = subscriptions.subscribedAlbums.toList(),
            unhydratedSubscribedArtistIds = subscriptions.unhydratedSubscribedArtistIds.toSet(),
            unhydratedSubscribedAlbumIds = subscriptions.unhydratedSubscribedAlbumIds.toSet(),
            errors = errors.toMap(),
            portraitMetadata = portraitQueue.snapshotMetadata(),
            portraitFiles = portraitQueue.snapshotFiles(),
        )
        updateState { snapshot }
    }

    companion object {
        const val FRESHNESS_TTL_MS = 300_000L
        const val SUBSCRIPTIONS_KEY = "subscriptions"
        internal const val SUBSCRIPTIONS_ARTISTS_KEY = "subscriptions:artists"
        internal const val SUBSCRIPTIONS_ALBUMS_KEY = "subscriptions:albums"
        private const val PUBLIC_SCOPE = "public"
    }
}
