package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PageResult
import com.niki914.neomusic.domain.model.PaginationRunner
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.protocol.parser.NeteaseSongPayloadParser
import com.niki914.neomusic.protocol.parser.NeteaseUrlNormalizer
import com.niki914.neomusic.protocol.parser.arr
import com.niki914.neomusic.protocol.parser.bool
import com.niki914.neomusic.protocol.parser.fetchSongsByIds
import com.niki914.neomusic.protocol.parser.flexibleLong
import com.niki914.neomusic.protocol.parser.int
import com.niki914.neomusic.protocol.parser.isPresentNonNull
import com.niki914.neomusic.protocol.parser.long
import com.niki914.neomusic.protocol.parser.obj
import com.niki914.neomusic.protocol.parser.str
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

class NeteaseLibraryClient(
    private val client: NeteaseHttpClient,
) {
    suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist> =
        PaginationRunner.collect(id = { it.id }) { offset ->
            val response = client.eapiRaw(
                path = "/api/user/playlist",
                fields = mapOf(
                    "uid" to JsonPrimitive(userId),
                    "limit" to JsonPrimitive(PLAYLIST_PAGE_SIZE),
                    "offset" to JsonPrimitive(offset),
                ),
                credential = credential,
                profile = EapiProfile.ACCOUNT,
                retryTls = true,
            )
            val rawPlaylists = response.arr("playlist") ?: throw DomainError.InvalidResponse()
            val hasMore = response.bool("more") ?: throw DomainError.InvalidResponse()
            val items = rawPlaylists.map { element ->
                val obj = element as? JsonObject ?: throw DomainError.InvalidResponse()
                val raw = NeteaseSongPayloadParser.parsePlaylistObject(obj)?.playlist
                    ?: throw DomainError.InvalidResponse()
                val isSubscribed = raw.isSubscribed == true && raw.creatorId != userId && !raw.isFavorites
                val isFavorites = raw.isFavorites && raw.creatorId == userId
                raw.copy(isFavorites = isFavorites, isSubscribed = isSubscribed)
            }
            PageResult(items = items, hasMore = hasMore, advance = PLAYLIST_PAGE_SIZE)
        }

    suspend fun playlistDetail(
        id: Long,
        credential: AuthCredential?,
        trackLimit: Int? = null,
        prefetched: List<Track> = emptyList(),
    ): PlaylistDetail {
        val requestLimit = (trackLimit ?: PlaylistDetail.INITIAL_PAGE_SIZE).coerceIn(0, TRACK_BATCH_SIZE)
        val response = client.eapiRaw(
            path = "/api/v6/playlist/detail",
            fields = mapOf(
                "id" to JsonPrimitive(id),
                "n" to JsonPrimitive(requestLimit),
                "s" to JsonPrimitive(0),
            ),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val playlistObj = response.obj("playlist") ?: throw DomainError.InvalidResponse()
        val parsed = NeteaseSongPayloadParser.parsePlaylistObject(playlistObj, response.arr("privileges"))
            ?: throw DomainError.InvalidResponse()
        val ids = parsed.trackIds ?: throw DomainError.InvalidResponse()
        val base = PlaylistDetail(
            playlist = parsed.playlist,
            tracks = emptyList(),
            addedTimesMs = parsed.addedTimesMs,
            trackIds = ids,
            loadedTrackCount = 0,
        )
        val targetEnd = (trackLimit ?: ids.size).coerceIn(0, ids.size)
        val combinedPrefetched = prefetched.filter { !it.unavailable } + parsed.tracks
        return loadThrough(base, targetEnd, combinedPrefetched, credential)
    }

    suspend fun loadMorePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
        limit: Int = PlaylistDetail.INITIAL_PAGE_SIZE,
    ): PlaylistDetail {
        currentCoroutineContext().ensureActive()
        if (detail.isComplete) return detail
        val targetEnd = (detail.nextOffset + maxOf(1, limit)).coerceAtMost(detail.orderedTrackIds.size)
        return loadThrough(detail, targetEnd, emptyList(), credential)
    }

    suspend fun completePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
    ): PlaylistDetail {
        currentCoroutineContext().ensureActive()
        if (detail.isComplete) return detail
        return loadThrough(detail, detail.orderedTrackIds.size, emptyList(), credential)
    }

    suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track> =
        client.fetchSongsByIds(ids, credential)

    suspend fun trackDetail(id: Long, credential: AuthCredential?): Track =
        client.fetchSongsByIds(listOf(id), credential).firstOrNull { it.id == id }
            ?: throw DomainError.InvalidResponse()

    suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long> {
        val response = client.eapiRaw(
            path = "/api/song/like/get",
            fields = mapOf("uid" to JsonPrimitive(userId)),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val array = response.arr("ids") ?: throw DomainError.InvalidResponse()
        val result = LinkedHashSet<Long>(array.size)
        for (element in array) {
            val id = (element as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                ?: throw DomainError.InvalidResponse()
            result.add(id)
        }
        return result
    }

    suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist> {
        val path = if (credential == null) {
            "/api/personalized/playlist"
        } else {
            "/api/v1/discovery/recommend/resource"
        }
        val fields = mapOf(
            "limit" to JsonPrimitive(30),
            "total" to JsonPrimitive(true),
            "n" to JsonPrimitive(1000),
        )
        return fetchWithWeapiFallback(path, fields, credential, allowFallback = credential != null) { response ->
            val items = response.arr("result") ?: response.arr("recommend")
                ?: throw DomainError.InvalidResponse()
            val seen = HashSet<Long>()
            val result = ArrayList<Playlist>(items.size)
            for (element in items) {
                val obj = element as? JsonObject ?: throw DomainError.InvalidResponse()
                val id = obj.long("id") ?: throw DomainError.InvalidResponse()
                val name = obj.str("name") ?: throw DomainError.InvalidResponse()
                if (!seen.add(id)) continue
                val creator = obj.obj("creator")
                result.add(
                    Playlist(
                        id = id,
                        title = name,
                        creator = creator?.str("nickname") ?: "",
                        creatorId = creator?.long("userId") ?: 0L,
                        artworkUrl = NeteaseUrlNormalizer.httpsUrl(obj.str("picUrl")),
                        trackCount = obj.int("trackCount") ?: 0,
                        isFavorites = false,
                    ),
                )
            }
            result
        }
    }

    suspend fun dailyRecommendations(credential: AuthCredential): List<Track> =
        fetchWithWeapiFallback(
            path = "/api/v3/discovery/recommend/songs",
            fields = emptyMap(),
            credential = credential,
            allowFallback = true,
        ) { response ->
            val data = response.obj("data") ?: throw DomainError.InvalidResponse()
            val dailySongs = data.arr("dailySongs") ?: throw DomainError.InvalidResponse()
            val privileges = NeteaseSongPayloadParser.privilegeMap(
                NeteaseSongPayloadParser.parsePrivilegeList(data.arr("privileges")),
            )
            val seen = HashSet<Long>()
            NeteaseSongPayloadParser.parseMusicTrackList(dailySongs, privileges)
                .filter { seen.add(it.id) }
        }

    suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>> =
        fetchWithWeapiFallback(
            path = "/api/homepage/category/daily/song/list",
            fields = emptyMap(),
            credential = credential,
            allowFallback = true,
        ) { response ->
            val data = response.obj("data") ?: throw DomainError.InvalidResponse()
            val dailySongs = data.arr("dailySongs") ?: throw DomainError.InvalidResponse()
            val seen = HashSet<Long>()
            val tracks = dailySongs.mapNotNull { element ->
                (element as? JsonObject)?.let(NeteaseSongPayloadParser::parseHomeTrack)
            }.filter { it.id > 0L && seen.add(it.id) }
            val tags = extractCategories(data["tags"] ?: data).flatMap { it.tags }
            tags to tracks
        }

    suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory> =
        fetchWithWeapiFallback(
            path = "/api/homepage/daily/song/config/get",
            fields = emptyMap(),
            credential = credential,
            allowFallback = true,
        ) { response ->
            extractCategories(response["data"] ?: response)
        }

    suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential) {
        val idsLiteral = tagIds.joinToString(",")
        val tagsJson = "{\"tagIds\":[$idsLiteral],\"categoryId\":$categoryId}"
        client.eapiRaw(
            path = "/api/homepage/daily/song/tag/save",
            fields = mapOf("tags" to JsonPrimitive(tagsJson)),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
    }

    private suspend fun loadThrough(
        detail: PlaylistDetail,
        end: Int,
        prefetched: List<Track>,
        credential: AuthCredential?,
    ): PlaylistDetail {
        currentCoroutineContext().ensureActive()
        val ids = detail.orderedTrackIds.take(end)
        val lookup = LinkedHashMap<Long, Track>()
        for (track in detail.tracks) lookup[track.id] = track
        for (track in prefetched) lookup[track.id] = track
        val seen = HashSet<Long>()
        val missing = ids.filter { lookup[it] == null && seen.add(it) }
        val batches = missing.chunked(TRACK_BATCH_SIZE)
        if (batches.isNotEmpty()) {
            val semaphore = Semaphore(MAX_CONCURRENCY)
            val fetched = coroutineScope {
                batches.map { batch ->
                    async { semaphore.withPermit { tracks(batch, credential) } }
                }.awaitAll()
            }
            for (group in fetched) {
                for (track in group) lookup[track.id] = track
            }
        }
        currentCoroutineContext().ensureActive()
        return PlaylistDetail(
            playlist = detail.playlist,
            tracks = ids.mapNotNull { lookup[it] },
            addedTimesMs = detail.addedTimesMs,
            trackIds = detail.orderedTrackIds,
            loadedTrackCount = end,
        )
    }

    private suspend fun <T> fetchWithWeapiFallback(
        path: String,
        fields: Map<String, JsonElement>,
        credential: AuthCredential?,
        allowFallback: Boolean,
        decode: (JsonObject) -> T,
    ): T {
        return try {
            decode(client.eapiRaw(path, fields, credential, EapiProfile.ACCOUNT, retryTls = true))
        } catch (e: DomainError.InvalidResponse) {
            if (!allowFallback) throw e
            decode(client.weapiRaw(path, fields, credential, retryTls = true))
        } catch (e: DomainError.EmptyResponse) {
            if (!allowFallback) throw e
            decode(client.weapiRaw(path, fields, credential, retryTls = true))
        }
    }

    private data class MutableCategory(
        val id: Long,
        val name: String,
        val tags: MutableList<StyleTag>,
    )

    internal fun extractCategories(node: JsonElement): List<StyleCategory> {
        val collected = ArrayList<MutableCategory>()
        val seenTags = HashSet<String>()
        val syntheticCategoryIdsByName = HashMap<String, Long>()
        var nextSyntheticCategoryId = 1000L

        fun appendCategory(id: Long, name: String, rawTags: List<JsonObject>) {
            val parsed = ArrayList<StyleTag>()
            for (rawTag in rawTags) {
                val tagId = (rawTag.flexibleLong("tagId") ?: rawTag.flexibleLong("id"))
                    ?.takeIf { it > 0L } ?: continue
                val tagName = (rawTag.str("tagName") ?: rawTag.str("name") ?: rawTag.str("title"))
                    ?.trim().orEmpty()
                if (tagName.isEmpty()) continue
                val catId = rawTag.flexibleLong("categoryId") ?: id
                val catName = rawTag.str("categoryName")?.trim() ?: name
                val tag = StyleTag(
                    tagId = tagId,
                    tagName = tagName,
                    categoryId = catId,
                    categoryName = catName,
                )
                if (seenTags.add(tag.id)) parsed.add(tag)
            }
            if (parsed.isEmpty()) return
            val effectiveId = parsed.first().categoryId
            val existingIndex = collected.indexOfFirst {
                it.id == effectiveId && (it.name.isNotEmpty() || name.isEmpty())
            }
            if (existingIndex >= 0) {
                collected[existingIndex].tags.addAll(parsed)
            } else {
                collected.add(MutableCategory(effectiveId, name, parsed))
            }
        }

        fun walk(current: JsonElement, depth: Int) {
            if (depth > MAX_CATEGORY_DEPTH) return
            when (current) {
                is JsonArray -> for (element in current) walk(element, depth + 1)
                is JsonObject -> {
                    val catName = (current.str("categoryName") ?: current.str("name") ?: current.str("title"))
                        ?.trim().orEmpty()
                    val explicitCatId = current.flexibleLong("categoryId") ?: current.flexibleLong("id")
                    for (tagListKey in TAG_LIST_KEYS) {
                        val arr = current.arr(tagListKey) ?: continue
                        if (arr.isEmpty() || !arr.all { it is JsonObject }) continue
                        val tagObjects = arr.map { it as JsonObject }
                        val looksLikeTags = tagObjects.any {
                            it["tagId"].isPresentNonNull() || it["tagName"].isPresentNonNull()
                        }
                        if (!looksLikeTags) continue
                        val catId = when {
                            explicitCatId != null -> explicitCatId
                            catName.isNotEmpty() && syntheticCategoryIdsByName.containsKey(catName) ->
                                syntheticCategoryIdsByName.getValue(catName)
                            else -> {
                                val assigned = nextSyntheticCategoryId
                                nextSyntheticCategoryId += 1L
                                if (catName.isNotEmpty()) syntheticCategoryIdsByName[catName] = assigned
                                assigned
                            }
                        }
                        appendCategory(catId, catName, tagObjects)
                    }
                    for ((key, value) in current) {
                        if (key in SKIPPED_CATEGORY_KEYS) continue
                        if (value is JsonObject || value is JsonArray) walk(value, depth + 1)
                    }
                }
                else -> Unit
            }
        }

        walk(node, 0)
        return collected.map {
            StyleCategory(
                categoryId = it.id,
                categoryName = it.name.ifEmpty { DEFAULT_CATEGORY_NAME },
                tags = it.tags,
            )
        }
    }

    private companion object {
        const val PLAYLIST_PAGE_SIZE = 200
        const val TRACK_BATCH_SIZE = 100
        const val MAX_CONCURRENCY = 3
        const val MAX_CATEGORY_DEPTH = 5
        const val DEFAULT_CATEGORY_NAME = "曲风"
        val TAG_LIST_KEYS = listOf("tagVOList", "tagList", "tags", "subTagList", "children")
        val SKIPPED_CATEGORY_KEYS = setOf("dailySongs", "orderSongs", "recommendReasons")
    }
}
