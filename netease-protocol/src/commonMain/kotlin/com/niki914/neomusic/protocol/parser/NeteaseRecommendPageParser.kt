package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeArtistBadge
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.Track
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class ParsedRecommendPage(
    val heroCards: List<HomeHeroCard>,
    val blocks: List<HomeBlock>,
    val hasMore: Boolean,
    val nextCursor: String?,
    val blockCodeOrderList: String?,
    val algDemoteBlockCodeOrderList: String?,
    val callbackParameters: String?,
    val rawPositionCodes: List<String>,
)

object NeteaseRecommendPageParser {
    val DEFAULT_FALLBACK_ORDER: List<String> = listOf(
        "PAGE_RECOMMEND_DAILY_RECOMMEND", "PAGE_RECOMMEND_FANS_GROUP_LEADER",
        "PAGE_RECOMMEND_VIP_SMALL_CARD", "PAGE_RECOMMEND_VIP_MODULE", "PAGE_RECOMMEND_BANNER_6",
        "PAGE_RECOMMEND_RADAR", "PAGE_RECOMMEND_BANNER_1", "PAGE_RECOMMEND_FEELING_PLAYLIST_LOCATION",
        "PAGE_RECOMMEND_SHORTCUT", "PAGE_RECOMMEND_SCENE_PLAYLIST_LOCATION", "PAGE_RECOMMEND_COMBINATION",
        "PAGE_RECOMMEND_SPECIAL_CLOUD_VILLAGE_PLAYLIST", "PAGE_RECOMMEND_SURVEY", "PAGE_RECOMMEND_FIRM_PLAYLIST",
        "PAGE_RECOMMEND_RANK", "PAGE_RECOMMEND_NEW_SONG_AND_ALBUM", "PAGE_RECOMMEND_RED_SIMILAR_SONG",
        "PAGE_RECOMMEND_MONTH_YEAR_PLAYLIST", "PAGE_RECOMMEND_PRIVATE_RCMD_SONG", "PAGE_RECOMMEND_ARTIST_TREND",
        "PAGE_RECOMMEND_PODCAST_RADIO_PROGRAM",
    )

    private val EXCLUDED_POSITION_CODES = setOf(
        "PAGE_RECOMMEND_SHORTCUT",
        "PAGE_RECOMMEND_INSPIRATION_PLAYLIST",
        "PAGE_RECOMMEND_SURVEY",
        "PAGE_RECOMMEND_FANS_GROUP_LEADER",
        "PAGE_RECOMMEND_VIP_SMALL_CARD",
        "PAGE_RECOMMEND_VIP_MODULE",
    )

    private val EXCLUDED_POSITION_TOKENS = listOf(
        "PODCAST", "AUDIOBOOK", "AUDIO_BOOK", "VOICE",
        "BANNER", "SURVEY", "FANS_GROUP", "VIP_", "AD_", "LIVE", "VIDEO", "GAME",
    )

    fun cleanCoverUrl(raw: String?): String? {
        if (raw.isNullOrEmpty()) return null
        val queryIndex = raw.indexOf('?')
        val stripped = if (queryIndex >= 0 && raw.contains("music.126.net")) {
            raw.substring(0, queryIndex)
        } else {
            raw
        }
        return NeteaseUrlNormalizer.httpsUrl(stripped)
    }

