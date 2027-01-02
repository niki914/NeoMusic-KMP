// githooks:ignore-file file-token-limit
package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeBlockKind
import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeShelfKind
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.Track

object HomeSelectors {
    const val PRIMARY_PRIVATE_RADAR_ID = 3_136_952_023L
    private const val RECOMMEND_RANK_BLOCK_CODE = "PAGE_RECOMMEND_RANK"
    private const val SUBSCRIBED_ARTIST_NEW_BLOCK_CODE = "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW"
    private const val NEW_ALBUM_NEW_SONG_PREFIX = "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG"
    private val HOT_CHART_TITLES = setOf("热歌榜", "云音乐热歌榜", "NeoMusic 热歌榜")
    private val PLAYLIST_RESOURCE_TYPES = setOf("list", "playlist")

    fun isPlaylistType(resourceType: String?): Boolean =
        resourceType?.lowercase().orEmpty() in PLAYLIST_RESOURCE_TYPES

    fun playlist(resource: HomeResource): Playlist? {
        val id = resource.numericId ?: return null
        return Playlist(
            id = id,
            title = resource.title,
            creator = resource.uiElement?.subTitle?.title.orEmpty(),
            creatorId = 0L,
            artworkUrl = resource.artworkUrl,
            trackCount = 0,
            isFavorites = false,
        )
    }

    fun uniqueArtistNames(tracks: List<Track>, maxTracks: Int = 35, maxNames: Int = 40): List<String> {
        val names = mutableListOf<String>()
        for (track in tracks.take(maxTracks)) {
            val credits = track.artists.orEmpty().mapNotNull { realText(it.name) }
            val candidates = credits.ifEmpty { listOfNotNull(realText(track.artist)) }
            for (name in candidates) {
                if (name !in names) {
                    names.add(name)
                    if (names.size == maxNames) return names
                }
            }
        }
        return names
    }

    fun radarArtistSubtitle(tracks: List<Track>): String =
        uniqueArtistNames(tracks, maxTracks = 15, maxNames = 7).joinToString("、")

    fun artistSubtitle(tracks: List<Track>): String =
        uniqueArtistNames(tracks, maxTracks = 15, maxNames = 12).joinToString("、")

    fun computeRankPlaylistIds(state: HomeState): List<Long> {
        val ids = mutableListOf<Long>()
        val seen = mutableSetOf<Long>()
        for (block in state.feed?.blocks.orEmpty()) {
            if (block.category != HomeCategory.CHARTS) continue
            for (resource in block.resources) {
                if (!isPlaylistType(resource.resourceType)) continue
                val id = resource.numericId ?: continue
                if (id > 0L && seen.add(id)) ids.add(id)
            }
        }
        return ids
    }

    fun computeOfficialChartIdSet(state: HomeState): Set<Long> {
        val ids = mutableSetOf<Long>()
        for (resource in state.charts?.resources.orEmpty()) {
            val id = resource.numericId ?: continue
            if (id > 0L) ids.add(id)
        }
        ids.addAll(computeRankPlaylistIds(state))
        return ids
    }

    fun recommendRankCoverUrl(state: HomeState, id: Long): String? {
        for (block in state.feed?.blocks.orEmpty()) {
            if (block.blockCode != RECOMMEND_RANK_BLOCK_CODE) continue
            for (resource in block.resources) {
                if (resource.numericId == id && resource.artworkUrl != null) {
                    return resource.artworkUrl
                }
            }
        }
        return null
    }

    fun chartFirstSongArtworkUrl(
        state: HomeState,
        id: Long,
        detail: PlaylistDetail? = null,
        recommendRankFallback: String? = null,
    ): String? {
        val firstTrackCover = (detail ?: state.cachedDetails[id])
            ?.tracks
            ?.firstOrNull { it.artworkUrl != null }
            ?.artworkUrl
        return firstTrackCover ?: recommendRankFallback ?: recommendRankCoverUrl(state, id)
    }

