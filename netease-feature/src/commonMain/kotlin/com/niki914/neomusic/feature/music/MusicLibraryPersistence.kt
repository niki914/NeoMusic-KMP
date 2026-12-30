package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.infra.SessionTaskBag
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheStore
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.PlaylistDetailDto
import com.niki914.neomusic.feature.persistence.dto.PlaylistDto
import com.niki914.neomusic.feature.persistence.dto.RawLyricsDto
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.loadJson
import com.niki914.neomusic.feature.persistence.forEachPrefixJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
internal data class MusicLibrarySummaryDto(
    val playlists: List<PlaylistDto>,
    val liked: Set<Long> = emptySet(),
    val times: Map<Long, Long> = emptyMap(),
    val favoritesPreview: PlaylistDetailDto? = null,
    val hasCompleteLikes: Boolean? = null,
    val individuallyKnownLikes: Set<Long>? = null,
)

internal data class MusicLibrarySummary(
    val playlists: List<Playlist>,
    val liked: Set<Long>,
    val times: Map<Long, Long>,
    val favoritesPreview: PlaylistDetail?,
    val hasCompleteLikes: Boolean?,
    val individuallyKnownLikes: Set<Long>?,
) {
    fun toDto(): MusicLibrarySummaryDto = MusicLibrarySummaryDto(
        playlists = playlists.map { it.toDto() },
        liked = liked,
        times = times,
        favoritesPreview = favoritesPreview?.toDto(),
        hasCompleteLikes = hasCompleteLikes,
        individuallyKnownLikes = individuallyKnownLikes,
    )
}

internal fun MusicLibrarySummaryDto.toDomain(): MusicLibrarySummary = MusicLibrarySummary(
    playlists = playlists.map { it.toDomain() },
    liked = liked,
    times = times,
    favoritesPreview = favoritesPreview?.toDomain(),
    hasCompleteLikes = hasCompleteLikes,
    individuallyKnownLikes = individuallyKnownLikes,
)

internal class MusicLibraryPersistence(
    private val pageCache: PageCacheStore,
    private val cacheWriter: KeyedCacheWriter,
) {
    suspend fun loadSummary(scope: String): MusicLibrarySummary? =
        pageCache.loadJson<MusicLibrarySummaryDto>(scope, LIBRARY_KEY, FeatureJson)?.toDomain()

    suspend fun loadPlaylist(scope: String, playlistId: Long): PlaylistDetail? =
        pageCache.loadJson<PlaylistDetailDto>(scope, playlistKey(playlistId), FeatureJson)?.toDomain()

    suspend fun loadLyrics(scope: String, trackId: Long): RawLyrics? =
        pageCache.loadJson<RawLyricsDto>(scope, lyricsKey(trackId), FeatureJson)?.toDomain()

    fun saveSummary(scope: String, summary: MusicLibrarySummary, isCurrent: () -> Boolean) {
        val bytes = FeatureJson.encodeToString(summary.toDto()).encodeToByteArray()
        cacheWriter.enqueue(scope, LIBRARY_KEY, bytes, isCurrent)
    }

    fun savePlaylist(scope: String, detail: PlaylistDetail, isCurrent: () -> Boolean) {
        val bytes = FeatureJson.encodeToString(detail.toDto()).encodeToByteArray()
        cacheWriter.enqueue(scope, playlistKey(detail.playlist.id), bytes, isCurrent)
    }

    fun saveLyrics(scope: String, trackId: Long, lyrics: RawLyrics, isCurrent: () -> Boolean) {
        val bytes = FeatureJson.encodeToString(lyrics.toDto()).encodeToByteArray()
        cacheWriter.enqueue(scope, lyricsKey(trackId), bytes, isCurrent)
    }

    suspend fun findCachedTracks(scope: String, ids: Set<Long>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val found = pageCache.forEachPrefixJson<PlaylistDetailDto, MutableMap<Long, Track>>(
            scope = scope,
            prefix = PLAYLIST_PREFIX,
            initial = mutableMapOf(),
            json = FeatureJson,
        ) { acc, _, detailDto ->
            for (trackDto in detailDto.tracks) {
                if (trackDto.id in ids) {
                    acc[trackDto.id] = trackDto.toDomain()
                    if (acc.size == ids.size) return@forEachPrefixJson false
                }
            }
            acc.size < ids.size
        }
        return ids.sorted().mapNotNull { found[it] }
    }

    fun takePending(into: SessionTaskBag) {
        cacheWriter.takePending().forEachIndexed { index, job ->
            into.insert("music-cache-write-$index", job)
        }
    }

    suspend fun flush() {
        cacheWriter.flush()
    }

    companion object {
        const val LIBRARY_KEY = "library"
        const val PLAYLIST_PREFIX = "playlist:"
        const val LYRICS_PREFIX = "lyrics:"

        fun playlistKey(id: Long): String = "$PLAYLIST_PREFIX$id"
        fun lyricsKey(trackId: Long): String = "$LYRICS_PREFIX$trackId"

        fun firstPage(detail: PlaylistDetail): PlaylistDetail {
            val count = minOf(PlaylistDetail.INITIAL_PAGE_SIZE, detail.nextOffset)
            val ids = detail.orderedTrackIds.take(count).toSet()
            return PlaylistDetail(
                playlist = detail.playlist,
                tracks = detail.tracks.take(count),
                addedTimesMs = detail.addedTimesMs.filterKeys { it in ids },
                trackIds = detail.orderedTrackIds,
                loadedTrackCount = count,
            )
        }
    }
}