    fun parsePage(root: JsonObject): ParsedRecommendPage {
        val payload = root.obj("data") ?: throw DomainError.InvalidResponse()
        val rawBlocks = payload.arr("blocks")
        val heroCards = mutableListOf<HomeHeroCard>()
        val blocks = mutableListOf<HomeBlock>()
        val rawPositions = mutableListOf<String>()

        rawBlocks?.forEach { element ->
            val rawBlock = element as? JsonObject ?: return@forEach
            val positionCode = rawBlock.str("positionCode")?.takeIf { it.isNotEmpty() } ?: return@forEach
            rawPositions.add(positionCode)

            if (positionCode == "PAGE_RECOMMEND_DAILY_RECOMMEND") {
                rawBlock.obj("dslData")?.let { heroCards.addAll(parseHeroCards(it)) }
                return@forEach
            }
            if (isExcluded(positionCode, rawBlock)) return@forEach
            val dsl = rawBlock.obj("dslData") ?: return@forEach
            NeteaseRecommendBlockParsers.parseMusicBlock(positionCode, dsl)?.let(blocks::add)
        }

        val hasMore = payload.bool("hasMore") == true
        val cursorPrim = payload["cursor"] as? JsonPrimitive
        val cursorString = when {
            cursorPrim == null -> null
            cursorPrim.isString -> cursorPrim.content.takeIf { it.isNotEmpty() }
            else -> payload.long("cursor")?.toString()
        }

        return ParsedRecommendPage(
            heroCards = heroCards,
            blocks = blocks,
            hasMore = hasMore,
            nextCursor = cursorString,
            blockCodeOrderList = payload.str("blockCodeOrderList"),
            algDemoteBlockCodeOrderList = payload.str("algDemoteBlockCodeOrderList"),
            callbackParameters = payload.str("callbackParameters"),
            rawPositionCodes = rawPositions,
        )
    }

    fun enrichSongs(blocks: List<HomeBlock>, lookup: Map<Long, Track>): List<HomeBlock> =
        NeteaseRecommendBlockParsers.enrichSongs(blocks, lookup)

    fun defaultEyebrow(kind: HomeHeroCardKind): String = when (kind) {
        HomeHeroCardKind.DAILY_SONGS -> "每日推荐"
        HomeHeroCardKind.STYLE_DAILY_SONGS -> "风格推荐"
        HomeHeroCardKind.HEART_MODE -> "心动模式"
        HomeHeroCardKind.PRIVATE_ROAMING -> "私人漫游"
        HomeHeroCardKind.PLAYLIST -> "精选歌单"
        HomeHeroCardKind.SIMILAR_ARTIST -> "相似艺人"
        HomeHeroCardKind.SIMILAR_SONG -> "相似歌曲"
        HomeHeroCardKind.PLACEHOLDER -> "推荐"
    }

    private fun isExcluded(positionCode: String, rawBlock: JsonObject): Boolean {
        val upper = positionCode.uppercase()
        if (upper in EXCLUDED_POSITION_CODES) return true
        if (EXCLUDED_POSITION_TOKENS.any { it in upper }) return true
        return rawBlock.obj("nativeData")?.get("banners").isPresentNonNull()
    }

    private fun isAdIdentifier(raw: String): Boolean {
        val lower = raw.lowercase()
        if (lower == "ad" || lower == "ads" || lower.contains("advert") ||
            lower.contains("banner") || lower.contains("sponsor")
        ) {
            return true
        }
        val tokens = lower.split(Regex("[^a-z0-9]+"))
        return "ad" in tokens || "ads" in tokens || "banner" in tokens
    }

    private fun isExcludedHeroResource(item: JsonObject): Boolean {
        val type = item.str("resourceType")?.lowercase().orEmpty()
        val moduleType = item.str("moduleType")?.lowercase().orEmpty()
        val subTitle = item.str("subTitle").orEmpty()
        if (type.contains("podcast") || type.contains("voice") || type.contains("dj") || isAdIdentifier(type)) {
            return true
        }
        if (moduleType.contains("podcast") || moduleType.contains("voice") || isAdIdentifier(moduleType)) {
            return true
        }
        return subTitle.contains("播客") || subTitle.contains("有声书") || subTitle.contains("广告")
    }

