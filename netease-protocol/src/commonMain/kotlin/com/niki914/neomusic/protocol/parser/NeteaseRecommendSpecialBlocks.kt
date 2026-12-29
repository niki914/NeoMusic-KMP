package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta
import io.ktor.http.decodeURLQueryComponent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal object NeteaseRecommendSpecialBlocks {
    private val PLAYLIST_TYPES = setOf("playlist", "list", "toplist")
    private val NESTED_CONTAINERS = listOf("extInfo", "resourceExtInfo", "uiElement", "extraMap", "trackExtInfo", "ext")
    private val SEED_NESTED_CONTAINERS = listOf("extInfo", "resourceExtInfo", "extraMap", "trackExtInfo", "ext")
    private val COVER_KEYS = listOf("coverImg", "coverUrl", "picUrl", "imageUrl", "bgImg", "backgroundUrl", "backgroundImg")
    private val YEAR_KEYS = listOf("year", "yearText", "yearStr", "reportYear", "memoryYear")
    private val MONTH_KEYS = listOf("month", "monthNum", "monthText", "monthStr", "monthEn", "enMonth", "monthName")
    private val EXPLICIT_DATE_KEYS = listOf("date", "dateText", "timeText", "time", "badge", "label")
    private val TITLE_KEYS = listOf("specialText", "mainTitle", "playlistName", "name")
    private val SUBTITLE_KEYS = listOf("singleLineTitle", "subTitle")
    private val ARTIST_KEYS = listOf("subTitle", "singleLineTitle", "desc", "description", "artistNames", "artistsText", "bottomText")
    private val SEED_ID_KEYS = listOf("songIds", "sourceIds", "songId", "musicId")
    private val SONG_LIST_KEYS = listOf("songs", "songList", "songDataList")
    private val PREFERRED_ACTION_KEYS = setOf("sourceids", "songids", "songid", "musicid")
    private val FALLBACK_ACTION_KEYS = setOf("id", "targetid")

    fun parseMemoryPlaylistMeta(item: JsonObject): MemoryPlaylistMeta {
        val containers = buildList {
            add(item)
            NESTED_CONTAINERS.forEach { key -> item.obj(key)?.let(::add) }
        }
        val rawTitle = item.trimmedStr("title").orEmpty()
        val eyebrow = rawTitle.ifEmpty { NeteaseMemoryPlaylist.DEFAULT_EYEBROW }
        var year = NeteaseMemoryPlaylist.extractYear(rawTitle)
        var month: Int? = null
        var isAnnual = rawTitle.contains("年度") || rawTitle.contains("年报")
        var rawPlaylistTitle = rawTitle.takeIf { it.contains("月歌单") || it.contains("年度报告") }
        var artistsText: String? = null

        for (dict in containers) {
            if (year == null) {
                for (key in YEAR_KEYS) {
                    val num = NeteaseRecommendBlockParsers.longValue(dict[key])
                    if (num != null && num in 2010L..2099L) {
                        year = num.toInt()
                        break
                    }
                    dict.str(key)?.let(NeteaseMemoryPlaylist::extractYear)?.let {
                        year = it
                        break
                    }
                }
            }
            dict.arr("coverText")?.mapNotNull { (it as? JsonPrimitive)?.content }?.joinToString(" ")?.let { joined ->
                if (year == null) year = NeteaseMemoryPlaylist.extractYear(joined)
                if (joined.contains("年度") || joined.contains("年报")) isAnnual = true
            }
            for (key in EXPLICIT_DATE_KEYS + TITLE_KEYS + SUBTITLE_KEYS) {
                val trimmed = dict.trimmedStr(key) ?: continue
                if (rawPlaylistTitle == null && (trimmed.contains("月歌单") || trimmed.contains("年度报告"))) {
                    rawPlaylistTitle = trimmed
                }
                if (year == null) year = NeteaseMemoryPlaylist.extractYear(trimmed)
                if (trimmed.contains("年度") || trimmed.contains("年报")) isAnnual = true
            }
            if (artistsText == null) artistsText = extractMemoryArtists(dict)
        }

        if (!isAnnual) month = extractMemoryMonth(containers)
        item.trimmedStr("action")?.let { action ->
            if (year == null) year = NeteaseMemoryPlaylist.extractYear(action)
            if (!isAnnual && month == null) month = NeteaseMemoryPlaylist.extractMonth(action, allowEnglish = false)
        }
        if (!isAnnual && month == null && year != null) isAnnual = true
        return MemoryPlaylistMeta(year, month, isAnnual, eyebrow, artistsText, rawPlaylistTitle)
    }

    fun parseMusicFmListBlock(positionCode: String, dsl: JsonObject): HomeBlock? {
        val contentNode = NeteaseRecommendBlockParsers.findContentNode(dsl, 4) ?: return null
        val title = NeteaseRecommendBlockParsers.extractTitle(positionCode, dsl, contentNode)
            .ifEmpty { "从你喜欢的歌曲开始漫游" }
        val rawItems: List<JsonObject> = (contentNode.arr("resources") ?: contentNode.arr("items"))
            ?.takeIf { it.isNotEmpty() }
            ?.mapNotNull { it as? JsonObject }
            ?: contentNode.obj("content")?.arr("items")?.flatMap { group ->
                val obj = group as? JsonObject ?: return@flatMap emptyList()
                obj.arr("items")?.mapNotNull { it as? JsonObject } ?: listOf(obj)
            }
            ?: return null

        val resources = mutableListOf<HomeResource>()
        val seenIds = mutableSetOf<String>()
        for (item in rawItems) {
            val rawType = item.str("resourceType")?.lowercase().orEmpty()
            if (NeteaseRecommendBlockParsers.isExcludedVoiceType(rawType)) continue
            val rawTitle = item.trimmedStr("title") ?: continue
            val rawSub = item.trimmedStr("subTitle") ?: item.trimmedStr("singleLineTitle")
            val cover = extractFmItemCoverUrl(item)
            val action = item.str("action")?.lowercase().orEmpty()
            val isExplicitPlaylist = rawType in PLAYLIST_TYPES &&
                !action.contains("radio") && !action.contains("fm") && !action.contains("roam")
            if (isExplicitPlaylist) {
                val numericId = NeteaseRecommendBlockParsers.longValue(item["resourceId"])?.takeIf { it > 0L } ?: continue
                if (seenIds.add("list:$numericId")) {
                    resources.add(
                        NeteaseRecommendBlockParsers.typedResource(
                            "list", numericId.toString(), rawTitle, rawSub?.let(NeteaseBrandText::display), cover,
                        ),
                    )
                }
                continue
            }
            val seedIds = extractFmSeedIds(item)
            if (seedIds.isEmpty()) continue
            val idString = seedIds.joinToString(",")
            val resType = if (rawType == "similarartist") "similarArtist" else "similarSong"
            if (seenIds.add("$resType:$idString")) {
                resources.add(
                    NeteaseRecommendBlockParsers.typedResource(
                        resType, idString, rawTitle, rawSub?.let(NeteaseBrandText::display), cover, seedTrackIds = seedIds,
                    ),
                )
            }
        }
        if (resources.isEmpty()) return null
        return HomeBlock(
            positionCode,
            HomeElement(subTitle = HomeTextTitle(title)),
            listOf(HomeCreative(positionCode, null, null, resources)),
        )
    }

    fun extractFmItemCoverUrl(item: JsonObject): String? {
        for (key in COVER_KEYS) {
            NeteaseRecommendPageParser.cleanCoverUrl(item.str(key))?.let { return it }
        }
        for (arrayKey in listOf("coverImgs", "images")) {
            item.arr(arrayKey)?.forEach { elem ->
                val raw = (elem as? JsonPrimitive)?.takeIf { it.isString }?.content
                NeteaseRecommendPageParser.cleanCoverUrl(raw)?.let { return it }
            }
        }
        for (nestedKey in NESTED_CONTAINERS) {
            val dict = item.obj(nestedKey) ?: continue
            for (key in COVER_KEYS) {
                NeteaseRecommendPageParser.cleanCoverUrl(dict.str(key))?.let { return it }
            }
            dict.obj("firstSongPlayInfo")?.obj("songData")?.let { songData ->
                val album = songData.obj("album") ?: songData.obj("al")
                NeteaseRecommendPageParser.cleanCoverUrl(album?.str("picUrl"))?.let { return it }
            }
            for (listKey in SONG_LIST_KEYS) {
                val first = dict.arr(listKey)?.firstOrNull() as? JsonObject ?: continue
                val album = first.obj("album") ?: first.obj("al")
                NeteaseRecommendPageParser.cleanCoverUrl(album?.str("picUrl"))?.let { return it }
                NeteaseRecommendPageParser.cleanCoverUrl(first.str("picUrl") ?: first.str("coverUrl"))?.let { return it }
            }
        }
        return null
    }

    private fun extractMemoryArtists(dict: JsonObject): String? {
        dict.arr("artists")?.let { arr ->
            val names = arr.mapNotNull { elem ->
                when (elem) {
                    is JsonObject -> elem.trimmedStr("name")
                    is JsonPrimitive -> if (elem.isString) elem.content.trim().takeIf { it.isNotEmpty() } else null
                    else -> null
                }
            }
            if (names.isNotEmpty()) return names.joinToString("、")
        }
        for (key in ARTIST_KEYS) {
            val trimmed = dict.trimmedStr(key) ?: continue
            val excluded = trimmed == NeteaseMemoryPlaylist.DEFAULT_EYEBROW ||
                trimmed == NeteaseMemoryPlaylist.CREATOR_NAME ||
                trimmed.startsWith("每月") ||
                trimmed.contains("月歌单") ||
                trimmed.contains("年度报告") ||
                trimmed.toIntOrNull() != null
            if (!excluded) return trimmed
        }
        return null
    }

    private fun extractMemoryMonth(containers: List<JsonObject>): Int? {
        for (dict in containers) {
            for (key in MONTH_KEYS) {
                val num = NeteaseRecommendBlockParsers.longValue(dict[key])
                if (num != null && num in 1L..12L) return num.toInt()
                val trimmed = dict.trimmedStr(key) ?: continue
                trimmed.toIntOrNull()?.takeIf { it in 1..12 }?.let { return it }
                NeteaseMemoryPlaylist.extractMonth(trimmed, allowEnglish = true)?.let { return it }
            }
        }
        for (dict in containers) {
            dict.arr("coverText")?.mapNotNull { (it as? JsonPrimitive)?.content }?.joinToString(" ")?.let { joined ->
                NeteaseMemoryPlaylist.extractMonth(joined, allowEnglish = true)?.let { return it }
            }
            for (key in EXPLICIT_DATE_KEYS) {
                val trimmed = dict.trimmedStr(key) ?: continue
                NeteaseMemoryPlaylist.extractMonth(trimmed, allowEnglish = true)?.let { return it }
            }
        }
        for (dict in containers) {
            for (key in TITLE_KEYS + SUBTITLE_KEYS) {
                val trimmed = dict.trimmedStr(key) ?: continue
                NeteaseMemoryPlaylist.extractMonth(trimmed, allowEnglish = false)?.let { return it }
            }
        }
        return null
    }

    private fun extractFmSeedIds(item: JsonObject): List<Long> {
        val result = mutableListOf<Long>()
        val seen = mutableSetOf<Long>()
        fun append(ids: List<Long>) {
            for (id in ids) if (id > 0L && seen.add(id)) result.add(id)
        }
        fun parseAny(raw: JsonElement?): List<Long> = when (raw) {
            is JsonPrimitive ->
                if (raw.isString) HomeFeed.parseNumericIdList(raw.content)
                else listOfNotNull(raw.longOrNull?.takeIf { it > 0L })
            is JsonArray -> raw.mapNotNull { entry ->
                when (entry) {
                    is JsonObject -> NeteaseRecommendBlockParsers.longValue(entry["id"])
                        ?: NeteaseRecommendBlockParsers.longValue(entry["songId"])
                        ?: NeteaseRecommendBlockParsers.longValue(entry["resourceId"])
                    else -> NeteaseRecommendBlockParsers.longValue(entry)
                }
            }
            else -> emptyList()
        }

        val isPlaylistTyped = item.str("resourceType")?.lowercase().orEmpty() in PLAYLIST_TYPES
        if (!isPlaylistTyped) append(parseAny(item["resourceId"]))
        for (key in SEED_ID_KEYS) append(parseAny(item[key]))
        if (result.isEmpty()) item.trimmedStr("action")?.let { append(extractIdsFromAction(it)) }
        for (nestedKey in SEED_NESTED_CONTAINERS) {
            val dict = item.obj(nestedKey) ?: continue
            for (key in SEED_ID_KEYS) append(parseAny(dict[key]))
            dict.obj("firstSongPlayInfo")?.obj("songData")?.let { append(parseAny(it["id"])) }
            for (listKey in SONG_LIST_KEYS) append(parseAny(dict[listKey]))
        }
        if (isPlaylistTyped && result.isEmpty()) append(parseAny(item["resourceId"]))
        if (result.isEmpty()) append(parseAny(item["coverId"]))
        return result
    }

    private fun extractIdsFromAction(action: String): List<Long> {
        val query = action.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return emptyList()
        val pairs = query.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null else part.substring(0, eq).lowercase() to part.substring(eq + 1)
        }
        val result = mutableListOf<Long>()
        val seen = mutableSetOf<Long>()
        for (keySet in listOf(PREFERRED_ACTION_KEYS, FALLBACK_ACTION_KEYS)) {
            for ((name, rawValue) in pairs) {
                if (name !in keySet) continue
                val decoded = try {
                    rawValue.decodeURLQueryComponent(plusIsSpace = true)
                } catch (_: IllegalArgumentException) {
                    rawValue
                }
                for (id in HomeFeed.parseNumericIdList(decoded)) {
                    if (id > 0L && seen.add(id)) result.add(id)
                }
            }
            if (result.isNotEmpty()) break
        }
        return result
    }
}