    fun computeDisplayFeedBlocks(state: HomeState): List<HomeBlock> {
        val working = mutableListOf<HomeBlock>()
        val seenIdentities = mutableSetOf<String>()
        for (raw in state.feed?.blocks.orEmpty()) {
            for (block in raw.expandedMusicBlocks) {
                if (!block.hasDisplayableResources) continue
                if (!seenIdentities.add(block.contentIdentity)) continue
                val creatives = block.creatives
                if (block.category == HomeCategory.CHARTS && creatives != null) {
                    val isRecommendRank = block.blockCode == RECOMMEND_RANK_BLOCK_CODE
                    val normalizedCreatives = creatives.map { creative ->
                        val updatedResources = creative.resources.orEmpty().map { resource ->
                            val id = resource.numericId
                            if (!isPlaylistType(resource.resourceType) || id == null || id <= 0L) {
                                resource
                            } else {
                                val firstCover = chartFirstSongArtworkUrl(
                                    state = state,
                                    id = id,
                                    recommendRankFallback = if (isRecommendRank) resource.artworkUrl else null,
                                )
                                resource.replacingImage(firstCover)
                            }
                        }
                        HomeCreative(
                            creativeId = creative.creativeId,
                            creativeType = creative.creativeType,
                            uiElement = creative.uiElement,
                            resources = updatedResources,
                        )
                    }
                    working.add(HomeBlock(block.blockCode, block.uiElement, normalizedCreatives))
                } else {
                    working.add(block)
                }
            }
        }
        return working
    }

    fun computePlaylistCategories(state: HomeState): Map<Long, HomeCategory> {
        val feed = state.feed ?: return emptyMap()
        val categories = mutableMapOf<Long, HomeCategory>()
        for (block in feed.blocks.asReversed()) {
            val category = block.category ?: continue
            if (category != HomeCategory.RADAR_PLAYLISTS && block.kind != HomeBlockKind.OFFICIAL_PLAYLISTS) continue
            for (resource in block.resources) {
                if (!isPlaylistType(resource.resourceType)) continue
                val number = resource.numericId ?: continue
                categories[number] = category
            }
        }
        for (hero in feed.heroCards.orEmpty()) {
            if (hero.kind != HomeHeroCardKind.PLAYLIST) continue
            val number = hero.resourceId.toLongOrNull() ?: continue
            if (number !in categories) {
                categories[number] = if (hero.eyebrow.contains("雷达")) {
                    HomeCategory.RADAR_PLAYLISTS
                } else {
                    HomeCategory.SCENE_PLAYLISTS
                }
            }
        }
        return categories
    }

    fun hotChart(state: HomeState): HomeResource? {
        val chartResources = state.charts?.resources.orEmpty() +
            state.feed?.blocks?.firstOrNull { it.category == HomeCategory.CHARTS }?.resources.orEmpty()
        return chartResources.firstOrNull {
            it.title in HOT_CHART_TITLES && isPlaylistType(it.resourceType)
        }
    }

    fun heroRadarResource(state: HomeState): HomeResource? {
        for (card in state.heroCards) {
            if (card.kind != HomeHeroCardKind.PLAYLIST) continue
            val id = card.resourceId.toLongOrNull() ?: continue
            if (id > 0L && (id == PRIMARY_PRIVATE_RADAR_ID || card.eyebrow.contains("雷达") || card.title.contains("雷达"))) {
                val title = card.title.trim().ifEmpty { "私人雷达" }
                val subtitle = card.subtitle.ifEmpty { "NeoMusic 私人雷达" }
                return HomeResource(
                    resourceType = "list",
                    resourceId = id.toString(),
                    uiElement = HomeElement(
                        mainTitle = HomeTextTitle(title),
                        subTitle = HomeTextTitle(subtitle),
                        image = card.artworkUrl?.let(::HomeImage),
                    ),
                )
            }
        }
        return null
    }

    fun radarPlaylist(state: HomeState): HomeResource? =
        state.displayFeedBlocks
            .firstOrNull { it.category == HomeCategory.RADAR_PLAYLISTS }
            ?.resources
            ?.firstOrNull { it.isDisplayable && isPlaylistType(it.resourceType) }
            ?: heroRadarResource(state)

