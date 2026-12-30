package com.niki914.neomusic.domain.model

data class DailySnapshot(val date: String, val tracks: List<Track>, val id: String = date)

data class StyleTag(val tagId: Long, val tagName: String, val categoryId: Long, val categoryName: String) {
    val id: String get() = "$categoryId:$tagId"
}

data class StyleCategory(val categoryId: Long, val categoryName: String, val tags: List<StyleTag>) {
    val id: Long get() = categoryId
}

data class StyleDailySnapshot(
    val date: String,
    val activeTags: List<StyleTag>,
    val tracks: List<Track>,
    val id: String = date,
) {
    val activeTagLabel: String
        get() = activeTags.map { it.tagName }.filter { it.isNotEmpty() }.joinToString(" / ")
}

enum class HomeCategory {
    LIKED_SONGS, SONG_RECOMMENDATIONS, RECOMMENDED_PLAYLISTS, RADAR_PLAYLISTS,
    CHARTS, FOLLOWED_ARTISTS, SCENE_PLAYLISTS, NEW_SONGS,
}

enum class HomeShelfKind { SONGS, COVERS, PLACEHOLDER }

data class MemoryPlaylistMeta(
    val year: Int? = null,
    val month: Int? = null,
    val isAnnual: Boolean = false,
    val eyebrow: String? = null,
    val artistsText: String? = null,
    val rawTitle: String? = null,
)

enum class HomeHeroCardKind {
    DAILY_SONGS, STYLE_DAILY_SONGS, HEART_MODE, PRIVATE_ROAMING,
    PLAYLIST, SIMILAR_ARTIST, SIMILAR_SONG, PLACEHOLDER,
}

data class HomeArtistBadge(val id: Long, val name: String, val artworkUrl: String? = null)

data class HomeHeroCard(
    val id: String,
    val kind: HomeHeroCardKind,
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val resourceId: String,
    val artworkUrl: String? = null,
    val artists: List<HomeArtistBadge>? = null,
    val seedTrackId: Long? = null,
    val seedTrack: Track? = null,
) {
    val parsedResourceIds: List<Long> get() = HomeFeed.parseNumericIdList(resourceId)
}

enum class HomeBlockKind(val code: String) {
    CHARTS("NEOMUSIC_CHARTS"),
    FOLLOWED_ARTISTS("NEOMUSIC_FOLLOWED_RELEASES"),
    RECOMMENDED_PLAYLISTS("HOMEPAGE_BLOCK_PLAYLIST_RCMD"),
    RECOMMENDED_SONGS("HOMEPAGE_BLOCK_STYLE_RCMD"),
    RADAR_PLAYLISTS("HOMEPAGE_BLOCK_MGC_PLAYLIST"),
    VIP_SONGS("HOMPAGE_BLOCK_VIP_RCMD"),
    NEW_RELEASES("HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG"),
    OFFICIAL_PLAYLISTS("HOMEPAGE_BLOCK_OFFICIAL_PLAYLIST");

    companion object {
        fun fromCode(code: String): HomeBlockKind? = entries.firstOrNull { it.code == code }
    }
}

data class HomeTextTitle(val title: String? = null)
data class HomeImage(val imageUrl: String? = null)
data class HomeElement(
    val mainTitle: HomeTextTitle? = null,
    val subTitle: HomeTextTitle? = null,
    val image: HomeImage? = null,
)

data class HomeResource(
    val resourceType: String? = null,
    val resourceId: String? = null,
    val uiElement: HomeElement? = null,
    val track: Track? = null,
    val memoryMeta: MemoryPlaylistMeta? = null,
    val seedTrackIds: List<Long>? = null,
) {
    val id: String
        get() {
            val type = resourceType?.lowercase().orEmpty()
            return "${if (type == "playlist") "list" else type}/${resourceId ?: track?.id?.toString().orEmpty()}"
        }
    val title: String get() = uiElement?.mainTitle?.title ?: track?.title.orEmpty()
    val artworkUrl: String? get() = uiElement?.image?.imageUrl ?: track?.artworkUrl
    val numericId: Long? get() = resourceId?.toLongOrNull()
    val resolvedSeedTrackIds: List<Long>
        get() = seedTrackIds?.takeIf { it.isNotEmpty() } ?: HomeFeed.parseNumericIdList(resourceId)
    val isDisplayable: Boolean
        get() = title.isNotEmpty() && (resourceType?.lowercase() != "song" || track != null)
    val isSupportedMusicResource: Boolean
        get() {
            val type = resourceType?.lowercase().orEmpty()
            if (type == "placeholder") return !resourceId.isNullOrEmpty() && title.isNotEmpty()
            if (type == "similarsong" || type == "similarartist") {
                return resolvedSeedTrackIds.isNotEmpty() && title.isNotEmpty()
            }
            return (numericId ?: 0L) > 0L && type in SUPPORTED_TYPES
        }

    fun replacingImage(imageUrl: String?): HomeResource =
        copy(uiElement = HomeElement(uiElement?.mainTitle, uiElement?.subTitle, imageUrl?.let(::HomeImage)))

    fun attachingTrack(enrichedTrack: Track): HomeResource = copy(track = enrichedTrack)

    private companion object {
        val SUPPORTED_TYPES = setOf("song", "list", "playlist", "album", "artist")
    }
}

