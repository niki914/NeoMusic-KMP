package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PlaylistChange
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.domain.model.TrackChange
import com.niki914.neomusic.protocol.crypto.EapiCodec
import com.niki914.neomusic.protocol.transport.TEST_CRED
import com.niki914.neomusic.protocol.transport.TEST_NOW
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeteaseLibraryAndWritesTest {
    private fun bodyText(req: HttpRequestData): String = when (val content = req.body) {
        is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
        else -> ""
    }

    private fun decodeEapi(req: HttpRequestData): Pair<String, JsonObject> {
        val raw = bodyText(req)
        assertTrue(raw.startsWith("params="))
        val parts = EapiCodec.decryptPayload(raw.removePrefix("params=")).split(EapiCodec.DELIMITER)
        assertEquals(3, parts.size)
        return parts[0] to Json.parseToJsonElement(parts[1]).jsonObject
    }

    @Test
    fun playlistsPaginateAndRefineFavoritesAndSubscribed() = runTest {
        val requests = mutableListOf<JsonObject>()
        val client = makeTestHttpClient { req ->
            val (_, payload) = decodeEapi(req)
            requests.add(payload)
            if (payload["offset"]!!.jsonPrimitive.int == 0) {
                respond(
                    """
                    {
                      "code": 200,
                      "more": true,
                      "playlist": [
                        {"id": 1, "name": "我喜欢的音乐", "creator": {"userId": 10, "nickname": "Me"}, "trackCount": 5, "specialType": 5, "subscribed": false},
                        {"id": 2, "name": "他人喜欢", "creator": {"userId": 20, "nickname": "Other"}, "trackCount": 8, "specialType": 5, "subscribed": true},
                        {"id": 3, "name": "收藏歌单", "creator": {"userId": 20, "nickname": "Other"}, "trackCount": 9, "specialType": 0, "subscribed": true}
                      ]
                    }
                    """.trimIndent(),
                )
            } else {
                respond(
                    """
                    {
                      "code": 200,
                      "more": false,
                      "playlist": [
                        {"id": 4, "name": "自建歌单", "creator": {"userId": 10, "nickname": "Me"}, "trackCount": 2, "specialType": 0, "subscribed": true}
                      ]
                    }
                    """.trimIndent(),
                )
            }
        }
        val list = NeteaseLibraryClient(client).playlists(userId = 10L, credential = TEST_CRED)
        assertEquals(listOf(0, 200), requests.map { it["offset"]!!.jsonPrimitive.int })
        assertEquals(listOf(1L, 2L, 3L, 4L), list.map { it.id })
        assertTrue(list[0].isFavorites && list[0].isSubscribed == false)
        assertTrue(!list[1].isFavorites && list[1].isSubscribed == false)
        assertTrue(!list[2].isFavorites && list[2].isSubscribed == true)
        assertTrue(!list[3].isFavorites && list[3].isSubscribed == false)
    }

    @Test
    fun likedIdsAndHomeRecommendationsWithGuestAndSignedInFallback() = runTest {
        val paths = mutableListOf<String>()
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            when {
                req.url.encodedPath == "/eapi/song/like/get" ->
                    respond("""{"code":200,"ids":[10,20,10]}""")
                req.url.encodedPath == "/eapi/personalized/playlist" ->
                    respond("""{"code":200,"result":[{"id":1,"name":"Guest A","picUrl":"http://p1.music.126.net/a.jpg","trackCount":3},{"id":1,"name":"Dup"}]}""")
                req.url.encodedPath == "/eapi/v1/discovery/recommend/resource" ->
                    respond("""{"code":200}""")
                req.url.encodedPath == "/weapi/v1/discovery/recommend/resource" ->
                    respond("""{"code":200,"recommend":[{"id":2,"name":"User B","creator":{"userId":5,"nickname":"DJ"},"trackCount":10}]}""")
                else -> respond("""{"code":404}""", HttpStatusCode.NotFound)
            }
        }
        val library = NeteaseLibraryClient(client)
        assertEquals(setOf(10L, 20L), library.likedIds(10L, TEST_CRED))
        val guest = library.homeRecommendations(credential = null)
        assertEquals(listOf(1L), guest.map { it.id })
        assertEquals("https://p1.music.126.net/a.jpg", guest.first().artworkUrl)
        val signedIn = library.homeRecommendations(credential = TEST_CRED)
        assertEquals(listOf(2L), signedIn.map { it.id })
        assertEquals("DJ", signedIn.first().creator)
        assertTrue(paths.contains("/eapi/v1/discovery/recommend/resource"))
        assertTrue(paths.contains("/weapi/v1/discovery/recommend/resource"))
    }

    @Test
    fun dailyStyleDailyConfigsAndSaveTag() = runTest {
        var savedTagsPayload: String? = null
        val client = makeTestHttpClient { req ->
            when (req.url.encodedPath) {
                "/eapi/v3/discovery/recommend/songs" -> respond("""{"code":200}""")
                "/weapi/v3/discovery/recommend/songs" -> respond(
                    """
                    {
                      "code": 200,
                      "data": {
                        "dailySongs": [
                          {"id": 11, "name": "Daily", "ar": [{"id": 1, "name": "A"}], "al": {"id": 2, "name": "B"}, "dt": 180000},
                          {"id": 11, "name": "Daily Dup", "ar": [], "al": {}, "dt": 180000}
                        ],
                        "privileges": [{"id": 11, "st": -100, "cs": false}]
                      }
                    }
                    """.trimIndent(),
                )
                "/eapi/homepage/category/daily/song/list" -> respond(
                    """
                    {
                      "code": 200,
                      "data": {
                        "dailySongs": [
                          {"id": 0, "name": "Invalid"},
                          {"id": 21, "name": "Style Song", "artists": [{"id": 2, "name": "S"}], "album": {"id": 3, "name": "Al"}, "duration": 120000}
                        ],
                        "recommendReasons": [{"tagVOList": [{"tagId": 999, "tagName": "SkipMe"}]}],
                        "tags": [{"tagList": [{"tagId": 5, "tagName": "J-Pop"}]}]
                      }
                    }
                    """.trimIndent(),
                )
                "/eapi/homepage/daily/song/config/get" -> respond(
                    """
                    {
                      "code": 200,
                      "data": {
                        "groups": [
                          {"name": "流派", "children": [{"tagId": "12", "tagName": "摇滚"}]},
                          {"tagVOList": [{"tagId": 13, "tagName": "电子"}]}
                        ]
                      }
                    }
                    """.trimIndent(),
                )
                "/eapi/homepage/daily/song/tag/save" -> {
                    savedTagsPayload = decodeEapi(req).second["tags"]!!.jsonPrimitive.content
                    respond("""{"code":200}""")
                }
                else -> respond("""{"code":404}""", HttpStatusCode.NotFound)
            }
        }
        val library = NeteaseLibraryClient(client)
        val daily = library.dailyRecommendations(TEST_CRED)
        assertEquals(listOf(11L), daily.map { it.id })
        assertTrue(daily.first().unavailable)
        val (tags, tracks) = library.styleDailyRecommendations(TEST_CRED)
        assertEquals(listOf(21L), tracks.map { it.id })
        assertEquals(listOf("J-Pop"), tags.map { it.tagName })
        assertEquals(1000L, tags.first().categoryId)
        val configs = library.styleDailyConfigs(TEST_CRED)
        assertEquals(listOf("流派", "曲风"), configs.map { it.categoryName })
        assertEquals(listOf(12L), configs[0].tags.map { it.tagId })
        assertEquals(listOf(13L), configs[1].tags.map { it.tagId })
        library.saveStyleDailyTag(1000L, listOf(12L, 13L), TEST_CRED)
        assertEquals("""{"tagIds":[12,13],"categoryId":1000}""", savedTagsPayload)
    }

    @Test
    fun playlistRenamePreservesCachedSongsWhenPostWriteDetailFails() = runTest {
        val initialDetail = """
            {"code":200,"playlist":{"id":901,"name":"旧歌单","creator":{"userId":1,"nickname":"Tester"},
            "trackCount":2,"specialType":0,"privacy":0,"subscribed":false,
            "trackIds":[{"id":101,"at":1700000000000},{"id":102,"at":1700000001000}],
            "tracks":[
              {"id":101,"name":"Song A","ar":[{"id":1,"name":"Artist A"}],"al":{"id":10,"name":"Album A"},"dt":180000},
              {"id":102,"name":"Song B","ar":[{"id":2,"name":"Artist B"}],"al":{"id":20,"name":"Album B"},"dt":200000}
            ]}}
        """.trimIndent()
        val beforeDetail = """
            {"code":200,"playlist":{"id":901,"name":"旧歌单","creator":{"userId":1,"nickname":"Tester"},
            "trackCount":2,"specialType":0,"privacy":0,"subscribed":false,
            "trackIds":[{"id":101,"at":1700000000000},{"id":102,"at":1700000001000}],"tracks":[]}}
        """.trimIndent()
        val replies = ArrayDeque(listOf(initialDetail, beforeDetail, """{"code":200}""", """{"code":500}"""))
        val client = makeTestHttpClient { respond(replies.removeFirst()) }
        val library = NeteaseLibraryClient(client)
        val writer = NeteasePlaylistWriteGateway(client, library, clockMillis = { TEST_NOW })
        val cached = library.playlistDetail(901L, TEST_CRED)
        assertEquals(listOf(101L, 102L), cached.tracks.map { it.id })

        val updated = writer.writePlaylist(
            change = PlaylistChange.Name("新歌单"),
            id = 901L,
            ownerId = 1L,
            credential = TEST_CRED,
            cachedDetail = cached,
        )
        assertEquals("新歌单", updated?.playlist?.title)
        assertEquals(listOf(101L, 102L), updated?.tracks?.map { it.id })
        assertEquals(2, updated?.loadedTrackCount)
    }

    @Test
    fun playlistPrependResolvesAddedSongAndHandlesUnresolvedCountOnStaleDetail() = runTest {
        val initialDetail = """
            {"code":200,"playlist":{"id":902,"name":"测试歌单","creator":{"userId":1,"nickname":"Tester"},
            "trackCount":2,"specialType":0,"privacy":0,"subscribed":false,
            "trackIds":[{"id":101,"at":1700000000000},{"id":102,"at":1700000001000}],
            "tracks":[
              {"id":101,"name":"Song A","ar":[{"id":1,"name":"Artist A"}],"al":{"id":10,"name":"Album A"},"dt":180000},
              {"id":102,"name":"Song B","ar":[{"id":2,"name":"Artist B"}],"al":{"id":20,"name":"Album B"},"dt":200000}
            ]}}
        """.trimIndent()
        val staleBefore = """
            {"code":200,"playlist":{"id":902,"name":"测试歌单","creator":{"userId":1,"nickname":"Tester"},
            "trackCount":2,"specialType":0,"privacy":0,"subscribed":false,
            "trackIds":[{"id":101,"at":1700000000000},{"id":102,"at":1700000001000}],"tracks":[]}}
        """.trimIndent()
        val addedSong = """
            {"code":200,"songs":[{"id":103,"name":"Song C","ar":[{"id":3,"name":"Artist C"}],"al":{"id":30,"name":"Album C"},"dt":210000}]}
        """.trimIndent()

        val resolvedReplies = ArrayDeque(listOf(initialDetail, staleBefore, """{"code":200}""", initialDetail, addedSong))
        val client1 = makeTestHttpClient { respond(resolvedReplies.removeFirst()) }
        val lib1 = NeteaseLibraryClient(client1)
        val writer1 = NeteasePlaylistWriteGateway(client1, lib1, clockMillis = { TEST_NOW })
        val cached1 = lib1.playlistDetail(902L, TEST_CRED)
        val res1 = writer1.writePlaylist(PlaylistChange.Tracks(TrackChange.Prepend(listOf(103L))), 902L, 1L, TEST_CRED, cached1)
        assertEquals(listOf(103L, 101L, 102L), res1?.orderedTrackIds)
        assertEquals(listOf(103L, 101L, 102L), res1?.tracks?.map { it.id })
        assertEquals(3, res1?.loadedTrackCount)
        assertTrue(res1?.isComplete == true)

        val emptyReplies = ArrayDeque(listOf(initialDetail, staleBefore, """{"code":200}""", initialDetail, """{"code":200}"""))
        val client2 = makeTestHttpClient { respond(emptyReplies.removeFirst()) }
        val lib2 = NeteaseLibraryClient(client2)
        val writer2 = NeteasePlaylistWriteGateway(client2, lib2, clockMillis = { TEST_NOW })
        val cached2 = lib2.playlistDetail(902L, TEST_CRED)
        val res2 = writer2.writePlaylist(PlaylistChange.Tracks(TrackChange.Prepend(listOf(104L))), 902L, 1L, TEST_CRED, cached2)
        assertEquals(listOf(104L, 101L, 102L), res2?.orderedTrackIds)
        assertEquals(listOf(101L, 102L), res2?.tracks?.map { it.id })
        assertEquals(2, res2?.loadedTrackCount)
        assertEquals(false, res2?.isComplete)
    }

    @Test
    fun coverUploadPartialTrackWriteDeleteAndSubscriptionEndpoints() = runTest {
        val beforeJson = """
            {"code":200,"playlist":{"id":903,"name":"Mine","creator":{"userId":1,"nickname":"Me"},
            "trackCount":2,"specialType":0,"privacy":0,"subscribed":false,
            "trackIds":[{"id":1,"at":1},{"id":2,"at":2}],"tracks":[]}}
        """.trimIndent()
        var nosUrl = ""
        var nosToken: String? = null
        var nosContentType: String? = null
        val paths = mutableListOf<String>()
        var failNos = false
        var failAdd = false
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            when {
                req.url.encodedPath == "/eapi/v6/playlist/detail" -> respond(beforeJson)
                req.url.encodedPath == "/weapi/nos/token/alloc" ->
                    respond("""{"code":200,"result":{"objectKey":"dir/a b.jpg","token":"tok-1","docIdStr":"555"}}""")
                req.url.host == "nosup-hz1.127.net" -> {
                    nosUrl = req.url.toString()
                    nosToken = req.headers["x-nos-token"]
                    nosContentType = req.body.contentType?.toString()
                    if (failNos) respond("bad", HttpStatusCode.Forbidden) else respond("""{"code":200}""")
                }
                req.url.encodedPath == "/weapi/playlist/manipulate/tracks" && failAdd -> {
                    val count = paths.count { it == "/weapi/playlist/manipulate/tracks" }
                    respond(if (count == 1) """{"code":200}""" else """{"code":500}""")
                }
                req.url.encodedPath == "/eapi/radio/like" -> {
                    val payload = decodeEapi(req).second
                    assertEquals("itembased", payload["alg"]!!.jsonPrimitive.content)
                    assertEquals(42L, payload["trackId"]!!.jsonPrimitive.long)
                    assertEquals(true, payload["like"]!!.jsonPrimitive.boolean)
                    assertEquals("3", payload["time"]!!.jsonPrimitive.content)
                    respond("""{"code":200}""")
                }
                else -> respond("""{"code":200}""")
            }
        }
        val writer = NeteasePlaylistWriteGateway(client, clockMillis = { TEST_NOW })
        val covered = writer.writePlaylist(PlaylistChange.Cover(byteArrayOf(1, 2, 3)), 903L, 1L, TEST_CRED)
        assertEquals(555L, covered?.playlist?.coverId)
        assertEquals("https://nosup-hz1.127.net/yyimgs/dir/a%20b.jpg?offset=0&complete=true&version=1.0", nosUrl)
        assertEquals("tok-1", nosToken)
        assertEquals("image/jpeg", nosContentType)

        failNos = true
        assertFailsWith<DomainError.InvalidResponse> {
            writer.writePlaylist(PlaylistChange.Cover(byteArrayOf(1)), 903L, 1L, TEST_CRED)
        }
        failNos = false

        paths.clear()
        failAdd = true
        val partial = assertFailsWith<DomainError.PartialTrackWrite> {
            writer.writePlaylist(PlaylistChange.Tracks(TrackChange.Edit(listOf(1L, 2L), listOf(3L, 2L))), 903L, 1L, TEST_CRED)
        }
        assertEquals(listOf(1L, 2L), partial.originalTrackIds)
        assertEquals(listOf(2L), partial.intermediateTrackIds)
        assertEquals(listOf(3L, 2L), partial.targetTrackIds)
        failAdd = false

        assertNull(writer.writePlaylist(PlaylistChange.Delete, 903L, 1L, TEST_CRED))
        assertFailsWith<PlaylistWriteFailure.Message> {
            writer.writePlaylist(PlaylistChange.Name("Blocked"), 903L, ownerId = 99L, credential = TEST_CRED)
        }

        paths.clear()
        writer.setLiked(42L, true, TEST_CRED)
        writer.setLikedInPlaylist(903L, 42L, false, TEST_CRED)
        writer.setPlaylistSubscribed(903L, true, TEST_CRED)
        writer.setPlaylistSubscribed(903L, false, TEST_CRED)
        writer.setArtistSubscribed(7L, true, TEST_CRED)
        writer.setArtistSubscribed(7L, false, TEST_CRED)
        writer.setAlbumSubscribed(8L, true, TEST_CRED)
        writer.setAlbumSubscribed(8L, false, TEST_CRED)
        assertEquals(
            listOf(
                "/eapi/radio/like",
                "/weapi/playlist/manipulate/tracks",
                "/weapi/playlist/subscribe",
                "/weapi/playlist/unsubscribe",
                "/weapi/artist/sub",
                "/weapi/artist/unsub",
                "/weapi/album/sub",
                "/weapi/album/unsub",
            ),
            paths,
        )
        assertFalse(paths.contains("/weapi/playlist/update/name"))
    }
}