    fun heroReleaseCandidates(state: HomeState): List<HeroReleaseCandidate> {
        val candidates = mutableListOf<HeroReleaseCandidate>()
        val seenAlbumIds = mutableSetOf<Long>()
        val seenSemanticKeys = mutableSetOf<String>()
        val seenArtworkUrls = mutableSetOf<String>()
        fun consider(resource: HomeResource, isFollowedArtist: Boolean): Boolean {
            if (!resource.isDisplayable || resource.resourceType?.lowercase() != "album") return false
            val id = resource.numericId ?: return false
            if (id <= 0L || id in seenAlbumIds) return false
            val semanticKey = normalizeHeroReleaseKey(resource.title, resource.uiElement?.subTitle?.title)
            if (semanticKey.isNotEmpty() && semanticKey in seenSemanticKeys) return false
            val normalizedTitle = normalizeHeroTitle(resource.title)
            val artworkKey = normalizeHeroArtworkUrl(resource.artworkUrl)
                .takeIf { normalizedTitle.isNotEmpty() && it.isNotEmpty() }
                ?.let { "$normalizedTitle|$it" }
            if (artworkKey != null && artworkKey in seenArtworkUrls) return false
            seenAlbumIds.add(id)
            if (semanticKey.isNotEmpty()) seenSemanticKeys.add(semanticKey)
            if (artworkKey != null) seenArtworkUrls.add(artworkKey)
            candidates.add(HeroReleaseCandidate(resource, isFollowedArtist = isFollowedArtist))
            return candidates.size >= 2
        }
        val followedSources = listOfNotNull(
            state.followedReleases,
            state.feed?.blocks?.firstOrNull { it.blockCode == SUBSCRIBED_ARTIST_NEW_BLOCK_CODE },
        )
        for (block in followedSources) {
            for (resource in block.resources) {
                if (consider(resource, isFollowedArtist = true)) return candidates
            }
        }
        for (block in state.displayFeedBlocks) {
            if (!block.blockCode.startsWith(NEW_ALBUM_NEW_SONG_PREFIX)) continue
            for (resource in block.resources) {
                if (consider(resource, isFollowedArtist = false)) return candidates
            }
        }
        return candidates
    }

    fun normalizeHeroReleaseKey(title: String, artist: String?): String {
        val normalizedTitle = normalizeHeroTitle(title)
        if (normalizedTitle.isEmpty()) return ""
        return "$normalizedTitle|${normalizeHeroText(artist.orEmpty())}"
    }

    private val heroEditionTags = setOf(
        "explicit",
        "clean",
        "deluxe",
        "deluxe edition",
        "deluxe version",
        "explicit version",
        "clean version",
    )

    private fun normalizeHeroTitle(title: String): String {
        var result = normalizeHeroText(title)
        while (true) {
            val (start, tag) = trailingBracketSuffix(result) ?: break
            if (tag !in heroEditionTags) break
            result = result.substring(0, start).trim()
            if (result.isEmpty()) break
        }
        return result
    }

    private fun trailingBracketSuffix(value: String): Pair<Int, String>? {
        val open = when (value.lastOrNull()) {
            ')' -> '('
            ']' -> '['
            else -> return null
        }
        val start = value.lastIndexOf(open)
        if (start < 0) return null
        return start to value.substring(start + 1, value.length - 1).trim()
    }

    private fun normalizeHeroText(raw: String): String = raw
        .trim()
        .lowercase()
        .replace('（', '(')
        .replace('）', ')')
        .replace('［', '[')
        .replace('］', ']')
        .replace('–', '-')
        .replace('—', '-')
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun normalizeHeroArtworkUrl(raw: String?): String {
        val withoutQuery = raw.orEmpty().trim().substringBefore('?').substringBefore('#').trim()
        if (withoutQuery.isEmpty()) return ""
        val lowered = withoutQuery.lowercase()
        val withoutScheme = when {
            lowered.startsWith("https://") -> withoutQuery.substring(8)
            lowered.startsWith("http://") -> withoutQuery.substring(7)
            else -> withoutQuery
        }
        return withoutScheme.trim().lowercase().trimEnd('/')
    }

    fun heroFeaturedPlaylists(state: HomeState): List<HomeResource> {
        val result = mutableListOf<HomeResource>()
        val seenIds = mutableSetOf<Long>()
        val hotId = state.hotChartId
        val preferredBlocks = state.displayFeedBlocks.filter {
            it.blockCode != HomeMemoryPlaylist.BLOCK_CODE &&
                (it.category == HomeCategory.RECOMMENDED_PLAYLISTS ||
                    it.category == HomeCategory.RADAR_PLAYLISTS ||
                    it.category == HomeCategory.SCENE_PLAYLISTS)
        }
        for (block in preferredBlocks) {
            for (resource in block.resources) {
                if (!resource.isDisplayable || !isPlaylistType(resource.resourceType)) continue
                val id = resource.numericId ?: continue
                if (id > 0L && id != hotId && seenIds.add(id)) {
                    result.add(resource)
                    if (result.size >= 2) return result
                }
            }
        }
        return result
    }