data class HomeCreative(
    val creativeId: String? = null,
    val creativeType: String? = null,
    val uiElement: HomeElement? = null,
    val resources: List<HomeResource>? = null,
)

data class HomeBlock(
    val blockCode: String,
    val uiElement: HomeElement? = null,
    val creatives: List<HomeCreative>? = null,
) {
    val kind: HomeBlockKind?
        get() = when (blockCode) {
            "HOMEPAGE_BLOCK_TOPLIST", "PAGE_RECOMMEND_RANK" -> HomeBlockKind.CHARTS
            "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW", "PAGE_RECOMMEND_ARTIST_TREND" -> HomeBlockKind.FOLLOWED_ARTISTS
            "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG_ALBUM", "PAGE_RECOMMEND_NEW_SONG_AND_ALBUM" -> HomeBlockKind.NEW_RELEASES
            "PAGE_RECOMMEND_RADAR" -> HomeBlockKind.RADAR_PLAYLISTS
            "PAGE_RECOMMEND_SPECIAL_CLOUD_VILLAGE_PLAYLIST" -> HomeBlockKind.RECOMMENDED_PLAYLISTS
            "PAGE_RECOMMEND_SCENE_PLAYLIST_LOCATION", "PAGE_RECOMMEND_FEELING_PLAYLIST_LOCATION",
            "PAGE_RECOMMEND_COMBINATION", "PAGE_RECOMMEND_MIXED_ARTIST_PLAYLIST",
            "PAGE_RECOMMEND_FIRM_PLAYLIST", "PAGE_RECOMMEND_MONTH_YEAR_PLAYLIST",
            "PAGE_RECOMMEND_REAL_TIME_INTEREST_RCMD",
            -> HomeBlockKind.OFFICIAL_PLAYLISTS
            "PAGE_RECOMMEND_RED_SIMILAR_SONG", "PAGE_RECOMMEND_PRIVATE_RCMD_SONG" -> HomeBlockKind.RECOMMENDED_SONGS
            else -> HomeBlockKind.fromCode(blockCode)
        }

    val title: String get() = uiElement?.subTitle?.title ?: uiElement?.mainTitle?.title.orEmpty()

    val isNonMusicBlock: Boolean
        get() {
            val upper = blockCode.uppercase()
            if (upper in EXCLUDED_BLOCK_CODES || EXCLUDED_CODE_TOKENS.any { it in upper }) return true
            val normalized = title.filterNot { it.isWhitespace() }
            return normalized in EXCLUDED_TITLES || normalized.contains("播客") || normalized.contains("有声书")
        }

    val category: HomeCategory?
        get() {
            if (isNonMusicBlock) return null
            val normalized = title.filterNot { it.isWhitespace() }
            when (blockCode) {
                "NEOMUSIC_NEW_SONGS" -> return HomeCategory.NEW_SONGS
                "NEOMUSIC_RECOMMENDED_PLAYLISTS" -> return HomeCategory.RECOMMENDED_PLAYLISTS
                "PAGE_RECOMMEND_RED_SIMILAR_SONG" -> return HomeCategory.LIKED_SONGS
                "PAGE_RECOMMEND_PRIVATE_RCMD_SONG" -> return HomeCategory.SONG_RECOMMENDATIONS
            }
            return when (kind) {
                HomeBlockKind.CHARTS -> HomeCategory.CHARTS
                HomeBlockKind.FOLLOWED_ARTISTS -> HomeCategory.FOLLOWED_ARTISTS
                HomeBlockKind.RECOMMENDED_PLAYLISTS -> HomeCategory.RECOMMENDED_PLAYLISTS
                HomeBlockKind.RADAR_PLAYLISTS -> HomeCategory.RADAR_PLAYLISTS
                HomeBlockKind.OFFICIAL_PLAYLISTS -> HomeCategory.SCENE_PLAYLISTS
                HomeBlockKind.NEW_RELEASES -> HomeCategory.NEW_SONGS
                HomeBlockKind.RECOMMENDED_SONGS, HomeBlockKind.VIP_SONGS ->
                    if (normalized.contains("根据你喜欢") || normalized.contains("根据你喜爱")) HomeCategory.LIKED_SONGS
                    else HomeCategory.SONG_RECOMMENDATIONS
                null -> if (normalized.contains("雷达")) HomeCategory.RADAR_PLAYLISTS else null
            }
        }

    val resources: List<HomeResource>
        get() {
            val result = mutableListOf<HomeResource>()
            val indices = mutableMapOf<String, Int>()
            for (creative in creatives.orEmpty()) {
                for (resource in creative.resources.orEmpty()) {
                    if (!resource.isSupportedMusicResource) continue
                    val existing = indices[resource.id]
                    if (existing != null) {
                        if (!result[existing].isDisplayable && resource.isDisplayable) result[existing] = resource
                    } else {
                        indices[resource.id] = result.size
                        result.add(resource)
                    }
                }
            }
            return result
        }

    val shelfKind: HomeShelfKind?
        get() {
            if (isNonMusicBlock || title.isBlank()) return null
            var songCount = 0
            var coverCount = 0
            var placeholderCount = 0
            for (resource in resources) {
                if (!resource.isDisplayable) continue
                when (resource.resourceType?.lowercase().orEmpty()) {
                    "song" -> if (resource.track != null) songCount++
                    "list", "playlist", "album", "artist", "similarsong", "similarartist" -> coverCount++
                    "placeholder" -> placeholderCount++
                }
            }
            if (placeholderCount > 0 && songCount == 0 && coverCount == 0) return HomeShelfKind.PLACEHOLDER
            if (songCount + coverCount == 0) return null
            if (blockCode == "PAGE_RECOMMEND_REAL_TIME_INTEREST_RCMD") return if (coverCount > 0) HomeShelfKind.COVERS else null
            if (blockCode == "PAGE_RECOMMEND_ARTIST_TREND") return HomeShelfKind.COVERS
            if (kind == HomeBlockKind.RECOMMENDED_SONGS || kind == HomeBlockKind.VIP_SONGS || blockCode == "NEOMUSIC_NEW_SONGS") {
                return if (songCount > 0) HomeShelfKind.SONGS else null
            }
            return if (songCount > 0 && songCount >= coverCount) HomeShelfKind.SONGS else HomeShelfKind.COVERS
        }

    val hasDisplayableResources: Boolean get() = shelfKind != null

    val contentIdentity: String
        get() = "$blockCode/${title.ifEmpty { creatives?.firstOrNull()?.creativeId.orEmpty() }}"

    val id: String
        get() {
            if (blockCode.startsWith("NEOMUSIC_")) return blockCode
            val anchor = creatives?.firstOrNull()?.creativeId ?: resources.firstOrNull()?.id.orEmpty()
            return listOf(blockCode, title.trim(), anchor).filter { it.isNotEmpty() }.joinToString("/")
        }

    val expandedMusicBlocks: List<HomeBlock>
        get() {
            if (isNonMusicBlock) return emptyList()
            val hasMixedCovers = blockCode != "PAGE_RECOMMEND_ARTIST_TREND" &&
                creatives?.any { it.creativeId?.endsWith("#covers") == true } == true
            if ((blockCode != "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG" && !hasMixedCovers) || creatives.isNullOrEmpty()) {
                return if (hasDisplayableResources) listOf(this) else emptyList()
            }
            val songCreatives = creatives.mapNotNull { c ->
                c.resources.orEmpty().filter {
                    it.isSupportedMusicResource && it.isDisplayable && it.resourceType?.lowercase() == "song" && it.track != null
                }.takeIf { it.isNotEmpty() }?.let { c.copy(resources = it) }
            }
            val coverCreatives = creatives.mapNotNull { c ->
                c.resources.orEmpty().filter {
                    it.isSupportedMusicResource && it.isDisplayable && it.resourceType?.lowercase() in COVER_TYPES
                }.takeIf { it.isNotEmpty() }?.let { c.copy(resources = it) }
            }
            if (songCreatives.isEmpty() || coverCreatives.isEmpty()) {
                return if (hasDisplayableResources) listOf(this) else emptyList()
            }
            val baseTitle = title.trim()
            val songTitle = if (baseTitle.isEmpty() || baseTitle == "新歌新碟") "新歌速递" else baseTitle
            val hasAlbums = coverCreatives.any { c -> c.resources.orEmpty().any { it.resourceType?.lowercase() == "album" } }
            val coverCode = if (blockCode == "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG") "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG_ALBUM" else "${blockCode}_COVERS"
            return listOf(
                HomeBlock("HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG", HomeElement(subTitle = HomeTextTitle(songTitle)), songCreatives),
                HomeBlock(coverCode, HomeElement(subTitle = HomeTextTitle(if (hasAlbums) "新碟上架" else baseTitle)), coverCreatives),
            ).filter { it.hasDisplayableResources }
        }

    private companion object {
        val COVER_TYPES = setOf("album", "list", "playlist", "artist")
        val EXCLUDED_TITLES = setOf("视频合辑", "音乐日历", "最近常听")
        val EXCLUDED_BLOCK_CODES = setOf(
            "HOMEPAGE_BANNER", "HOMEPAGE_BLOCK_OLD_DRAGON_BALL", "HOMEPAGE_BLOCK_HOT_TOPIC",
            "HOMEPAGE_MUSIC_CALENDAR", "HOMEPAGE_VOICELIST_RCMD", "HOMEPAGE_PODCAST24",
            "HOMEPAGE_BLOCK_YUNCUN_PRODUCED", "HOMEPAGE_BLOCK_VIDEO_PLAYLIST", "HOMEPAGE_BLOCK_NEW_HOT_COMMENT",
            "HOMEPAGE_VOICEBOOK_RCMD", "PAGE_RECOMMEND_SHORTCUT", "PAGE_RECOMMEND_INSPIRATION_PLAYLIST",
            "PAGE_RECOMMEND_SURVEY", "PAGE_RECOMMEND_FANS_GROUP_LEADER", "PAGE_RECOMMEND_VIP_SMALL_CARD",
            "PAGE_RECOMMEND_VIP_MODULE",
        )
        val EXCLUDED_CODE_TOKENS = listOf(
            "BANNER", "DRAGON_BALL", "CALENDAR", "TOPIC", "PODCAST", "AUDIOBOOK", "AUDIO_BOOK",
            "VOICE", "VIDEO", "YUNCUN", "COMMENT", "LIVE", "KSONG", "AD_", "GAME", "SURVEY", "FANS_GROUP",
        )
    }
}