    private fun parseHeroCards(dsl: JsonObject): List<HomeHeroCard> {
        val content = NeteaseRecommendBlockParsers.findContentNode(dsl, 4) ?: return emptyList()
        val resources = (content.arr("resources") ?: content.arr("items")) ?: return emptyList()
        val cards = mutableListOf<HomeHeroCard>()
        val seenIds = mutableSetOf<String>()
        var seenPrimaryDaily = false
        var seenStyleDaily = false

        resources.forEachIndexed { index, element ->
            val item = element as? JsonObject ?: return@forEachIndexed
            if (isExcludedHeroResource(item)) return@forEachIndexed
            val rawType = item.trimmedStr("resourceType").orEmpty()
            val lowerType = rawType.lowercase()
            val moduleType = item.str("moduleType")?.lowercase().orEmpty()
            val action = item.str("action")?.lowercase().orEmpty()
            val resourceId = NeteaseRecommendBlockParsers.stringValue(item["resourceId"]).orEmpty()
            val title = item.trimmedStr("title").orEmpty()
            val singleLine = item.trimmedStr("singleLineTitle").orEmpty()
            val subTitle = item.trimmedStr("subTitle").orEmpty()
            val cover = cleanCoverUrl(item.str("coverImg") ?: item.str("coverUrl"))

            val kind = when {
                rawType == "dailySongs" || (lowerType.contains("daily") && lowerType.contains("song")) -> {
                    val isExplicitStyle = lowerType.contains("style") ||
                        lowerType.contains("category") ||
                        moduleType.contains("style") ||
                        moduleType.contains("category") ||
                        action.contains("style") ||
                        action.contains("category") ||
                        subTitle.contains("风格") ||
                        title.contains("风格") ||
                        singleLine.contains("风格")
                    if (isExplicitStyle || seenPrimaryDaily) {
                        if (seenStyleDaily) return@forEachIndexed
                        seenStyleDaily = true
                        HomeHeroCardKind.STYLE_DAILY_SONGS
                    } else {
                        seenPrimaryDaily = true
                        HomeHeroCardKind.DAILY_SONGS
                    }
                }
                rawType == "star" -> HomeHeroCardKind.HEART_MODE
                rawType == "fm" -> HomeHeroCardKind.PRIVATE_ROAMING
                rawType == "playList" || rawType == "playlist" || rawType == "list" -> HomeHeroCardKind.PLAYLIST
                rawType == "similarArtist" -> HomeHeroCardKind.SIMILAR_ARTIST
                rawType == "similarSong" -> HomeHeroCardKind.SIMILAR_SONG
                else -> HomeHeroCardKind.PLACEHOLDER
            }

            val eyebrow = subTitle.ifEmpty { defaultEyebrow(kind) }
            val resolvedTitle = title.ifEmpty { eyebrow }
            if (resolvedTitle.isEmpty()) return@forEachIndexed
            val cardId = "${wireKind(kind)}:${resourceId.ifEmpty { index.toString() }}"
            if (!seenIds.add(cardId)) return@forEachIndexed
            val artists = parseHeroArtists(item, resourceId, resolvedTitle, cover)
            val seedTrack = if (kind == HomeHeroCardKind.HEART_MODE) parseEmbeddedHeroSeedSong(item) else null
            val seedTrackId = seedTrack?.id ?: when (kind) {
                HomeHeroCardKind.HEART_MODE ->
                    NeteaseRecommendBlockParsers.longValue(item.obj("extInfo")?.get("songId"))?.takeIf { it > 0L }
                HomeHeroCardKind.PRIVATE_ROAMING ->
                    (NeteaseRecommendBlockParsers.longValue(item["coverId"])
                        ?: NeteaseRecommendBlockParsers.longValue(item["resourceId"]))?.takeIf { it > 0L }
                else -> null
            }

            cards.add(
                HomeHeroCard(
                    id = cardId,
                    kind = kind,
                    eyebrow = eyebrow,
                    title = resolvedTitle,
                    subtitle = singleLine,
                    resourceId = resourceId,
                    artworkUrl = cover ?: artists?.firstOrNull()?.artworkUrl,
                    artists = artists,
                    seedTrackId = seedTrackId,
                    seedTrack = seedTrack,
                ),
            )
        }
        return cards
    }