    fun memoryPlaylistIds(state: HomeState): List<Long> {
        val ids = mutableListOf<Long>()
        val seen = mutableSetOf<Long>()
        for (block in state.displayFeedBlocks) {
            if (block.blockCode != HomeMemoryPlaylist.BLOCK_CODE) continue
            for (resource in block.resources) {
                if (!isPlaylistType(resource.resourceType)) continue
                val id = resource.numericId ?: continue
                if (id > 0L && seen.add(id)) {
                    ids.add(id)
                    if (ids.size >= 8) return ids
                }
            }
        }
        return ids
    }

    private fun realText(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() && it != "未知" && it != "Unknown" }
}

val HomeState.heroCards: List<HomeHeroCard>
    get() = feed?.heroCards.orEmpty()

val HomeState.rankPlaylistIds: List<Long>
    get() = HomeSelectors.computeRankPlaylistIds(this)

val HomeState.officialChartIdSet: Set<Long>
    get() = HomeSelectors.computeOfficialChartIdSet(this)

val HomeState.displayFeedBlocks: List<HomeBlock>
    get() = HomeSelectors.computeDisplayFeedBlocks(this)

val HomeState.heroReleaseCandidates: List<HeroReleaseCandidate>
    get() = HomeSelectors.heroReleaseCandidates(this)

val HomeState.heroFeaturedPlaylists: List<HomeResource>
    get() = HomeSelectors.heroFeaturedPlaylists(this)

val HomeState.hotChart: HomeResource?
    get() = HomeSelectors.hotChart(this)

val HomeState.hotChartId: Long?
    get() = hotChart?.numericId

val HomeState.radarPlaylist: HomeResource?
    get() = HomeSelectors.radarPlaylist(this)

val HomeState.heroRadarPlaylistId: Long?
    get() {
        for (card in heroCards) {
            if (card.kind != HomeHeroCardKind.PLAYLIST) continue
            val id = card.resourceId.toLongOrNull() ?: continue
            if (id > 0L && (id == HomeSelectors.PRIMARY_PRIVATE_RADAR_ID || card.eyebrow.contains("雷达"))) {
                return id
            }
        }
        return radarPlaylist?.numericId
    }

val HomeState.memoryPlaylistIds: List<Long>
    get() = HomeSelectors.memoryPlaylistIds(this)

val HomeState.heroHeartPlaylistId: Long?
    get() = heroCard(HomeHeroCardKind.HEART_MODE)?.resourceId?.toLongOrNull()?.takeIf { it > 0L }
        ?: likedPlaylistId

val HomeState.heroHeartSeedTrack: Track?
    get() = heroCard(HomeHeroCardKind.HEART_MODE)?.seedTrack?.takeIf { it.id > 0L && !it.unavailable }

val HomeState.heroHeartSeedTrackId: Long?
    get() = heroHeartSeedTrack?.id
        ?: heroCard(HomeHeroCardKind.HEART_MODE)?.seedTrackId?.takeIf { it > 0L }

val HomeState.heroRoamingSeedTrackId: Long?
    get() {
        val card = heroCard(HomeHeroCardKind.PRIVATE_ROAMING) ?: return null
        return card.seedTrackId?.takeIf { it > 0L }
            ?: card.resourceId.toLongOrNull()?.takeIf { it > 0L }
    }

val HomeState.feedHasNewSongs: Boolean
    get() = feed?.blocks?.any {
        (it.category == HomeCategory.NEW_SONGS || it.blockCode.startsWith("HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG")) &&
            it.hasDisplayableResources
    } == true

val HomeState.feedHasRecommendedPlaylists: Boolean
    get() = feed?.blocks?.any {
        it.category == HomeCategory.RECOMMENDED_PLAYLISTS && it.hasDisplayableResources
    } == true

fun HomeState.heroCard(kind: HomeHeroCardKind): HomeHeroCard? =
    heroCards.firstOrNull { it.kind == kind }

fun HomeState.isChartPlaylist(id: Long, playlist: Playlist? = null): Boolean =
    id in officialChartIdSet || (playlist ?: cachedDetails[id]?.playlist)?.isOfficialChart == true

