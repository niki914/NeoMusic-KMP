package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.persistence.PageCacheStore
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.forEachPrefixJson
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal class ArtistTrackIndex {
    private val resolvedTracks = mutableMapOf<Long, Track>()
    private val trackSources = mutableMapOf<String, Map<Long, Track>>()
    private val trackOwners = mutableMapOf<Long, MutableSet<String>>()

    fun clear() {
        resolvedTracks.clear()
        trackSources.clear()
        trackOwners.clear()
    }

    fun get(id: Long): Track? = resolvedTracks[id]

    fun allSorted(): List<Track> = resolvedTracks.values.sortedBy { it.id }

    fun allValues(): Collection<Track> = resolvedTracks.values

    fun merge(tracks: List<Track>, source: String) {
        val previousIds = trackSources[source]?.keys?.toSet().orEmpty()
        val nextMap = buildMap {
            for (track in tracks) {
                if (track.id !in this) put(track.id, track)
            }
        }
        trackSources[source] = nextMap
        for (removedId in previousIds - nextMap.keys) {
            val owners = trackOwners[removedId] ?: continue
            owners.remove(source)
            val fallbackOwner = owners.minOrNull()
            if (fallbackOwner != null) {
                val fallbackTrack = trackSources[fallbackOwner]?.get(removedId)
                if (fallbackTrack != null) resolvedTracks[removedId] = fallbackTrack
            } else {
                trackOwners.remove(removedId)
                resolvedTracks.remove(removedId)
            }
        }
        for (track in tracks) {
            trackOwners.getOrPut(track.id) { mutableSetOf() }.add(source)
            resolvedTracks[track.id] = track
        }
    }

    suspend fun restoreFromCache(
        ids: Set<Long>,
        pageCache: PageCacheStore,
        owner: String,
        sessionScope: SessionScope,
        token: Long,
        isReady: () -> Boolean,
    ): List<Track> {
        if (!isReady() || ids.isEmpty() || !currentCoroutineContext().isActive) return emptyList()
        val found = mutableMapOf<Long, Track>()
        for (id in ids) {
            resolvedTracks[id]?.let { found[id] = it }
        }
        val missingAfterMemory = ids - found.keys
        if (missingAfterMemory.isNotEmpty()) {
            val matches = pageCache.forEachPrefixJson<ArtistPageDto, MutableMap<Long, Track>>(
                scope = owner,
                prefix = "artist:",
                initial = mutableMapOf(),
                json = FeatureJson,
            ) { acc, _, page ->
                for (trackDto in page.detail?.tracks.orEmpty()) {
                    if (trackDto.id in missingAfterMemory && trackDto.id !in acc) {
                        acc[trackDto.id] = trackDto.toDomain()
                    }
                }
                acc.size < missingAfterMemory.size
            }
            if (!sessionScope.isCurrentActive(token) || !isReady()) return emptyList()
            for ((id, track) in matches) {
                found[id] = resolvedTracks[id] ?: track
            }
        }
        val missingAfterArtists = ids - found.keys
        if (missingAfterArtists.isNotEmpty()) {
            val matches = pageCache.forEachPrefixJson<AlbumPageDto, MutableMap<Long, Track>>(
                scope = owner,
                prefix = "album:",
                initial = mutableMapOf(),
                json = FeatureJson,
            ) { acc, _, page ->
                for (trackDto in page.detail.tracks) {
                    if (trackDto.id in missingAfterArtists && trackDto.id !in acc) {
                        acc[trackDto.id] = trackDto.toDomain()
                    }
                }
                acc.size < missingAfterArtists.size
            }
            if (!sessionScope.isCurrentActive(token) || !isReady()) return emptyList()
            for ((id, track) in matches) {
                found[id] = resolvedTracks[id] ?: track
            }
        }
        return ids.sorted().mapNotNull { resolvedTracks[it] ?: found[it] }
    }
}
