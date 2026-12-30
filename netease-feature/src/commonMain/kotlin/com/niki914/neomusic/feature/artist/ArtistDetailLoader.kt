package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal class ArtistDetailLoader(
    private val catalogGateway: CatalogGateway,
    private val persistence: ArtistPagePersistence,
    private val trackIndex: ArtistTrackIndex,
    private val portraitQueue: ArtistPortraitQueue,
    private val sessionScope: SessionScope,
    private val refreshedAtMs: MutableMap<String, Long>,
    private val isReadyProvider: () -> Boolean,
    private val credentialProvider: () -> AuthCredential?,
    private val isFresh: (String) -> Boolean,
    private val runKeyed: suspend (String, Long, suspend () -> ArtistEffect?) -> Unit,
    private val cacheArtwork: (List<String>, Long) -> Unit,
    private val requestArtwork: (List<String>, ArtworkDemand) -> Unit,
    private val sendEffect: (ArtistEffect) -> Unit,
    private val publishState: () -> Unit,
    private val checkCurrent: suspend (Long) -> Unit,
) {
    val details = mutableMapOf<Long, ArtistDetail>()
    val releases = mutableMapOf<Long, List<Album>>()
    val similar = mutableMapOf<Long, List<ArtistRef>>()
    val albums = mutableMapOf<Long, AlbumDetail>()
    val biographies = mutableMapOf<Long, String>()

    fun clear() {
        details.clear()
        releases.clear()
        similar.clear()
        albums.clear()
        biographies.clear()
    }

    suspend fun loadArtistSongs(id: Long, force: Boolean = false) {
        if (id <= 0L) return
        val requestedSession = sessionScope.revision
        restoreArtist(id)
        if (!sessionScope.isCurrentActive(requestedSession)) return
        val key = "artist:$id"
        if (!force && isFresh(key)) return
        val token = sessionScope.revision
        val activeCredential = credentialProvider()
        runKeyed(key, token) {
            val fetched = catalogGateway.artistDetail(id, activeCredential)
            checkCurrent(token)
            val detail = ArtistDetail(fetched.artist, biographies[id] ?: fetched.biography, fetched.tracks)
            val previous = details[id]
            val changed = previous == null || previous != detail
            if (changed) {
                details[id] = detail
                trackIndex.merge(detail.tracks, source = key)
                publishState()
            }
            portraitQueue.recordKnownPortraits(listOf(detail.artist), token)
            cacheArtwork(ArtistPagePersistence.artistPrefetchUrls(detail, null, null), token)
            if (changed) ArtistEffect.ArtistUpdated(id) else null
        }
    }

    suspend fun loadArtist(id: Long, force: Boolean = false) {
        if (id <= 0L) return
        val requestedSession = sessionScope.revision
        restoreArtist(id)
        if (!sessionScope.isCurrentActive(requestedSession)) return
        coroutineScope {
            val profile = async { loadArtistSongs(id, force) }
            val bio = async { loadBiography(id, force) }
            val works = async { loadReleases(id, force) }
            val related = async { loadSimilar(id, force) }
            profile.await()
            bio.await()
            works.await()
            related.await()
        }
    }

    suspend fun retryArtistDetail(part: ArtistDetailPart, id: Long) {
        when (part) {
            ArtistDetailPart.PROFILE -> loadArtistSongs(id, force = false)
            ArtistDetailPart.BIOGRAPHY -> loadBiography(id, force = false)
            ArtistDetailPart.RELEASES -> loadReleases(id, force = false)
            ArtistDetailPart.SIMILAR -> loadSimilar(id, force = false)
        }
    }

    suspend fun loadAlbum(id: Long, force: Boolean = false) {
        if (id <= 0L) return
        val requestedSession = sessionScope.revision
        restoreAlbum(id)
        if (!sessionScope.isCurrentActive(requestedSession)) return
        val key = "album:$id"
        if (!force && isFresh(key)) return
        val token = sessionScope.revision
        val activeCredential = credentialProvider()
        runKeyed(key, token) {
            val fetched = catalogGateway.albumDetail(id, activeCredential)
            checkCurrent(token)
            val previous = albums[id]
            val changed = previous == null ||
                !ArtistSubscriptionHelpers.sameAlbum(previous.album, fetched.album) ||
                previous.tracks != fetched.tracks
            if (changed) {
                albums[id] = fetched
                trackIndex.merge(fetched.tracks, source = key)
                publishState()
            }
            cacheArtwork(ArtistPagePersistence.albumPrefetchUrls(fetched), token)
            if (changed) ArtistEffect.AlbumUpdated(id) else null
        }
    }

    suspend fun track(id: Long): Track {
        val existing = trackIndex.get(id)
        if (existing != null && (existing.albumId ?: 0L) > 0L && existing.artists?.any { it.id > 0L } == true) {
            return existing
        }
        val token = sessionScope.revision
        val activeCredential = credentialProvider()
        val key = "song:$id"
        runKeyed(key, token) {
            val fetched = catalogGateway.trackDetail(id, activeCredential)
            checkCurrent(token)
            trackIndex.merge(listOf(fetched), source = key)
            ArtistEffect.TrackUpdated(id)
        }
        checkCurrent(token)
        return trackIndex.get(id) ?: throw DomainError.InvalidResponse("Track $id unavailable")
    }

    suspend fun prepareArtistPlayback(id: Long): Boolean {
        if (id <= 0L) return false
        val token = sessionScope.revision
        restoreArtist(id)
        if (!sessionScope.isCurrentActive(token) || !isReadyProvider()) return false
        if (id !in details) loadArtistSongs(id)
        return sessionScope.isCurrentActive(token) && id in details
    }

    suspend fun prepareAlbumPlayback(id: Long): Boolean {
        if (id <= 0L) return false
        val token = sessionScope.revision
        restoreAlbum(id)
        if (!sessionScope.isCurrentActive(token) || !isReadyProvider()) return false
        if (id !in albums) loadAlbum(id)
        return sessionScope.isCurrentActive(token) && id in albums
    }

    fun cachedArtistMetadata(id: Long): ArtistRef? {
        val ok: (ArtistRef) -> Boolean = { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.name) }
        details[id]?.artist?.takeIf(ok)?.let { return it }
        similar.values.asSequence().flatten().firstOrNull(ok)?.let { return it }
        albums.values.asSequence().flatMap { it.album.artists.orEmpty().asSequence() }.firstOrNull(ok)?.let { return it }
        releases.values.asSequence().flatten().flatMap { it.artists.orEmpty().asSequence() }.firstOrNull(ok)?.let { return it }
        return trackIndex.allValues().asSequence().flatMap { it.artists.orEmpty().asSequence() }.firstOrNull(ok)
    }

    fun cachedAlbumMetadata(id: Long): Album? {
        val ok: (Album) -> Boolean = { it.id == id && ArtistSubscriptionHelpers.hasDisplayName(it.title) }
        albums[id]?.album?.takeIf(ok)?.let { return it }
        return releases.values.asSequence().flatten().firstOrNull(ok)
    }

    private suspend fun restoreArtist(id: Long) {
        persistence.restoreArtistPage(id) { cached, token ->
            val detail = cached.detail?.toDomain()
            val restoredReleases = cached.releases?.map { it.toDomain() }
            val restoredSimilar = cached.similar?.map { it.toDomain() }
            // WHY: unconditional assignment — a cached page missing a section clears the stale in-memory value instead of leaving it behind (mirrors main restore).
            if (detail != null) details[id] = detail else details.remove(id)
            if (restoredReleases != null) releases[id] = restoredReleases else releases.remove(id)
            if (restoredSimilar != null) similar[id] = restoredSimilar else similar.remove(id)
            if (cached.biography != null) biographies[id] = cached.biography else biographies.remove(id)
            refreshedAtMs.putAll(cached.refreshedAtMs)
            if (detail != null) trackIndex.merge(detail.tracks, source = "artist:$id")
            publishState()
            val knownArtists = buildList {
                detail?.artist?.let(::add)
                restoredSimilar?.let(::addAll)
            }
            portraitQueue.recordKnownPortraits(knownArtists, token)
            sendEffect(ArtistEffect.ArtistUpdated(id))
            requestArtwork(
                ArtistPagePersistence.artistPrefetchUrls(detail, restoredReleases, restoredSimilar),
                ArtworkDemand.PREFETCH,
            )
        }
    }

    private suspend fun restoreAlbum(id: Long) {
        persistence.restoreAlbumPage(id) { cached, _ ->
            val key = "album:$id"
            val detail = cached.detail.toDomain()
            albums[id] = detail
            if (detail.tracks.any { it.trackNumber == null || it.discNumber == null }) {
                refreshedAtMs.remove(key)
            } else {
                val ts = cached.refreshedAtMs
                if (ts != null) refreshedAtMs[key] = ts else refreshedAtMs.remove(key)
            }
            trackIndex.merge(detail.tracks, source = key)
            publishState()
            sendEffect(ArtistEffect.AlbumUpdated(id))
            requestArtwork(ArtistPagePersistence.albumPrefetchUrls(detail), ArtworkDemand.PREFETCH)
        }
    }

    private suspend fun loadBiography(id: Long, force: Boolean) {
        val key = "biography:$id"
        if (!force && isFresh(key)) return
        val token = sessionScope.revision
        val activeCredential = credentialProvider()
        runKeyed(key, token) {
            val text = catalogGateway.artistBiography(id, activeCredential)
            checkCurrent(token)
            biographies[id] = text
            val current = details[id] ?: return@runKeyed null
            if (current.biography == text) return@runKeyed null
            details[id] = current.copy(biography = text)
            publishState()
            ArtistEffect.ArtistUpdated(id)
        }
    }

    private suspend fun loadReleases(id: Long, force: Boolean) {
        val key = "releases:$id"
        if (!force && isFresh(key)) return
        val token = sessionScope.revision
        val activeCredential = credentialProvider()
        runKeyed(key, token) {
            val fetched = catalogGateway.artistAlbums(id, activeCredential)
            checkCurrent(token)
            val previous = releases[id]
            val changed = previous == null || !ArtistSubscriptionHelpers.sameAlbums(previous, fetched)
            if (changed) {
                releases[id] = fetched
                publishState()
            }
            cacheArtwork(fetched.take(ArtworkPrefetchLimits.SHELF_CARDS).mapNotNull { it.artworkUrl }, token)
            if (changed) ArtistEffect.ArtistUpdated(id) else null
        }
    }

    private suspend fun loadSimilar(id: Long, force: Boolean) {
        val key = "similar:$id"
        if (!force && isFresh(key)) return
        val token = sessionScope.revision
        val activeCredential = credentialProvider()
        runKeyed(key, token) {
            val fetched = catalogGateway.similarArtists(id, activeCredential)
            checkCurrent(token)
            val changed = similar[id] != fetched
            if (changed) {
                similar[id] = fetched
                publishState()
            }
            portraitQueue.recordKnownPortraits(fetched, token)
            cacheArtwork(fetched.take(ArtworkPrefetchLimits.SIMILAR_ARTISTS).mapNotNull { it.artworkUrl }, token)
            if (changed) ArtistEffect.ArtistUpdated(id) else null
        }
    }
}
