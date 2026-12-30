package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.SearchCategory
import com.niki914.neomusic.domain.model.SearchGroup
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchResource
import com.niki914.neomusic.domain.model.SearchSuggestions
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.protocol.parser.NeteaseArtworkUrl
import com.niki914.neomusic.protocol.parser.NeteasePrivilege
import com.niki914.neomusic.protocol.parser.NeteaseSongPayloadParser
import com.niki914.neomusic.protocol.parser.NeteaseUrlNormalizer
import com.niki914.neomusic.protocol.parser.arr
import com.niki914.neomusic.protocol.parser.bool
import com.niki914.neomusic.protocol.parser.fetchSongsByIds
import com.niki914.neomusic.protocol.parser.int
import com.niki914.neomusic.protocol.parser.long
import com.niki914.neomusic.protocol.parser.obj
import com.niki914.neomusic.protocol.parser.str
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class NeteaseSearchClient(
    private val client: NeteaseHttpClient,
    private val onAuthenticationRequired: (suspend () -> Unit)? = null,
) {
    suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory> {
        val response = client.eapiRaw(
            path = "/api/playlist/catalogue",
            fields = emptyMap(),
            credential = credential,
            profile = EapiProfile.SEARCH,
            retryTls = true,
        )
        val sub = response.arr("sub") ?: throw DomainError.InvalidResponse()
        val seen = mutableSetOf<String>()
        return sub.mapIndexedNotNull { index, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val name = obj.str("name")?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
            val group = obj.int("category") ?: return@mapIndexedNotNull null
            if (!seen.add(name)) return@mapIndexedNotNull null
            Triple(index, SearchCategory(name = name, group = group, isHot = obj.bool("hot") == true), Unit)
        }.sortedWith(
            compareByDescending<Triple<Int, SearchCategory, Unit>> { it.second.isHot }
                .thenBy { it.second.group }
                .thenBy { it.first },
        ).map { it.second }
    }

    suspend fun playlistsByCategory(
        category: String,
        offset: Int = 0,
        limit: Int = 50,
        credential: AuthCredential?,
    ): SearchPage {
        val response = client.eapiRaw(
            path = "/api/playlist/list",
            fields = mapOf(
                "cat" to JsonPrimitive(category),
                "order" to JsonPrimitive("hot"),
                "offset" to JsonPrimitive(offset),
                "limit" to JsonPrimitive(limit),
                "total" to JsonPrimitive(true),
            ),
            credential = credential,
            profile = EapiProfile.SEARCH,
            retryTls = true,
        )
        val raw = response.arr("playlists") ?: throw DomainError.InvalidResponse()
        val moreFlag = response.bool("more") ?: throw DomainError.InvalidResponse()
        val parsed = raw.mapNotNull { (it as? JsonObject)?.let(::parsePlaylistResource) }
        val items = uniqueResources(parsed)
        val hasMore = moreFlag && items.isNotEmpty()
        return SearchPage(
            groups = listOf(SearchGroup(SearchKind.PLAYLIST, items, hasMore)),
            nextOffset = offset + raw.size,
            hasMore = hasMore,
        )
    }

    suspend fun search(
        query: String,
        kind: SearchKind,
        offset: Int = 0,
        credential: AuthCredential?,
    ): SearchPage {
        val response = client.eapiRaw(
            path = "/api/search/get",
            fields = mapOf(
                "s" to JsonPrimitive(query),
                "type" to JsonPrimitive(kind.rawValue),
                "limit" to JsonPrimitive(30),
                "offset" to JsonPrimitive(offset),
            ),
            credential = credential,
            profile = EapiProfile.SEARCH,
            retryTls = true,
        )
        val page = parseSearchResponse(response, kind, offset)
        val missingIds = page.groups
            .flatMap { it.items }
            .mapNotNull { it.track }
            .filter { it.artworkUrl == null || it.durationSeconds <= 0.0 }
            .map { it.id }
            .distinct()
            .sorted()
        if (missingIds.isEmpty()) return page
        return try {
            val details = client.fetchSongsByIds(missingIds, credential)
            val lookup = LinkedHashMap<Long, Track>()
            for (track in details) {
                if (!lookup.containsKey(track.id)) lookup[track.id] = track
            }
            val updatedGroups = page.groups.map { group ->
                val updatedItems = group.items.map { item ->
                    if (item.kind == SearchKind.SONG) lookup[item.resourceId]?.let(::songResource) ?: item else item
                }
                group.copy(items = updatedItems)
            }
            page.copy(groups = updatedGroups)
        } catch (e: DomainError) {
            currentCoroutineContext().ensureActive()
            if (e is DomainError.AuthenticationRequired) onAuthenticationRequired?.invoke()
            page
        }
    }

    suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions = supervisorScope {
        val wordsDeferred = async { fetchKeywords(query, credential) }
        val matchesDeferred = async { fetchEntities(query, credential) }

        var keywords = emptyList<String>()
        var keywordError: DomainError? = null
        try {
            keywords = wordsDeferred.await()
        } catch (e: DomainError) {
            currentCoroutineContext().ensureActive()
            keywordError = e
        }

        try {
            val resources = matchesDeferred.await()
            currentCoroutineContext().ensureActive()
            if (keywordError is DomainError.AuthenticationRequired) {
                onAuthenticationRequired?.invoke()
            }
            SearchSuggestions(keywords = keywords, resources = resources)
        } catch (e: DomainError) {
            currentCoroutineContext().ensureActive()
            if (keywordError != null) {
                if (e is DomainError.AuthenticationRequired) throw e
                throw keywordError
            }
            if (e is DomainError.AuthenticationRequired) {
                onAuthenticationRequired?.invoke()
            }
            SearchSuggestions(keywords = keywords, resources = emptyList())
        }
    }

    private suspend fun fetchKeywords(query: String, credential: AuthCredential?): List<String> {
        val response = client.weapiRaw(
            path = "/api/search/suggest/keyword",
            fields = mapOf("s" to JsonPrimitive(query)),
            credential = credential,
            retryEmptyResponse = true,
            retryTls = true,
        )
        val allMatch = response.obj("result")?.arr("allMatch") ?: return emptyList()
        val seen = mutableSetOf<String>()
        return allMatch.mapNotNull { (it as? JsonObject)?.str("keyword") }
            .filter { it.isNotEmpty() && seen.add(it) }
            .take(8)
    }

    private suspend fun fetchEntities(query: String, credential: AuthCredential?): List<SearchResource> {
        val response = client.eapiRaw(
            path = "/api/search/suggest/multimatch",
            fields = mapOf("s" to JsonPrimitive(query), "type" to JsonPrimitive(1)),
            credential = credential,
            profile = EapiProfile.SEARCH,
            retryTls = true,
        )
        val result = response.obj("result") ?: return emptyList()
        val orders = result.arr("orders")?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?: listOf("artist", "album")
        val combined = orders.flatMap { key ->
            when (key) {
                "artist" -> parseArtistResources(result.arr("artist"))
                "album" -> parseAlbumResources(result.arr("album"))
                else -> emptyList()
            }
        }
        return uniqueResources(combined).take(3)
    }

    internal fun parseSearchResponse(root: JsonObject, kind: SearchKind, offset: Int): SearchPage {
        val code = root.int("code") ?: throw DomainError.InvalidResponse()
        if (code != 200) throw DomainError.Server(code)
        val result = root.obj("result") ?: return SearchPage(emptyList(), offset, false)
        val topPrivileges = NeteaseSongPayloadParser.privilegeMap(
            NeteaseSongPayloadParser.parsePrivilegeList(result.arr("privileges")),
        )
        if (kind == SearchKind.COMBINED) {
            return parseCombinedResult(result, topPrivileges)
        }
        val (raw, count) = when (kind) {
            SearchKind.SONG -> parseSongResources(result.arr("songs"), topPrivileges) to result.int("songCount")
            SearchKind.ARTIST -> parseArtistResources(result.arr("artists")) to result.int("artistCount")
            SearchKind.ALBUM -> parseAlbumResources(result.arr("albums")) to result.int("albumCount")
            SearchKind.PLAYLIST -> parsePlaylistResources(result.arr("playlists") ?: result.arr("playLists")) to result.int("playlistCount")
            SearchKind.COMBINED -> emptyList<SearchResource>() to null
        }
        val rawCount = when (kind) {
            SearchKind.SONG -> result.arr("songs")?.size ?: 0
            SearchKind.ARTIST -> result.arr("artists")?.size ?: 0
            SearchKind.ALBUM -> result.arr("albums")?.size ?: 0
            SearchKind.PLAYLIST -> (result.arr("playlists") ?: result.arr("playLists"))?.size ?: 0
            SearchKind.COMBINED -> 0
        }
        val next = offset + rawCount
        val hasMore = raw.isNotEmpty() && (result.bool("hasMore") ?: count?.let { next < it } ?: (rawCount == 30))
        return SearchPage(
            groups = listOf(SearchGroup(kind, uniqueResources(raw), hasMore)),
            nextOffset = next,
            hasMore = hasMore,
        )
    }

    private fun parseCombinedResult(
        result: JsonObject,
        topPrivileges: Map<Long, NeteasePrivilege>,
    ): SearchPage {
        val order = result.arr("order")
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_COMBINED_ORDER
        val seen = mutableSetOf<SearchKind>()
        val groups = order.mapNotNull { key ->
            val group = when (key.lowercase()) {
                "song" -> result.obj("song")?.let { section ->
                    val merged = LinkedHashMap(topPrivileges)
                    merged.putAll(
                        NeteaseSongPayloadParser.privilegeMap(
                            NeteaseSongPayloadParser.parsePrivilegeList(section.arr("privileges")),
                        ),
                    )
                    SearchGroup(
                        SearchKind.SONG,
                        uniqueResources(parseSongResources(section.arr("songs"), merged)),
                        section.bool("more") == true,
                    )
                }
                "artist" -> result.obj("artist")?.let { section ->
                    SearchGroup(SearchKind.ARTIST, uniqueResources(parseArtistResources(section.arr("artists"))), section.bool("more") == true)
                }
                "album" -> result.obj("album")?.let { section ->
                    SearchGroup(SearchKind.ALBUM, uniqueResources(parseAlbumResources(section.arr("albums"))), section.bool("more") == true)
                }
                "playlist" -> (result.obj("playList") ?: result.obj("playlist"))?.let { section ->
                    val rawList = section.arr("playLists") ?: section.arr("playlists")
                    SearchGroup(SearchKind.PLAYLIST, uniqueResources(parsePlaylistResources(rawList)), section.bool("more") == true)
                }
                else -> null
            }
            if (group != null && group.items.isNotEmpty() && seen.add(group.kind)) group else null
        }
        return SearchPage(groups = groups, nextOffset = 0, hasMore = false)
    }

    private fun parseSongResources(array: JsonArray?, privileges: Map<Long, NeteasePrivilege>): List<SearchResource> =
        array?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            NeteaseSongPayloadParser.parseSearchTrack(obj, privileges)?.let(::songResource)
        }.orEmpty()

    private fun parseArtistResources(array: JsonArray?): List<SearchResource> =
        array?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.long("id") ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            SearchResource(
                kind = SearchKind.ARTIST,
                resourceId = id,
                title = name,
                subtitle = "艺人",
                artworkUrl = NeteaseArtworkUrl.artist(obj.str("img1v1Url"), obj.str("picUrl")),
            )
        }.orEmpty()

    private fun parseAlbumResources(array: JsonArray?): List<SearchResource> =
        array?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.long("id") ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            val subtitle = obj.arr("artists")
                ?.mapNotNull { (it as? JsonObject)?.str("name") }
                ?.joinToString(" / ")
                ?: obj.obj("artist")?.str("name")
                ?: ""
            SearchResource(
                kind = SearchKind.ALBUM,
                resourceId = id,
                title = name,
                subtitle = subtitle,
                artworkUrl = NeteaseUrlNormalizer.httpsUrl(obj.str("picUrl")),
            )
        }.orEmpty()

    private fun parsePlaylistResources(array: JsonArray?): List<SearchResource> =
        array?.mapNotNull { (it as? JsonObject)?.let(::parsePlaylistResource) }.orEmpty()

    private fun parsePlaylistResource(obj: JsonObject): SearchResource? {
        val id = obj.long("id") ?: return null
        val name = obj.str("name") ?: return null
        return SearchResource(
            kind = SearchKind.PLAYLIST,
            resourceId = id,
            title = name,
            subtitle = obj.obj("creator")?.str("nickname").orEmpty(),
            artworkUrl = NeteaseUrlNormalizer.httpsUrl(obj.str("coverImgUrl")),
        )
    }

    private fun songResource(track: Track): SearchResource = SearchResource(
        kind = SearchKind.SONG,
        resourceId = track.id,
        title = track.title,
        subtitle = track.artist,
        artworkUrl = track.artworkUrl,
        track = track,
    )

    private fun uniqueResources(values: List<SearchResource>): List<SearchResource> {
        val seen = mutableSetOf<String>()
        return values.filter { it.resourceId > 0L && seen.add(it.id) }
    }

    private companion object {
        val DEFAULT_COMBINED_ORDER = listOf("song", "artist", "album", "playList")
    }
}