data class HomeFeed(
    val blocks: List<HomeBlock>,
    val hasMore: Boolean? = null,
    val cursor: String? = null,
    val heroCards: List<HomeHeroCard>? = null,
) {
    fun merging(page: HomeFeed): HomeFeed {
        val result = blocks.toMutableList()
        for (block in page.blocks) {
            val index = result.indexOfFirst { it.contentIdentity == block.contentIdentity }
            if (index >= 0) {
                val previous = result[index]
                result[index] = HomeBlock(previous.blockCode, previous.uiElement ?: block.uiElement, previous.creatives.orEmpty() + block.creatives.orEmpty())
            } else {
                result.add(block)
            }
        }
        return HomeFeed(result, page.hasMore, page.cursor, heroCards ?: page.heroCards)
    }

    companion object {
        fun parseNumericIdList(raw: String?): List<Long> {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return emptyList()
            val seen = mutableSetOf<Long>()
            return trimmed.trim('[', ']').split(',')
                .mapNotNull { it.trim().trim('"', '\'').toLongOrNull() }
                .filter { it > 0L && seen.add(it) }
        }
    }
}

enum class SimilarRoamingSourceType { ARTIST, SONG }

enum class HomeQuickAction {
    DAILY_SONGS, STYLE_DAILY_SONGS, HOT_SONGS, HEART_MODE, PRIVATE_RADAR, PRIVATE_ROAMING, SIMILAR_SONGS,
}

sealed interface HomeQuickActionResult {
    data class Daily(val snapshot: DailySnapshot) : HomeQuickActionResult
    data class StyleDaily(val snapshot: StyleDailySnapshot) : HomeQuickActionResult
    data class PlaylistItem(val playlist: Playlist) : HomeQuickActionResult
    data class Tracks(val tracks: List<Track>) : HomeQuickActionResult
    data class Roaming(val id: String, val tracks: List<Track>) : HomeQuickActionResult
}

sealed class HomeActionError(message: String) : DomainError(message) {
    data object LoginRequired : HomeActionError("Login required")
    data object NoLikedSongs : HomeActionError("No liked songs")
    data object NoFavoritePlaylist : HomeActionError("Favorite playlist not found")
    data object NoCurrentOnlineSong : HomeActionError("No current online track")
    data object NoRadar : HomeActionError("No radar playlist available")
    data object NoHotChart : HomeActionError("No hot chart available")
    data object EmptySongs : HomeActionError("No playable tracks available")
    class RequestFailed(message: String) : HomeActionError(message)
}
