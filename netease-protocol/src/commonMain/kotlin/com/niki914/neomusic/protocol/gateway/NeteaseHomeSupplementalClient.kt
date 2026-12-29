package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.protocol.parser.NeteaseSongPayloadParser
import com.niki914.neomusic.protocol.parser.NeteaseUrlNormalizer
import com.niki914.neomusic.protocol.parser.arr
import com.niki914.neomusic.protocol.parser.fetchSongsByIds
import com.niki914.neomusic.protocol.parser.long
import com.niki914.neomusic.protocol.parser.obj
import com.niki914.neomusic.protocol.parser.str
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import com.niki914.neomusic.protocol.transport.currentTimeMillis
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

internal class NeteaseHomeSupplementalClient(
    private val client: NeteaseHttpClient,
    private val artistClient: NeteaseArtistClient,
    private val onAuthenticationRequired: (suspend () -> Unit)? = null,
    private val clockMillis: () -> Long = ::currentTimeMillis,
) {
    suspend fun intelligenceModeTracks(
        playlistId: Long,
        seedTrackId: Long,
        credential: AuthCredential,
    ): List<Track> {
        val response = client.eapiRaw(
            path = "/api/playmode/intelligence/list",
            fields = mapOf(
                "songId" to JsonPrimitive(seedTrackId),
                "type" to JsonPrimitive("fromPlayOne"),
                "playlistId" to JsonPrimitive(playlistId),
                "startMusicId" to JsonPrimitive(seedTrackId),
                "count" to JsonPrimitive(1),
            ),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val data = response.arr("data") ?: throw DomainError.InvalidResponse()
        val seen = mutableSetOf<Long>()
        val ids = data.mapNotNull { (it as? JsonObject)?.long("id") }.filter { it > 0L && seen.add(it) }
        if (ids.isEmpty()) return emptyList()
        val details = client.fetchSongsByIds(ids, credential)
        val lookup = LinkedHashMap<Long, Track>()
        for (track in details) lookup[track.id] = track
        return ids.mapNotNull(lookup::get)
    }

    suspend fun personalFm(
        credential: AuthCredential,
        mode: String = "EXPLORE",
        limit: Int = 30,
    ): List<Track> {
        val response = client.eapiRaw(
            path = "/api/v1/radio/get",
            fields = mapOf("mode" to JsonPrimitive(mode), "limit" to JsonPrimitive(limit.coerceIn(1, 50))),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        return parseHomeTrackBatch(response.arr("data") ?: throw DomainError.InvalidResponse())
    }

    suspend fun similarRoamingFm(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        credential: AuthCredential,
        limit: Int = 9,
    ): List<Track> {
        val seen = mutableSetOf<Long>()
        val uniqueIds = sourceIds.filter { it > 0L && seen.add(it) }
        if (uniqueIds.isEmpty()) return emptyList()
        val wireSourceType = when (sourceType) {
            SimilarRoamingSourceType.ARTIST -> "artist"
            SimilarRoamingSourceType.SONG -> "song"
        }
        val response = client.eapiRaw(
            path = "/api/v1/radio/get",
            fields = mapOf(
                "mode" to JsonPrimitive("SIMILAR"),
                "sourceType" to JsonPrimitive(wireSourceType),
                "sourceIds" to JsonPrimitive("[${uniqueIds.joinToString(",")}]"),
                "limit" to JsonPrimitive(limit.coerceIn(1, 9)),
            ),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        return parseHomeTrackBatch(response.arr("data") ?: throw DomainError.InvalidResponse())
    }

    suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int = 50): List<Track> {
        val fields = mapOf(
            "songid" to JsonPrimitive(id),
            "limit" to JsonPrimitive(limit.coerceIn(1, 50)),
            "offset" to JsonPrimitive(0),
        )
        val response = try {
            client.eapiRaw("/api/v1/discovery/simiSong", fields, credential, EapiProfile.ACCOUNT, retryTls = true)
        } catch (e: DomainError) {
            if (e is DomainError.InvalidResponse || e is DomainError.EmptyResponse) {
                client.weapiRaw("/api/v1/discovery/simiSong", fields, credential, retryEmptyResponse = true, retryTls = true)
            } else {
                throw e
            }
        }
        return parseHomeTrackBatch(response.arr("songs") ?: throw DomainError.InvalidResponse())
    }

    suspend fun newTracks(credential: AuthCredential?, limit: Int = 12): List<Track> {
        val bounded = limit.coerceIn(1, 100)
        if (credential != null) {
            val fields = mapOf(
                "type" to JsonPrimitive("recommend"),
                "limit" to JsonPrimitive(bounded),
                "areaId" to JsonPrimitive(0),
            )
            tryPersonalizedNewSongs(fields, credential, useWeapi = true)?.takeIf { it.isNotEmpty() }?.let {
                return it.take(bounded)
            }
            tryPersonalizedNewSongs(fields, credential, useWeapi = false)?.takeIf { it.isNotEmpty() }?.let {
                return it.take(bounded)
            }
        }
        val response = client.eapiRaw(
            path = "/api/v1/discovery/new/songs",
            fields = mapOf("areaId" to JsonPrimitive(0), "total" to JsonPrimitive(true)),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        return parseHomeTrackBatch(response.arr("data") ?: throw DomainError.InvalidResponse()).take(bounded)
    }

    suspend fun homeCharts(credential: AuthCredential?): HomeBlock {
        val response = client.eapiRaw("/api/toplist", emptyMap(), credential, EapiProfile.ACCOUNT, retryTls = true)
        val list = response.arr("list") ?: throw DomainError.InvalidResponse()
        val seen = mutableSetOf<Long>()
        val resources = list.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj.long("id")?.takeIf { it > 0L } ?: return@mapNotNull null
            val name = obj.str("name")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            typedHomeResource("list", id, name, "", obj.str("coverImgUrl"))
        }
        return singleCreativeBlock("NEOMUSIC_CHARTS", "排行榜", resources)
    }

    suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock? = null): HomeBlock {
        val response = client.eapiRaw(
            path = "/api/sub/artist/new/works/song/list",
            fields = mapOf("limit" to JsonPrimitive(20), "startTimestamp" to JsonPrimitive(clockMillis())),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val rawWorks = response.obj("data")?.arr("newWorks") ?: throw DomainError.InvalidResponse()
        val block = parseFollowedWorksBlock(rawWorks)
        val covers = mutableMapOf<Long, String>()
        cached?.resources.orEmpty().forEach { res ->
            val id = res.numericId
            val url = res.artworkUrl
            if (id != null && url != null) covers[id] = url
        }
        val missingAlbumIds = mutableListOf<Long>()
        val seenAlbums = mutableSetOf<Long>()
        val missingSongIds = mutableListOf<Long>()
        val seenSongs = mutableSetOf<Long>()
        for (res in block.resources) {
            if (res.artworkUrl != null) continue
            val track = res.track
            if (track != null && track.id > 0L) {
                if (seenSongs.add(track.id)) missingSongIds.add(track.id)
            } else if (res.resourceType == "album") {
                val id = res.numericId
                if (id != null && covers[id] == null && seenAlbums.add(id)) missingAlbumIds.add(id)
            }
        }
        if (missingAlbumIds.isNotEmpty()) {
            val semaphore = Semaphore(5)
            val fetched = coroutineScope {
                missingAlbumIds.map { id ->
                    async {
                        semaphore.withPermit {
                            currentCoroutineContext().ensureActive()
                            try {
                                id to artistClient.albumDetail(id, credential).album.artworkUrl
                            } catch (e: DomainError) {
                                currentCoroutineContext().ensureActive()
                                if (e is DomainError.AuthenticationRequired) onAuthenticationRequired?.invoke()
                                id to null
                            }
                        }
                    }
                }.awaitAll()
            }
            fetched.forEach { (id, url) -> if (url != null) covers[id] = url }
        }
        val fetchedSongs = mutableMapOf<Long, Track>()
        if (missingSongIds.isNotEmpty()) {
            try {
                client.fetchSongsByIds(missingSongIds, credential).forEach { fetchedSongs[it.id] = it }
            } catch (_: DomainError) {
                currentCoroutineContext().ensureActive()
            }
        }
        currentCoroutineContext().ensureActive()
        val resources = block.resources.map { res ->
            val track = res.track
            if (track != null) {
                fetchedSongs[track.id]?.let { HomeResource("song", it.id.toString(), null, it) } ?: res
            } else {
                val id = res.numericId ?: 0L
                typedHomeResource(
                    res.resourceType ?: "album",
                    id,
                    res.uiElement?.mainTitle?.title.orEmpty(),
                    res.uiElement?.subTitle?.title.orEmpty(),
                    res.artworkUrl ?: covers[id],
                )
            }
        }
        return singleCreativeBlock(block.blockCode, "你关注的艺人新动向", resources)
    }

    private suspend fun tryPersonalizedNewSongs(
        fields: Map<String, JsonElement>,
        credential: AuthCredential,
        useWeapi: Boolean,
    ): List<Track>? = try {
        val response = if (useWeapi) {
            client.weapiRaw("/api/personalized/newsong", fields, credential, retryEmptyResponse = true, retryTls = true)
        } else {
            client.eapiRaw("/api/personalized/newsong", fields, credential, EapiProfile.ACCOUNT, retryTls = true)
        }
        val entries = response.arr("result") ?: return emptyList()
        parseHomeTrackBatch(JsonArray(entries.mapNotNull { (it as? JsonObject)?.obj("song") }))
    } catch (_: DomainError) {
        currentCoroutineContext().ensureActive()
        null
    }

    private fun parseFollowedWorksBlock(rawWorks: JsonArray): HomeBlock {
        val seen = mutableSetOf<String>()
        val resources = rawWorks.mapNotNull { elem ->
            val work = elem as? JsonObject ?: return@mapNotNull null
            val blockType = work.str("blockType") ?: return@mapNotNull null
            if (blockType != "album" && blockType != "song") return@mapNotNull null
            val titleObj = work.obj("blockTitle") ?: return@mapNotNull null
            val name = titleObj.str("resourceName")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val artistName = titleObj.str("artistName") ?: return@mapNotNull null
            val picUrl = titleObj.str("resourcePicUrl")
            val resourceId = titleObj.long("resourceId") ?: return@mapNotNull null
            val albumId = work.long("albumId")
            when {
                albumId != null && albumId > 0L -> if (seen.add("album:$albumId")) {
                    typedHomeResource("album", albumId, name, artistName, picUrl)
                } else null
                blockType == "album" && resourceId > 0L -> if (seen.add("album:$resourceId")) {
                    typedHomeResource("album", resourceId, name, artistName, picUrl)
                } else null
                blockType == "song" && resourceId > 0L -> if (seen.add("song:$resourceId")) {
                    HomeResource(
                        "song",
                        resourceId.toString(),
                        null,
                        Track(resourceId, name, artistName, "", NeteaseUrlNormalizer.httpsUrl(picUrl), 0.0),
                    )
                } else null
                else -> null
            }
        }
        return singleCreativeBlock("NEOMUSIC_FOLLOWED_RELEASES", "你关注的艺人新动向", resources)
    }

    private fun parseHomeTrackBatch(array: JsonArray): List<Track> {
        val seen = mutableSetOf<Long>()
        return array.mapNotNull { (it as? JsonObject)?.let(NeteaseSongPayloadParser::parseHomeTrack) }
            .filter { it.id > 0L && it.title.isNotEmpty() && seen.add(it.id) }
    }

    private fun typedHomeResource(type: String, id: Long, title: String, artist: String, image: String?): HomeResource =
        HomeResource(
            resourceType = type,
            resourceId = id.toString(),
            uiElement = HomeElement(HomeTextTitle(title), HomeTextTitle(artist), HomeImage(NeteaseUrlNormalizer.httpsUrl(image))),
            track = null,
        )

    private fun singleCreativeBlock(code: String, title: String, resources: List<HomeResource>): HomeBlock =
        HomeBlock(code, HomeElement(subTitle = HomeTextTitle(title)), listOf(HomeCreative(code, null, null, resources)))
}
