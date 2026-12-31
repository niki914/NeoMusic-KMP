package com.niki914.neomusic.domain.model

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class ArtistRef(val id: Long, val name: String, val artworkUrl: String? = null)

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String? = null,
    val durationSeconds: Double,
    val unavailable: Boolean = false,
    val artists: List<ArtistRef>? = null,
    val albumId: Long? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
)

data class Playlist(
    val id: Long,
    val title: String,
    val creator: String,
    val creatorId: Long,
    val artworkUrl: String? = null,
    val trackCount: Int,
    val isFavorites: Boolean,
    val isSubscribed: Boolean? = null,
    val createTimeMs: Long? = null,
    val updateTimeMs: Long? = null,
    val description: String? = null,
    val updateFrequency: String? = null,
    val privacy: Int? = null,
    val specialType: Int? = null,
    val coverId: Long? = null,
) {
    val isOfficialChart: Boolean
        get() {
            if (specialType == 10) return true
            val cleanCreator = creator.trim()
            val cleanTitle = title.trim()
            val isEditorial = cleanCreator == "网易云音乐" || cleanCreator == "NeoMusic" ||
                cleanCreator.startsWith("云音乐") || cleanCreator.startsWith("NeoMusic ")
            return isEditorial && (cleanTitle.endsWith("榜") || cleanTitle.contains("排行榜"))
        }

    fun isManageable(ownerId: Long): Boolean =
        creatorId == ownerId && !isFavorites && specialType == 0 && isSubscribed != true
}

data class PlaylistDetail(
    val playlist: Playlist,
    val tracks: List<Track>,
    val addedTimesMs: Map<Long, Long> = emptyMap(),
    val trackIds: List<Long>? = null,
    val loadedTrackCount: Int? = null,
) {
    val orderedTrackIds: List<Long> get() = trackIds ?: tracks.map { it.id }
    val initialPageCount: Int get() = minOf(INITIAL_PAGE_SIZE, orderedTrackIds.size)
    val nextOffset: Int get() = (loadedTrackCount ?: tracks.size).coerceIn(0, orderedTrackIds.size)
    val hasInitialPage: Boolean get() = nextOffset >= initialPageCount
    val isComplete: Boolean get() = nextOffset >= orderedTrackIds.size

    fun displayArtworkUrl(isChart: Boolean = false): String? =
        if (isChart || playlist.isOfficialChart) tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl
        else playlist.artworkUrl

    companion object {
        const val INITIAL_PAGE_SIZE = 100
    }
}

enum class AudioQuality(val wireValue: String) {
    STANDARD("standard"),
    HIGH("exhigh"),
    LOSSLESS("lossless"),
    HI_RES("hires");

    val isLosslessOrHigher: Boolean
        get() = when (this) {
            STANDARD, HIGH -> false
            LOSSLESS, HI_RES -> true
        }

    val fallbacks: List<AudioQuality>
        get() = when (this) {
            STANDARD -> listOf(STANDARD)
            HIGH -> listOf(HIGH, STANDARD)
            LOSSLESS -> listOf(LOSSLESS, HIGH, STANDARD)
            HI_RES -> listOf(HI_RES, LOSSLESS, HIGH, STANDARD)
        }

    companion object {
        private val KNOWN_LOSSY_EXTENSIONS = setOf("mp3", "aac", "ogg", "opus", "wma")

        fun resolveServerLevel(
            rawLevel: String?,
            fileExtension: String?,
            requested: AudioQuality,
        ): AudioQuality {
            val ext = fileExtension?.trim()?.lowercase()
            val isKnownLossy = ext != null && ext in KNOWN_LOSSY_EXTENSIONS
            val normalized = rawLevel?.trim()?.lowercase().orEmpty()

            val parsed = when (normalized) {
                "standard", "higher" -> STANDARD
                "exhigh" -> HIGH
                "lossless" -> LOSSLESS
                "hires", "jyeffect", "sky", "jymaster" -> HI_RES
                else -> null
            }

            if (parsed != null) {
                return if (isKnownLossy && parsed.isLosslessOrHigher) HIGH else parsed
            }
            if (isKnownLossy && requested.isLosslessOrHigher) return HIGH
            if (normalized.isNotEmpty() && requested.isLosslessOrHigher) return HIGH
            return requested
        }
    }
}

data class PlaybackStream(
    val url: String,
    val expiresAtMs: Long,
    val quality: AudioQuality,
    val fileExtension: String? = null,
    val byteCount: Long? = null,
    val checksum: String? = null,
    val isAccompaniment: Boolean = false,
) {
    val contentVersion: String?
        get() = if (isAccompaniment) {
            if (checksum != null) "accompany:${quality.wireValue}:$checksum"
            else "accompany:${quality.wireValue}"
        } else {
            checksum?.let { "${quality.wireValue}:$it" }
        }
}

data class Album(
    val id: Long,
    val title: String,
    val artist: String,
    val artworkUrl: String? = null,
    val publishTimeMs: Long? = null,
    val type: String = "",
    val trackCount: Int = 0,
    val artists: List<ArtistRef>? = null,
    val releaseYear: Int? = null,
)

data class ArtistDetail(val artist: ArtistRef, val biography: String, val tracks: List<Track>)

data class AlbumDetail(val album: Album, val tracks: List<Track>)

data class PageResult<T>(val items: List<T>, val hasMore: Boolean, val advance: Int)

object PaginationRunner {
    suspend fun <T> collect(id: (T) -> Long, fetch: suspend (offset: Int) -> PageResult<T>): List<T> {
        val result = mutableListOf<T>()
        val seen = mutableSetOf<Long>()
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = fetch(offset)
            currentCoroutineContext().ensureActive()
            val previousCount = result.size
            for (item in page.items) {
                if (seen.add(id(item))) result.add(item)
            }
            if (!page.hasMore) return result
            if (page.items.isEmpty() && offset > 0) return result
            if (result.size <= previousCount || page.advance <= 0) {
                throw DomainError.InvalidResponse("Pagination stalled at offset $offset")
            }
            offset += page.advance
        }
    }
}