    private fun parseEmbeddedHeroSeedSong(item: JsonObject): Track? {
        val playInfo = item.obj("extInfo")?.obj("firstSongPlayInfo") ?: return null
        val songData = playInfo.obj("songData") ?: return null
        val id = NeteaseRecommendBlockParsers.longValue(songData["id"])?.takeIf { it > 0L } ?: return null
        val title = songData.trimmedStr("name") ?: return null
        val parsedArtists = songData.arr("artists")?.mapNotNull { elem ->
            val artist = elem as? JsonObject ?: return@mapNotNull null
            val name = artist.trimmedStr("name") ?: return@mapNotNull null
            ArtistRef(NeteaseRecommendBlockParsers.longValue(artist["id"]) ?: 0L, name)
        }.orEmpty()
        val albumObj = songData.obj("album")
        val albumId = NeteaseRecommendBlockParsers.longValue(albumObj?.get("id"))?.takeIf { it > 0L }
        val artworkUrl = cleanCoverUrl(albumObj?.str("picUrl") ?: item.str("coverImg"))
        val durationMs = songData.double("duration") ?: 0.0
        val privilege = playInfo.obj("songPrivilege") ?: songData.obj("privilege")
        val status = privilege?.int("st") ?: songData.int("status") ?: songData.int("st") ?: 0
        val isCloud = privilege?.flexibleBool("cs") == true || songData.flexibleBool("cs") == true
        return Track(
            id = id,
            title = title,
            artist = parsedArtists.joinToString(" / ") { it.name },
            album = albumObj?.trimmedStr("name").orEmpty(),
            artworkUrl = artworkUrl,
            durationSeconds = maxOf(0.0, durationMs / 1_000.0),
            unavailable = status < 0 && !isCloud,
            artists = parsedArtists.ifEmpty { null },
            albumId = albumId,
        )
    }

    private fun parseHeroArtists(
        item: JsonObject,
        fallbackResourceId: String,
        fallbackTitle: String,
        fallbackCover: String?,
    ): List<HomeArtistBadge>? {
        item.obj("resourceExtInfo")?.arr("artists")?.let { rawArtists ->
            val parsed = mutableListOf<HomeArtistBadge>()
            val seen = mutableSetOf<Long>()
            for (elem in rawArtists) {
                val artist = elem as? JsonObject ?: continue
                val id = NeteaseRecommendBlockParsers.longValue(artist["id"])?.takeIf { it > 0L } ?: continue
                if (!seen.add(id)) continue
                val name = artist.trimmedStr("name").orEmpty()
                val cover = cleanCoverUrl(artist.str("imgUrl") ?: artist.str("picUrl") ?: artist.str("img1v1Url"))
                parsed.add(HomeArtistBadge(id, name, cover))
            }
            if (parsed.isNotEmpty()) return parsed
        }
        if (item.str("resourceType") != "similarArtist") return null
        val ids = HomeFeed.parseNumericIdList(fallbackResourceId)
        if (ids.isEmpty()) return null
        val names = fallbackTitle
            .split('、', ',', '，')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return ids.mapIndexed { idx, id ->
            HomeArtistBadge(
                id = id,
                name = if (idx < names.size) names[idx] else "",
                artworkUrl = if (idx == 0) fallbackCover else null,
            )
        }
    }

    private fun wireKind(kind: HomeHeroCardKind): String = when (kind) {
        HomeHeroCardKind.DAILY_SONGS -> "dailySongs"
        HomeHeroCardKind.STYLE_DAILY_SONGS -> "styleDailySongs"
        HomeHeroCardKind.HEART_MODE -> "heartMode"
        HomeHeroCardKind.PRIVATE_ROAMING -> "privateRoaming"
        HomeHeroCardKind.PLAYLIST -> "playlist"
        HomeHeroCardKind.SIMILAR_ARTIST -> "similarArtist"
        HomeHeroCardKind.SIMILAR_SONG -> "similarSong"
        HomeHeroCardKind.PLACEHOLDER -> "placeholder"
    }
}