fun HomeState.chartFirstSongArtworkUrl(
    id: Long,
    detail: PlaylistDetail? = null,
    recommendRankFallback: String? = null,
): String? = HomeSelectors.chartFirstSongArtworkUrl(this, id, detail, recommendRankFallback)

fun HomeState.resolvedPlaylistArtworkUrl(
    id: Long,
    detail: PlaylistDetail? = null,
    fallback: String? = null,
    isRecommendRankFallback: Boolean = false,
): String? {
    val resolvedDetail = detail ?: cachedDetails[id]
    return if (isChartPlaylist(id, resolvedDetail?.playlist)) {
        chartFirstSongArtworkUrl(
            id = id,
            detail = resolvedDetail,
            recommendRankFallback = if (isRecommendRankFallback) fallback else null,
        )
    } else {
        fallback ?: resolvedDetail?.playlist?.artworkUrl
    }
}

fun HomeState.currentDailySnapshot(today: String): DailySnapshot? =
    daily?.takeIf { it.date == today }

fun HomeState.currentStyleDailySnapshot(today: String): StyleDailySnapshot? =
    styleDaily?.takeIf { it.date == today }

fun HomeState.canOpenCachedQuickAction(action: HomeQuickAction, today: String): Boolean = when (action) {
    HomeQuickAction.DAILY_SONGS -> !currentDailySnapshot(today)?.tracks.isNullOrEmpty()
    HomeQuickAction.STYLE_DAILY_SONGS -> !currentStyleDailySnapshot(today)?.tracks.isNullOrEmpty()
    HomeQuickAction.HOT_SONGS -> hotChart?.numericId?.let { cachedDetails[it]?.hasInitialPage } == true
    HomeQuickAction.PRIVATE_RADAR -> radarPlaylist?.numericId?.let { cachedDetails[it]?.hasInitialPage } == true
    else -> false
}

fun HomeState.memoryResource(id: Long): HomeResource? {
    for (block in displayFeedBlocks) {
        if (block.blockCode != HomeMemoryPlaylist.BLOCK_CODE) continue
        block.resources.firstOrNull { it.numericId == id }?.let { return it }
    }
    return null
}

fun HomeState.memoryArtistNames(playlistId: Long): List<String> =
    cachedDetails[playlistId]?.tracks?.let {
        HomeSelectors.uniqueArtistNames(it, maxTracks = 20, maxNames = 6)
    }.orEmpty()

fun HomeState.radarArtistNames(playlistId: Long): List<String> =
    cachedDetails[playlistId]?.tracks?.let(HomeSelectors::uniqueArtistNames).orEmpty()

fun HomeState.radarArtistSubtitle(playlistId: Long): String =
    cachedDetails[playlistId]?.tracks?.let(HomeSelectors::radarArtistSubtitle).orEmpty()

fun HomeState.dailyArtistNames(today: String): List<String> =
    currentDailySnapshot(today)?.tracks?.let(HomeSelectors::uniqueArtistNames).orEmpty()

fun HomeState.dailyArtistSubtitle(today: String): String =
    currentDailySnapshot(today)?.tracks?.let(HomeSelectors::artistSubtitle).orEmpty()

fun HomeState.styleDailyArtistNames(today: String): List<String> =
    currentStyleDailySnapshot(today)?.tracks?.let(HomeSelectors::uniqueArtistNames).orEmpty()

fun HomeState.styleDailyTagLabel(today: String): String {
    val active = currentStyleDailySnapshot(today)?.activeTagLabel.orEmpty()
    if (active.isNotEmpty()) return active
    val title = heroCard(HomeHeroCardKind.STYLE_DAILY_SONGS)?.title?.trim().orEmpty()
    return if (title.isNotEmpty() && title != "风格推荐" && title != "每日推荐") title else ""
}

val HomeState.hotChartArtistNames: List<String>
    get() = hotChart?.numericId?.let { cachedDetails[it]?.tracks }?.let(HomeSelectors::uniqueArtistNames).orEmpty()

val HomeState.hotChartArtistSubtitle: String
    get() = hotChart?.numericId?.let { cachedDetails[it]?.tracks }?.let(HomeSelectors::artistSubtitle).orEmpty()

val HomeState.fallbackFeedSong: Track?
    get() = displayFeedBlocks
        .asSequence()
        .filter { it.shelfKind == HomeShelfKind.SONGS }
        .flatMap { it.resources.asSequence() }
        .mapNotNull { it.track }
        .firstOrNull { it.id > 0L && !it.unavailable }
