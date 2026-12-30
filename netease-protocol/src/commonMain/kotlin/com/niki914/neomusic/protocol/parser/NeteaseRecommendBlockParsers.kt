package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta
import com.niki914.neomusic.domain.model.Track
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal object NeteaseRecommendBlockParsers {
    private val PLAYLIST_TYPES = setOf("playlist", "list", "toplist")
    private val IGNORED_CONTENT_KEYS = setOf("header", "extInfo", "track", "log", "client")

    fun parseMusicBlock(positionCode: String, dsl: JsonObject): HomeBlock? {
        if (positionCode == "PAGE_RECOMMEND_ARTIST_TREND") return parseArtistTrendBlock(positionCode, dsl)
        if (positionCode == "PAGE_RECOMMEND_MUSIC_FM_LIST") {
            return NeteaseRecommendSpecialBlocks.parseMusicFmListBlock(positionCode, dsl)
        }
        val contentNode = findContentNode(dsl, 4) ?: return null
        val title = extractTitle(positionCode, dsl, contentNode)
        if (title.isEmpty()) return null
        contentNode.obj("content")?.arr("items")?.let { groups ->
            return parseGroupedBlock(positionCode, title, groups)
        }
        val rawResources = (contentNode.arr("resources") ?: contentNode.arr("items")) ?: return null
        if (rawResources.isEmpty()) return null
        return parseFlatShelfBlock(positionCode, title, rawResources)
    }

    fun findContentNode(node: JsonObject, depth: Int): JsonObject? {
        if (node["resources"] is JsonArray || node["items"] is JsonArray || node["content"] is JsonObject) {
            return node
        }
        if (depth <= 0) return null
        node.obj("blockResource")?.let { blockResource ->
            findContentNode(blockResource, depth - 1)?.let { return it }
        }
        for (key in node.keys.sorted()) {
            if (key in IGNORED_CONTENT_KEYS) continue
            val child = node[key] as? JsonObject ?: continue
            findContentNode(child, depth - 1)?.let { return it }
        }
        return null
    }

    fun enrichSongs(blocks: List<HomeBlock>, lookup: Map<Long, Track>): List<HomeBlock> {
        if (lookup.isEmpty()) return blocks
        return blocks.map { block ->
            val creatives = block.creatives ?: return@map block
            val needsEnrich = creatives.any { creative ->
                creative.resources.orEmpty().any { res ->
                    res.track != null || res.resourceType?.lowercase() == "similarsong"
                }
            }
            if (!needsEnrich) return@map block
            val updated = creatives.map { creative ->
                val resources = creative.resources.orEmpty().map { resource ->
                    val existingTrack = resource.track
                    val enriched = existingTrack?.let { lookup[it.id] }
                    when {
                        enriched != null && resource.resourceType?.lowercase() == "similarsong" ->
                            resource.attachingTrack(enriched)
                        enriched != null -> songResource(enriched)
                        resource.resourceType?.lowercase() == "similarsong" ->
                            resource.resolvedSeedTrackIds.firstOrNull()?.let(lookup::get)?.let(resource::attachingTrack)
                                ?: resource
                        else -> resource
                    }
                }
                creative.copy(resources = resources)
            }
            block.copy(creatives = updated)
        }
    }

    internal fun extractTitle(positionCode: String, dsl: JsonObject, content: JsonObject): String {
        val candidates = listOf(
            content.obj("header")?.str("title"),
            content.str("title"),
            dsl.obj("header")?.str("title"),
            dsl.str("title"),
        )
        candidates.firstNotNullOfOrNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }?.let { return it }
        return when (positionCode) {
            "PAGE_RECOMMEND_RADAR" -> "雷达歌单"
            "PAGE_RECOMMEND_RANK" -> "排行榜"
            else -> ""
        }
    }

    internal fun isExcludedVoiceType(rawType: String): Boolean =
        rawType.contains("podcast") || rawType.contains("dj") || rawType.contains("voice")

    internal fun stringValue(element: JsonElement?): String? {
        val prim = element as? JsonPrimitive ?: return null
        return if (prim.isString) prim.content.takeIf { it.isNotEmpty() } else prim.content
    }

    internal fun longValue(element: JsonElement?): Long? {
        val prim = element as? JsonPrimitive ?: return null
        return if (prim.isString) prim.content.trim().toLongOrNull() else prim.longOrNull
    }

    internal fun songResource(track: Track): HomeResource = HomeResource(
        resourceType = "song",
        resourceId = track.id.toString(),
        uiElement = null,
        track = track,
    )

    internal fun typedResource(
        type: String,
        id: String,
        title: String,
        subtitle: String?,
        image: String?,
        memoryMeta: MemoryPlaylistMeta? = null,
        seedTrackIds: List<Long>? = null,
    ): HomeResource = HomeResource(
        resourceType = type,
        resourceId = id,
        uiElement = HomeElement(
            mainTitle = HomeTextTitle(title),
            subTitle = subtitle?.let(::HomeTextTitle),
            image = image?.let(::HomeImage),
        ),
        memoryMeta = memoryMeta,
        seedTrackIds = seedTrackIds,
    )

    private fun parseGroupedBlock(positionCode: String, title: String, groups: JsonArray): HomeBlock? {
        val songCreatives = mutableListOf<HomeCreative>()
        val coverResources = mutableListOf<HomeResource>()
        val seenCoverIds = mutableSetOf<String>()

        groups.forEachIndexed { groupIndex, groupElement ->
            val group = groupElement as? JsonObject ?: return@forEachIndexed
            val rawItems = group.arr("items") ?: return@forEachIndexed
            val groupSongs = mutableListOf<HomeResource>()
            for (itemElement in rawItems) {
                val item = itemElement as? JsonObject ?: continue
                val rawType = item.str("resourceType")?.lowercase().orEmpty()
                if (isExcludedVoiceType(rawType)) continue
                val action = item.str("action")?.lowercase().orEmpty()
                val numericId = longValue(item["resourceId"])?.takeIf { it > 0L } ?: continue
                val itemTitle = item.trimmedStr("title") ?: continue
                val coverUrl = NeteaseRecommendPageParser.cleanCoverUrl(item.str("coverUrl") ?: item.str("coverImg"))
                val isPlaylist = rawType in PLAYLIST_TYPES ||
                    action.contains("playlist/detail") ||
                    action.startsWith("orpheus://playlist/")
                when {
                    isPlaylist -> if (seenCoverIds.add("list:$numericId")) {
                        coverResources.add(typedResource("list", numericId.toString(), itemTitle, item.trimmedStr("subTitle"), coverUrl))
                    }
                    rawType == "album" || rawType == "artist" -> if (seenCoverIds.add("$rawType:$numericId")) {
                        coverResources.add(typedResource(rawType, numericId.toString(), itemTitle, item.trimmedStr("subTitle"), coverUrl))
                    }
                    rawType.isEmpty() || rawType == "song" -> {
                        groupSongs.add(
                            songResource(
                                Track(
                                    id = numericId,
                                    title = itemTitle,
                                    artist = item.trimmedStr("artistName").orEmpty(),
                                    album = "",
                                    artworkUrl = coverUrl,
                                    durationSeconds = 0.0,
                                ),
                            ),
                        )
                    }
                }
            }
            if (groupSongs.isNotEmpty()) {
                songCreatives.add(HomeCreative("$positionCode#$groupIndex", "songGroup", null, groupSongs))
            }
        }
        val ui = HomeElement(subTitle = HomeTextTitle(title))
        if (coverResources.isNotEmpty() && songCreatives.isEmpty()) {
            return HomeBlock(positionCode, ui, listOf(HomeCreative(positionCode, null, null, coverResources)))
        }
        if (songCreatives.isEmpty()) return null
        val combined = if (coverResources.isNotEmpty()) {
            songCreatives + HomeCreative("$positionCode#covers", null, null, coverResources)
        } else {
            songCreatives
        }
        return HomeBlock(positionCode, ui, combined)
    }

    private fun parseFlatShelfBlock(positionCode: String, title: String, rawResources: JsonArray): HomeBlock? {
        val isRadar = positionCode == "PAGE_RECOMMEND_RADAR"
        val isMemory = positionCode == NeteaseMemoryPlaylist.BLOCK_CODE
        val parsedResources = mutableListOf<HomeResource>()
        val placeholderResources = mutableListOf<HomeResource>()

        rawResources.forEachIndexed { idx, element ->
            val item = element as? JsonObject ?: return@forEachIndexed
            val rawType = item.str("resourceType")?.lowercase().orEmpty()
            if (isExcludedVoiceType(rawType)) return@forEachIndexed
            val rawId = stringValue(item["resourceId"]).orEmpty()
            val rawTitle = item.trimmedStr("title").orEmpty()
            val rawSub = item.trimmedStr("subTitle")
            val cover = NeteaseRecommendPageParser.cleanCoverUrl(item.str("coverImg") ?: item.str("coverUrl"))
            val numericId = rawId.toLongOrNull()?.takeIf { it > 0L }

            when {
                rawType in PLAYLIST_TYPES && numericId != null -> {
                    if (isMemory) {
                        val meta = NeteaseRecommendSpecialBlocks.parseMemoryPlaylistMeta(item)
                        val descriptor = NeteaseMemoryPlaylist.parseDescriptor(
                            rawTitle = meta.rawTitle ?: rawTitle,
                            creator = "",
                            blockCode = positionCode,
                            meta = meta,
                        )
                        val displayTitle = descriptor?.title ?: rawTitle.ifEmpty { NeteaseMemoryPlaylist.DEFAULT_EYEBROW }
                        val memoryCover = cover ?: NeteaseRecommendSpecialBlocks.extractFmItemCoverUrl(item)
                        parsedResources.add(
                            typedResource("list", numericId.toString(), displayTitle, meta.artistsText ?: rawSub, memoryCover, meta),
                        )
                    } else {
                        val displayTitle = if (isRadar) {
                            item.obj("resourceExtInfo")?.arr("coverText")
                                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                                ?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() } ?: rawTitle
                        } else {
                            rawTitle
                        }
                        if (displayTitle.isNotEmpty()) {
                            val subtitle = if (isRadar) "NeoMusic 私人雷达" else rawSub?.let(NeteaseBrandText::display)
                            parsedResources.add(typedResource("list", numericId.toString(), displayTitle, subtitle, cover))
                        }
                    }
                }
                (rawType == "album" || rawType == "artist") && numericId != null && rawTitle.isNotEmpty() -> {
                    parsedResources.add(typedResource(rawType, numericId.toString(), rawTitle, rawSub, cover))
                }
                rawTitle.isNotEmpty() -> {
                    placeholderResources.add(typedResource("placeholder", rawId.ifEmpty { "$positionCode#$idx" }, rawTitle, rawSub, cover))
                }
            }
        }
        val ui = HomeElement(subTitle = HomeTextTitle(title))
        return when {
            parsedResources.isNotEmpty() -> HomeBlock(positionCode, ui, listOf(HomeCreative(positionCode, null, null, parsedResources)))
            placeholderResources.isNotEmpty() -> HomeBlock(positionCode, ui, listOf(HomeCreative(positionCode, "placeholder", null, placeholderResources)))
            else -> null
        }
    }

    private fun parseArtistTrendBlock(positionCode: String, dsl: JsonObject): HomeBlock? {
        var title = ""
        var rawItems: JsonArray? = null
        for (value in dsl.values) {
            val dict = value as? JsonObject ?: continue
            if (title.isEmpty()) title = dict.trimmedStr("blockTitle").orEmpty()
            if (rawItems == null) rawItems = dict.arr("items")?.takeIf { it.isNotEmpty() }
        }
        val resolvedTitle = title.ifEmpty { "你关注的艺人新动向" }
        val items = rawItems ?: return null
        val resources = items.mapNotNull { elem ->
            val item = elem as? JsonObject ?: return@mapNotNull null
            val rawType = item.str("resourceType")?.lowercase().orEmpty()
            if (isExcludedVoiceType(rawType)) return@mapNotNull null
            val numericId = longValue(item["resourceId"])?.takeIf { it > 0L } ?: return@mapNotNull null
            val itemTitle = item.trimmedStr("title") ?: return@mapNotNull null
            val artist = item.trimmedStr("subTitle")
            val cover = NeteaseRecommendPageParser.cleanCoverUrl(item.str("coverUrl") ?: item.str("coverImg"))
            when (rawType) {
                "album" -> typedResource("album", numericId.toString(), itemTitle, artist, cover)
                "song" -> songResource(
                    Track(numericId, itemTitle, artist.orEmpty(), "", cover, 0.0),
                )
                "playlist", "list", "toplist" -> typedResource("list", numericId.toString(), itemTitle, artist, cover)
                "artist" -> typedResource("artist", numericId.toString(), itemTitle, artist, cover)
                else -> null
            }
        }
        if (resources.isEmpty()) return null
        return HomeBlock(
            positionCode,
            HomeElement(subTitle = HomeTextTitle(resolvedTitle)),
            listOf(HomeCreative(positionCode, null, null, resources)),
        )
    }
}
