package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheStore
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.loadJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.encodeToString

internal class ArtistPagePersistence(
    private val pageCache: PageCacheStore,
    private val cacheWriter: KeyedCacheWriter,
    private val sessionScope: SessionScope,
    private val scopeProvider: () -> String,
    private val isReadyProvider: () -> Boolean,
) {
    private val restoringPages = mutableMapOf<String, Job>()
    private val restoredPages = mutableSetOf<String>()

    fun clear() {
        restoringPages.clear()
        restoredPages.clear()
    }

    suspend fun loadSubscriptions(owner: String): ArtistSubscriptionsDto? = try {
        pageCache.loadJson<ArtistSubscriptionsDto>(owner, NeteaseArtistStore.SUBSCRIPTIONS_KEY, FeatureJson)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) { // githooks:ignore bare-catch corrupt cache should not block session activation
        null
    }

    suspend fun loadArtistPage(owner: String, id: Long): ArtistPageDto? = try {
        pageCache.loadJson<ArtistPageDto>(owner, "artist:$id", FeatureJson)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) { // githooks:ignore bare-catch corrupt page cache degrades to miss
        null
    }

    suspend fun loadAlbumPage(owner: String, id: Long): AlbumPageDto? = try {
        pageCache.loadJson<AlbumPageDto>(owner, "album:$id", FeatureJson)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) { // githooks:ignore bare-catch corrupt page cache degrades to miss
        null
    }

    suspend fun restoreArtistPage(
        id: Long,
        onRestored: (ArtistPageDto, Long) -> Unit,
    ) {
        val key = "artist:$id"
        val token = sessionScope.revision
        val owner = scopeProvider()
        if (!isReadyProvider() || !currentCoroutineContext().isActive || key in restoredPages) return
        val existing = restoringPages[key]
        if (existing != null) {
            existing.join()
            if (sessionScope.isCurrentActive(token) && key !in restoredPages) {
                restoreArtistPage(id, onRestored)
            }
            return
        }
        val job = sessionScope.launchTracked {
            try {
                val cached = loadArtistPage(owner, id)
                if (!sessionScope.isCurrentActive(token)) return@launchTracked
                restoredPages.add(key)
                if (cached != null) onRestored(cached, token)
            } finally {
                if (sessionScope.isCurrent(token)) {
                    restoringPages.remove(key)
                }
            }
        }
        restoringPages[key] = job
        job.join()
    }

    suspend fun restoreAlbumPage(
        id: Long,
        onRestored: (AlbumPageDto, Long) -> Unit,
    ) {
        val key = "album:$id"
        val token = sessionScope.revision
        val owner = scopeProvider()
        if (!isReadyProvider() || !currentCoroutineContext().isActive || key in restoredPages) return
        val existing = restoringPages[key]
        if (existing != null) {
            existing.join()
            if (sessionScope.isCurrentActive(token) && key !in restoredPages) {
                restoreAlbumPage(id, onRestored)
            }
            return
        }
        val job = sessionScope.launchTracked {
            try {
                val cached = loadAlbumPage(owner, id)
                if (!sessionScope.isCurrentActive(token)) return@launchTracked
                restoredPages.add(key)
                if (cached != null) onRestored(cached, token)
            } finally {
                if (sessionScope.isCurrent(token)) {
                    restoringPages.remove(key)
                }
            }
        }
        restoringPages[key] = job
        job.join()
    }

    fun saveArtistPage(
        id: Long,
        detail: ArtistDetail?,
        biography: String?,
        releases: List<Album>?,
        similar: List<ArtistRef>?,
        refreshedAtMs: Map<String, Long>,
        token: Long,
    ) {
        val keys = ARTIST_PAGE_PREFIXES.map { "$it:$id" }
        val timestamps = buildMap {
            for (entryKey in keys) {
                refreshedAtMs[entryKey]?.let { put(entryKey, it) }
            }
        }
        val payload = FeatureJson.encodeToString(
            ArtistPageDto(
                detail = detail?.toDto(),
                biography = biography,
                releases = releases?.map { it.toDto() },
                similar = similar?.map { it.toDto() },
                refreshedAtMs = timestamps,
            ),
        ).encodeToByteArray()
        cacheWriter.enqueue(scopeProvider(), "artist:$id", payload) { sessionScope.isCurrent(token) }
    }

    fun saveAlbumPage(
        key: String,
        detail: AlbumDetail,
        refreshedAt: Long?,
        token: Long,
    ) {
        val payload = FeatureJson.encodeToString(
            AlbumPageDto(detail = detail.toDto(), refreshedAtMs = refreshedAt),
        ).encodeToByteArray()
        cacheWriter.enqueue(scopeProvider(), key, payload) { sessionScope.isCurrent(token) }
    }

    fun saveSubscriptions(
        artists: List<ArtistRef>,
        albums: List<Album>,
        refreshedAtMs: Map<String, Long>,
        albumAdditions: AlbumLibraryAdditions,
        token: Long,
    ) {
        val payload = FeatureJson.encodeToString(
            ArtistSubscriptionsDto(
                artists = artists.map { it.toDto() },
                albums = albums.map { it.toDto() },
                refreshedAtMs = refreshedAtMs.filterKeys { it.startsWith("subscriptions:") },
                albumAdditions = albumAdditions.toDto(),
            ),
        ).encodeToByteArray()
        cacheWriter.enqueue(scopeProvider(), NeteaseArtistStore.SUBSCRIPTIONS_KEY, payload) {
            sessionScope.isCurrent(token)
        }
    }

    suspend fun resolveArtistMetadata(
        id: Long,
        activeCredential: AuthCredential,
        catalogGateway: CatalogGateway,
        memoryLookup: (Long) -> ArtistRef?,
        checkCurrent: suspend (Long) -> Unit,
        token: Long,
    ): ArtistRef? {
        memoryLookup(id)?.let { return it }
        val cachedPage = loadArtistPage(scopeProvider(), id)
        checkCurrent(token)
        cachedPage?.detail?.artist?.toDomain()
            ?.takeIf { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.name) }
            ?.let { return it }
        val detail = try {
            catalogGateway.artistDetail(id, activeCredential)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch metadata fallback continues to sublist
            null
        }
        checkCurrent(token)
        detail?.artist?.takeIf { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.name) }?.let { return it }
        val fetched = try {
            catalogGateway.subscribedArtists(activeCredential)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch metadata unavailable triggers unhydrated id
            null
        }
        checkCurrent(token)
        return fetched?.firstOrNull { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.name) }
    }

    suspend fun resolveAlbumMetadata(
        id: Long,
        activeCredential: AuthCredential,
        catalogGateway: CatalogGateway,
        memoryLookup: (Long) -> Album?,
        checkCurrent: suspend (Long) -> Unit,
        token: Long,
    ): Album? {
        memoryLookup(id)?.let { return it }
        val cachedPage = loadAlbumPage(scopeProvider(), id)
        checkCurrent(token)
        cachedPage?.detail?.album?.toDomain()
            ?.takeIf { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.title) }
            ?.let { return it }
        val detail = try {
            catalogGateway.albumDetail(id, activeCredential)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch metadata fallback continues to sublist
            null
        }
        checkCurrent(token)
        detail?.album?.takeIf { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.title) }?.let { return it }
        val fetched = try {
            catalogGateway.subscribedAlbums(activeCredential)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch metadata unavailable triggers unhydrated id
            null
        }
        checkCurrent(token)
        return fetched?.firstOrNull { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.title) }
    }

    companion object {
        val ARTIST_PAGE_PREFIXES = listOf("artist", "biography", "releases", "similar")

        fun artistPrefetchUrls(
            detail: ArtistDetail?,
            releases: List<Album>?,
            similar: List<ArtistRef>?,
        ): List<String> = buildList {
            detail?.artist?.artworkUrl?.let(::add)
            detail?.tracks?.take(ArtworkPrefetchLimits.ARTIST_SONGS)?.mapNotNullTo(this) { it.artworkUrl }
            releases?.take(ArtworkPrefetchLimits.SHELF_CARDS)?.mapNotNullTo(this) { it.artworkUrl }
            similar?.take(ArtworkPrefetchLimits.SIMILAR_ARTISTS)?.mapNotNullTo(this) { it.artworkUrl }
        }

        fun albumPrefetchUrls(detail: AlbumDetail): List<String> = buildList {
            detail.album.artworkUrl?.let(::add)
            detail.tracks.take(ArtworkPrefetchLimits.DETAIL_SONGS).mapNotNullTo(this) { it.artworkUrl }
        }
    }
}
