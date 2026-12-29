package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeActionError
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.protocol.crypto.SortedJson
import com.niki914.neomusic.protocol.parser.AsiaShanghaiDate
import com.niki914.neomusic.protocol.parser.NeteaseRecommendPageParser
import com.niki914.neomusic.protocol.parser.NeteaseSongPayloadParser
import com.niki914.neomusic.protocol.parser.arr
import com.niki914.neomusic.protocol.parser.bool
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class NeteaseHomeFeedClient(
    private val client: NeteaseHttpClient,
    private val artistClient: NeteaseArtistClient,
    onAuthenticationRequired: (suspend () -> Unit)? = null,
    private val clockMillis: () -> Long = ::currentTimeMillis,
) {
    private val supplemental = NeteaseHomeSupplementalClient(client, artistClient, onAuthenticationRequired, clockMillis)

    suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean = false, cursor: String? = null): HomeFeed {
        val fields = linkedMapOf<String, JsonElement>("refresh" to JsonPrimitive(refresh))
        if (!cursor.isNullOrEmpty()) fields["cursor"] = JsonPrimitive(cursor)
        val response = client.eapiRaw(
            path = "/api/homepage/block/page",
            fields = fields,
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val data = response.obj("data") ?: throw DomainError.InvalidResponse()
        return parseLegacyHomeFeed(data)
    }

    suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean = false): HomeFeed {
        var allHeroCards = emptyList<HomeHeroCard>()
        val allBlocks = mutableListOf<HomeBlock>()
        val loadedPositions = mutableListOf<String>()
        var cursor = "0"
        val seenCursors = mutableSetOf<String>()
        var blockCodeOrderList: String? = null
        var algDemoteOrder = SortedJson.encodeToString(
            JsonArray(NeteaseRecommendPageParser.DEFAULT_FALLBACK_ORDER.map(::JsonPrimitive)),
        )
        var callbackParameters = ""

        for (pageIndex in 1..6) {
            currentCoroutineContext().ensureActive()
            val fields = recommendPageFields(
                pageIndex = pageIndex,
                refresh = refresh,
                cursor = cursor,
                loadedPositions = loadedPositions,
                blockCodeOrderList = blockCodeOrderList,
                algDemoteOrder = if (pageIndex == 1) algDemoteOrder else null,
                callbackParameters = callbackParameters,
                nowMs = clockMillis(),
            )
            try {
                val raw = client.eapiRaw(
                    path = "/api/link/page/rcmd/resource/show",
                    fields = fields,
                    credential = credential,
                    profile = EapiProfile.RECOMMEND,
                    retryTls = true,
                )
                currentCoroutineContext().ensureActive()
                val parsed = NeteaseRecommendPageParser.parsePage(raw)
                if (allHeroCards.isEmpty()) allHeroCards = parsed.heroCards
                for (block in parsed.blocks) {
                    if (allBlocks.none { it.contentIdentity == block.contentIdentity }) allBlocks.add(block)
                }
                for (pos in parsed.rawPositionCodes) {
                    if (pos !in loadedPositions) loadedPositions.add(pos)
                }
                parsed.algDemoteBlockCodeOrderList?.takeIf { it.isNotEmpty() }?.let { algDemoteOrder = it }
                val nextCursor = parsed.nextCursor
                if (!parsed.hasMore || nextCursor.isNullOrEmpty() || nextCursor == cursor || !seenCursors.add(nextCursor)) {
                    break
                }
                cursor = nextCursor
                blockCodeOrderList = parsed.blockCodeOrderList
                callbackParameters = parsed.callbackParameters.orEmpty()
            } catch (e: DomainError) {
                currentCoroutineContext().ensureActive()
                if (e is DomainError.AuthenticationRequired) throw e
                if (pageIndex > 1 && (allHeroCards.isNotEmpty() || allBlocks.isNotEmpty())) break
                throw e
            }
        }

        val enrichedBlocks = enrichRecommendBlocks(allBlocks, credential)
        return HomeFeed(blocks = enrichedBlocks, hasMore = false, cursor = null, heroCards = allHeroCards)
    }

    suspend fun similarArtistStationTracks(
        artistIds: List<Long>,
        credential: AuthCredential?,
        limit: Int = 20,
    ): List<Track> = coroutineScope {
        val seenArtistIds = mutableSetOf<Long>()
        val uniqueSeedIds = artistIds.filter { it > 0L && seenArtistIds.add(it) }
        if (uniqueSeedIds.isEmpty()) throw HomeActionError.EmptySongs

        val boundedLimit = maxOf(1, limit)
        val primaryIds = uniqueSeedIds.take(3)
        val relatedSeedIds = primaryIds.take(2)

        val seedTracksDeferred = async { fetchHotSongsByArtist(primaryIds, credential) }
        val relatedDeferred = async { fetchSimilarArtistsByArtist(relatedSeedIds, credential) }
        val seedTracksByArtist = seedTracksDeferred.await()
        val relatedBySeed = relatedDeferred.await()
        currentCoroutineContext().ensureActive()

        var anySucceeded = false
        var firstError: DomainError? = null
        val orderedBuckets = mutableListOf<List<Track>>()

        for (id in primaryIds) {
            val outcome = seedTracksByArtist[id] ?: continue
            if (outcome.error != null) {
                if (outcome.error is DomainError.AuthenticationRequired) throw outcome.error
                if (firstError == null) firstError = outcome.error
            } else {
                anySucceeded = true
                if (outcome.value.isNotEmpty()) orderedBuckets.add(outcome.value)
            }
        }

        val relatedLists = mutableListOf<List<Long>>()
        for (id in relatedSeedIds) {
            val outcome = relatedBySeed[id] ?: continue
            if (outcome.error != null) {
                if (outcome.error is DomainError.AuthenticationRequired) throw outcome.error
                if (firstError == null) firstError = outcome.error
            } else {
                anySucceeded = true
                relatedLists.add(outcome.value.map { it.id })
            }
        }

        val maxRelatedArtists = maxOf(2, 5 - primaryIds.size)
        val extraIds = interleaveArtistIds(relatedLists, seenArtistIds).take(maxRelatedArtists)
        if (extraIds.isNotEmpty()) {
            val extraTracks = fetchHotSongsByArtist(extraIds, credential)
            currentCoroutineContext().ensureActive()
            for (id in extraIds) {
                val outcome = extraTracks[id] ?: continue
                if (outcome.error != null) {
                    if (outcome.error is DomainError.AuthenticationRequired) throw outcome.error
                    if (firstError == null) firstError = outcome.error
                } else {
                    anySucceeded = true
                    if (outcome.value.isNotEmpty()) orderedBuckets.add(outcome.value)
                }
            }
        }

        val station = interleaveTracks(orderedBuckets, boundedLimit)
        if (station.isNotEmpty()) return@coroutineScope station
        if (!anySucceeded && firstError != null) throw firstError
        throw HomeActionError.EmptySongs
    }

    suspend fun intelligenceModeTracks(playlistId: Long, seedTrackId: Long, credential: AuthCredential): List<Track> =
        supplemental.intelligenceModeTracks(playlistId, seedTrackId, credential)

    suspend fun personalFm(credential: AuthCredential, mode: String = "EXPLORE", limit: Int = 30): List<Track> =
        supplemental.personalFm(credential, mode, limit)

    suspend fun similarRoamingFm(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        credential: AuthCredential,
        limit: Int = 9,
    ): List<Track> = supplemental.similarRoamingFm(sourceType, sourceIds, credential, limit)

    suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int = 50): List<Track> =
        supplemental.similarTracks(id, credential, limit)

    suspend fun newTracks(credential: AuthCredential?, limit: Int = 12): List<Track> =
        supplemental.newTracks(credential, limit)

    suspend fun homeCharts(credential: AuthCredential?): HomeBlock = supplemental.homeCharts(credential)

    suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock? = null): HomeBlock =
        supplemental.followedArtistReleases(credential, cached)

    private data class FetchOutcome<T>(val value: T, val error: DomainError? = null)

    private suspend fun fetchHotSongsByArtist(ids: List<Long>, credential: AuthCredential?): Map<Long, FetchOutcome<List<Track>>> =
        coroutineScope {
            ids.map { id ->
                async {
                    try {
                        val valid = artistClient.artistDetail(id, credential).tracks.filter { it.id > 0L && !it.unavailable }
                        id to FetchOutcome(valid)
                    } catch (e: DomainError) {
                        currentCoroutineContext().ensureActive()
                        id to FetchOutcome(emptyList(), e)
                    }
                }
            }.awaitAll().toMap()
        }

    private suspend fun fetchSimilarArtistsByArtist(ids: List<Long>, credential: AuthCredential?): Map<Long, FetchOutcome<List<ArtistRef>>> =
        coroutineScope {
            ids.map { id ->
                async {
                    try {
                        id to FetchOutcome(artistClient.similarArtists(id, credential))
                    } catch (e: DomainError) {
                        currentCoroutineContext().ensureActive()
                        id to FetchOutcome(emptyList(), e)
                    }
                }
            }.awaitAll().toMap()
        }

    private suspend fun enrichRecommendBlocks(blocks: List<HomeBlock>, credential: AuthCredential?): List<HomeBlock> {
        val seenSongIds = mutableSetOf<Long>()
        val songIds = blocks.flatMap { block ->
            block.resources.mapNotNull { res ->
                res.track?.id ?: if (res.resourceType?.lowercase() == "similarsong") {
                    res.resolvedSeedTrackIds.firstOrNull()
                } else {
                    null
                }
            }
        }.filter { it > 0L && seenSongIds.add(it) }
        val enriched = mutableListOf<Track>()
        for (offset in songIds.indices step 100) {
            currentCoroutineContext().ensureActive()
            val batch = songIds.subList(offset, minOf(offset + 100, songIds.size))
            try {
                enriched.addAll(client.fetchSongsByIds(batch, credential))
            } catch (_: DomainError) {
                currentCoroutineContext().ensureActive()
            }
        }
        currentCoroutineContext().ensureActive()
        if (enriched.isEmpty()) return blocks
        val lookup = LinkedHashMap<Long, Track>()
        for (track in enriched) {
            if (!lookup.containsKey(track.id)) lookup[track.id] = track
        }
        return NeteaseRecommendPageParser.enrichSongs(blocks, lookup)
    }

    private fun parseLegacyHomeFeed(data: JsonObject): HomeFeed {
        val blocks = data.arr("blocks")?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val code = obj.str("blockCode") ?: return@mapNotNull null
            val creatives = obj.arr("creatives")?.mapNotNull { cElem ->
                val cObj = cElem as? JsonObject ?: return@mapNotNull null
                val resources = cObj.arr("resources")?.mapNotNull { rElem ->
                    val rObj = rElem as? JsonObject ?: return@mapNotNull null
                    val ext = rObj.obj("resourceExtInfo")
                    val track = (rObj.obj("song") ?: ext?.obj("songData") ?: ext?.obj("song"))
                        ?.let(NeteaseSongPayloadParser::parseHomeTrack)
                    HomeResource(
                        resourceType = rObj.str("resourceType"),
                        resourceId = rObj.str("resourceId") ?: rObj.long("resourceId")?.toString(),
                        uiElement = parseElement(rObj.obj("uiElement")),
                        track = track,
                    )
                }
                HomeCreative(cObj.str("creativeId"), cObj.str("creativeType"), parseElement(cObj.obj("uiElement")), resources)
            }
            HomeBlock(code, parseElement(obj.obj("uiElement")), creatives)
        }.orEmpty()
        return HomeFeed(blocks = blocks, hasMore = data.bool("hasMore"), cursor = data.str("cursor"))
    }

    private fun parseElement(obj: JsonObject?): HomeElement? {
        if (obj == null) return null
        return HomeElement(
            mainTitle = obj.obj("mainTitle")?.let { HomeTextTitle(it.str("title")) },
            subTitle = obj.obj("subTitle")?.let { HomeTextTitle(it.str("title")) },
            image = obj.obj("image")?.let { HomeImage(it.str("imageUrl")) },
        )
    }

    internal companion object {
        fun interleaveArtistIds(lists: List<List<Long>>, excluding: Set<Long> = emptySet()): List<Long> {
            val seen = excluding.toMutableSet()
            val result = mutableListOf<Long>()
            val cursors = IntArray(lists.size)
            var progressed = true
            while (progressed) {
                progressed = false
                for (i in lists.indices) {
                    val list = lists[i]
                    while (cursors[i] < list.size) {
                        val id = list[cursors[i]++]
                        if (id > 0L && seen.add(id)) {
                            result.add(id)
                            progressed = true
                            break
                        }
                    }
                }
            }
            return result
        }

        private fun interleaveTracks(buckets: List<List<Track>>, limit: Int): List<Track> {
            val station = mutableListOf<Track>()
            val seen = mutableSetOf<Long>()
            val cursors = IntArray(buckets.size)
            var progressed = true
            while (progressed && station.size < limit) {
                progressed = false
                for (i in buckets.indices) {
                    val bucket = buckets[i]
                    while (cursors[i] < bucket.size) {
                        val track = bucket[cursors[i]++]
                        if (track.id > 0L && !track.unavailable && seen.add(track.id)) {
                            station.add(track)
                            progressed = true
                            break
                        }
                    }
                    if (station.size >= limit) break
                }
            }
            return station
        }

        private fun recommendPageFields(
            pageIndex: Int,
            refresh: Boolean,
            cursor: String,
            loadedPositions: List<String>,
            blockCodeOrderList: String?,
            algDemoteOrder: String?,
            callbackParameters: String,
            nowMs: Long,
        ): Map<String, JsonElement> {
            val isFirst = pageIndex == 1
            val refreshAction = if (isFirst) if (refresh) "pull" else "init" else "loadMore"
            val extObj = buildJsonObject {
                put("clientMobileSize", """{"width":720,"length":1475}""")
                put("currentExploreHomeType", "main")
                put("firstRequestPerLaunch", isFirst && !refresh)
                put("fmName", buildJsonObject { put("fmLongTitle", "私人漫游"); put("fmTitle", "漫游") })
                put("homeFrameworkType", "fastPlay")
                put("homeReqSource", "home")
                put("network", "wifi")
                put("noteHomeType", "note")
                put("refreshAction", refreshAction)
            }
            val adExtObj = buildJsonObject {
                put("homePageType", 1)
                put("sourceFrame", "rcmd")
                put("teenMode", false)
            }
            val fields = linkedMapOf<String, JsonElement>(
                "pageCode" to JsonPrimitive("HOME_RECOMMEND_PAGE"),
                "isFirstScreen" to JsonPrimitive(if (isFirst) "true" else "false"),
                "cursor" to JsonPrimitive(cursor),
                "refresh" to JsonPrimitive("true"),
                "widthDp" to JsonPrimitive("393"),
                "heightDp" to JsonPrimitive("852"),
                "loadedPositionCodes" to JsonPrimitive(
                    if (loadedPositions.isEmpty()) "" else SortedJson.encodeToString(JsonArray(loadedPositions.map(::JsonPrimitive))),
                ),
                "clientCacheBlockCode" to JsonPrimitive("[]"),
                "callbackParameters" to JsonPrimitive(callbackParameters),
                "extJson" to JsonPrimitive(SortedJson.encodeToString(extObj)),
                "pageStyleType" to JsonPrimitive("cutBlock"),
                "adExtJson" to JsonPrimitive(SortedJson.encodeToString(adExtObj)),
                "reqTimeStamp" to JsonPrimitive(nowMs.toString()),
                "clientTime" to JsonPrimitive(AsiaShanghaiDate.formatClientTime(nowMs)),
                "ruleJson" to JsonPrimitive("{}"),
            )
            if (algDemoteOrder != null) fields["algDemoteBlockCodeOrderList"] = JsonPrimitive(algDemoteOrder)
            if (blockCodeOrderList != null) fields["blockCodeOrderList"] = JsonPrimitive(blockCodeOrderList)
            return fields
        }
    }
}
