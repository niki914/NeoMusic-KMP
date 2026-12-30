package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeActionError
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeShelfKind
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.protocol.crypto.EapiCodec
import com.niki914.neomusic.protocol.transport.TEST_CRED
import com.niki914.neomusic.protocol.transport.TEST_NOW
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.content.ByteArrayContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NeteaseHomeFeedClientTest {
    private fun decryptEapiPayload(body: ByteArrayContent): JsonObject {
        val raw = body.bytes().decodeToString().removePrefix("params=")
        val parts = EapiCodec.decryptPayload(raw).split(EapiCodec.DELIMITER)
        return Json.parseToJsonElement(parts[1]).jsonObject
    }

    private fun song(id: Long, title: String, artist: String): Track =
        Track(id, title, artist, "Album", null, 180.0)

    private fun coverResource(type: String, id: Long, title: String, subtitle: String? = null): HomeResource =
        HomeResource(
            type,
            id.toString(),
            HomeElement(HomeTextTitle(title), subtitle?.let(::HomeTextTitle), null),
            null,
        )

    private fun block(code: String, title: String, creatives: List<HomeCreative>): HomeBlock =
        HomeBlock(code, HomeElement(subTitle = HomeTextTitle(title)), creatives)

    @Test
    fun legacyDynamicFeedOrdersSplitsDualReleaseAndFiltersNonMusic() {
        val feed = HomeFeed(
            blocks = listOf(
                block("HOMEPAGE_BANNER", "横幅广告", listOf(HomeCreative("b1", null, null, listOf(coverResource("album", 901, "广告"))))),
                block("HOMEPAGE_BLOCK_OLD_DRAGON_BALL", "入口", emptyList()),
                block("HOMEPAGE_BLOCK_PLAYLIST_RCMD", "推荐歌单", listOf(HomeCreative("p1", null, null, listOf(coverResource("list", 201, "夜晚散步"))))),
                block("HOMEPAGE_BLOCK_STYLE_RCMD", "根据你喜欢的歌曲推荐", listOf(
                    HomeCreative("group-a", null, null, listOf(HomeResource("song", "101", null, song(101, "before light", "keeno")))),
                    HomeCreative("group-b", null, null, listOf(HomeResource("song", "102", null, song(102, "雨女", "TsukiP")))),
                )),
                block("HOMEPAGE_MUSIC_CALENDAR", "音乐日历", listOf(HomeCreative("cal-1", null, null, listOf(coverResource("album", 902, "日历"))))),
                block("HOMEPAGE_BLOCK_MGC_PLAYLIST", "你的雷达歌单", listOf(HomeCreative("r1", null, null, listOf(coverResource("list", 202, "私人雷达"))))),
                block("HOMEPAGE_BLOCK_VIDEO_PLAYLIST", "视频合辑", listOf(HomeCreative("v1", null, null, listOf(coverResource("list", 903, "视频"))))),
                block("HOMEPAGE_VOICELIST_RCMD", "热门播客", listOf(HomeCreative("pod-1", null, null, listOf(coverResource("list", 904, "播客"))))),
                block("HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG", "新歌新碟", listOf(
                    HomeCreative("new-s1", null, null, listOf(HomeResource("song", "107", null, song(107, "夜行新曲", "春猿火")))),
                    HomeCreative("new-a1", null, null, listOf(coverResource("album", 301, "NEW ROMANCER", "RIM"))),
                )),
            ),
            hasMore = false,
            cursor = null,
        )
        val expanded = feed.blocks.flatMap { it.expandedMusicBlocks }
        assertEquals(listOf("推荐歌单", "根据你喜欢的歌曲推荐", "你的雷达歌单", "新歌速递", "新碟上架"), expanded.map { it.title })
        assertEquals(listOf(HomeShelfKind.COVERS, HomeShelfKind.SONGS, HomeShelfKind.COVERS, HomeShelfKind.SONGS, HomeShelfKind.COVERS), expanded.map { it.shelfKind })
    }

    @Test
    fun recommendFeedSendsInitVsPullAndHandlesPageTwoErrors() = runTest {
        val payloads = mutableListOf<JsonObject>()
        val client = makeTestHttpClient { req ->
            if (req.url.encodedPath == "/eapi/link/page/rcmd/resource/show") {
                payloads.add(decryptEapiPayload(req.body as ByteArrayContent))
                respond("""{"code":200,"data":{"hasMore":false,"cursor":"1","blocks":[]}}""")
            } else {
                respond("""{"code":200}""")
            }
        }
        val home = NeteaseHomeFeedClient(client, NeteaseArtistClient(client), clockMillis = { TEST_NOW })
        home.homeRecommendFeed(TEST_CRED, refresh = false)
        home.homeRecommendFeed(TEST_CRED, refresh = true)
        assertEquals(2, payloads.size)
        val firstExt = Json.parseToJsonElement(payloads[0]["extJson"]!!.jsonPrimitive.content).jsonObject
        val secondExt = Json.parseToJsonElement(payloads[1]["extJson"]!!.jsonPrimitive.content).jsonObject
        assertEquals("init", firstExt["refreshAction"]!!.jsonPrimitive.content)
        assertEquals("pull", secondExt["refreshAction"]!!.jsonPrimitive.content)
        assertTrue(payloads[0].containsKey("algDemoteBlockCodeOrderList"))

        val pageOne = """{"code":200,"data":{"blocks":[{"positionCode":"PAGE_RECOMMEND_DAILY_RECOMMEND","dslData":{"blockResource":{"title":"每日推荐","resources":[{"resourceType":"dailySongs","resourceId":"1","title":"每日推荐","subTitle":"每日推荐"}]}}},{"positionCode":"PAGE_RECOMMEND_SPECIAL_CLOUD_VILLAGE_PLAYLIST","dslData":{"blockResource":{"title":"推荐歌单","resources":[{"resourceType":"playList","resourceId":"101","title":"精选歌单"}]}}}],"hasMore":true,"cursor":"page2"}}"""
        var transientStep = 0
        val transientClient = makeTestHttpClient {
            respond(if (transientStep++ == 0) pageOne else """{"code":500}""")
        }
        val feed = NeteaseHomeFeedClient(transientClient, NeteaseArtistClient(transientClient), clockMillis = { TEST_NOW })
            .homeRecommendFeed(TEST_CRED)
        assertEquals(1, feed.heroCards?.size)
        assertEquals(listOf("推荐歌单"), feed.blocks.map { it.title })
        assertEquals(2, transientStep)

        var authStep = 0
        val authClient = makeTestHttpClient {
            respond(if (authStep++ == 0) pageOne else """{"code":301}""")
        }
        assertFailsWith<DomainError.AuthenticationRequired> {
            NeteaseHomeFeedClient(authClient, NeteaseArtistClient(authClient), clockMillis = { TEST_NOW })
                .homeRecommendFeed(TEST_CRED)
        }
    }

    @Test
    fun similarRoamingFmSendsOfficialPayloadAndSimilarArtistStationInterleavesWithoutRadioGet() = runTest {
        var fmPayload: JsonObject? = null
        val fmClient = makeTestHttpClient { req ->
            fmPayload = decryptEapiPayload(req.body as ByteArrayContent)
            respond("""{"code":200,"data":[{"id":3360515719,"name":"Song","duration":180000,"artists":[{"id":1,"name":"A"}],"album":{"id":2,"name":"B"}}]}""")
        }
        val fmSongs = NeteaseHomeFeedClient(fmClient, NeteaseArtistClient(fmClient)).similarRoamingFm(
            SimilarRoamingSourceType.ARTIST,
            listOf(34758827L, 47734911L, 31265126L),
            TEST_CRED,
            limit = 9,
        )
        assertEquals(listOf(3360515719L), fmSongs.map { it.id })
        assertEquals("SIMILAR", fmPayload!!["mode"]!!.jsonPrimitive.content)
        assertEquals("artist", fmPayload!!["sourceType"]!!.jsonPrimitive.content)
        assertEquals("[34758827,47734911,31265126]", fmPayload!!["sourceIds"]!!.jsonPrimitive.content)
        assertEquals(9, fmPayload!!["limit"]!!.jsonPrimitive.int)

        val hotMap = mapOf(
            10L to listOf(1001L, 1002L, 1003L, 1004L, 1005L),
            20L to listOf(2001L, 2002L, 2003L, 2004L, 2005L),
            30L to listOf(3001L, 3002L, 3003L, 3004L, 3005L),
            40L to listOf(4001L, 4002L, 4003L, 4004L, 4005L),
            50L to listOf(5001L, 5002L, 5003L, 5004L, 5005L),
        )
        val simiMap = mapOf(10L to listOf(30L, 40L), 20L to listOf(40L, 50L))
        val paths = mutableListOf<String>()
        val stationClient = makeTestHttpClient { req ->
            val path = req.url.encodedPath
            paths.add(path)
            when {
                path.startsWith("/eapi/v1/artist/") -> {
                    val id = path.removePrefix("/eapi/v1/artist/").toLong()
                    val items = hotMap[id].orEmpty().joinToString(",") {
                        """{"id":$it,"name":"S$it","ar":[{"id":$id,"name":"A$id"}],"al":{"id":1,"name":"Al"},"dt":180000}"""
                    }
                    respond("""{"code":200,"artist":{"id":$id,"name":"A$id"},"hotSongs":[$items]}""")
                }
                path == "/eapi/discovery/simiArtist" -> {
                    val id = decryptEapiPayload(req.body as ByteArrayContent)["artistid"]!!.jsonPrimitive.long
                    val artists = simiMap[id].orEmpty().joinToString(",") { """{"id":$it,"name":"A$it"}""" }
                    respond("""{"code":200,"artists":[$artists]}""")
                }
                else -> respond("""{"code":500}""")
            }
        }
        val station = NeteaseHomeFeedClient(stationClient, NeteaseArtistClient(stationClient))
            .similarArtistStationTracks(listOf(10L, 20L), TEST_CRED, limit = 20)
        assertEquals(20, station.size)
        assertEquals(listOf(1001L, 2001L, 3001L, 4001L, 5001L, 1002L, 2002L, 3002L, 4002L, 5002L), station.take(10).map { it.id })
        assertFalse(paths.any { it == "/eapi/v1/radio/get" })

        val emptyClient = makeTestHttpClient { req ->
            val path = req.url.encodedPath
            if (path.startsWith("/eapi/v1/artist/")) respond("""{"code":200,"artist":{"id":99,"name":"A99"},"hotSongs":[]}""")
            else respond("""{"code":200,"artists":[]}""")
        }
        assertFailsWith<HomeActionError.EmptySongs> {
            NeteaseHomeFeedClient(emptyClient, NeteaseArtistClient(emptyClient))
                .similarArtistStationTracks(listOf(99L), TEST_CRED)
        }
    }

    @Test
    fun supplementalEndpointsCoverChartsNewTracksFollowedReleasesAndFallbacks() = runTest {
        var authCallbackCount = 0
        val client = makeTestHttpClient { req ->
            when (req.url.encodedPath) {
                "/eapi/toplist" -> respond("""{"code":200,"list":[{"id":19723756,"name":"飙升榜","coverImgUrl":"http://p1.music.126.net/top.jpg"}]}""")
                "/weapi/personalized/newsong" -> respond("""{"code":200,"result":[]}""")
                "/eapi/personalized/newsong" -> respond("""{"code":200,"result":[{"song":{"id":7,"name":"New7","artists":[{"id":1,"name":"Art"}],"album":{"id":2,"name":"Alb"},"duration":120000}}]}""")
                "/eapi/v1/discovery/simiSong" -> respond("")
                "/weapi/v1/discovery/simiSong" -> respond("""{"code":200,"songs":[{"id":88,"name":"Simi88","artists":[{"id":1,"name":"A"}],"album":{"id":2,"name":"B"},"duration":100000}]}""")
                "/eapi/playmode/intelligence/list" -> respond("""{"code":200,"data":[{"id":2},{"id":1},{"id":2}]}""")
                "/eapi/v3/song/detail" -> respond("""{"code":200,"songs":[{"id":1,"name":"One","ar":[{"id":1,"name":"A"}],"al":{"id":10,"name":"Al","picUrl":"http://p1.music.126.net/s1.jpg"},"dt":100000},{"id":2,"name":"Two","ar":[{"id":1,"name":"A"}],"al":{"id":10,"name":"Al"},"dt":100000}]}""")
                "/eapi/v1/radio/get" -> respond("""{"code":200,"data":[{"id":55,"name":"FM","artists":[],"album":{"id":1,"name":"A"},"duration":90000}]}""")
                "/eapi/sub/artist/new/works/song/list" -> respond("""{"code":200,"data":{"newWorks":[{"blockType":"album","albumId":500,"blockTitle":{"resourceId":500,"resourceName":"CachedAlb","artistName":"A"}},{"blockType":"album","albumId":501,"blockTitle":{"resourceId":501,"resourceName":"AuthAlb","artistName":"B"}},{"blockType":"song","blockTitle":{"resourceId":1,"resourceName":"Track1","artistName":"A"}}]}}""")
                "/eapi/v1/album/501" -> respond("""{"code":301}""")
                else -> respond("""{"code":500}""")
            }
        }
        val home = NeteaseHomeFeedClient(client, NeteaseArtistClient(client), onAuthenticationRequired = { authCallbackCount++ }, clockMillis = { TEST_NOW })
        assertEquals("NEOMUSIC_CHARTS", home.homeCharts(null).blockCode)
        assertEquals(listOf(7L), home.newTracks(TEST_CRED, limit = 5).map { it.id })
        assertEquals(listOf(88L), home.similarTracks(1L, TEST_CRED).map { it.id })
        assertEquals(listOf(2L, 1L), home.intelligenceModeTracks(10L, 2L, TEST_CRED).map { it.id })
        assertEquals(listOf(55L), home.personalFm(TEST_CRED).map { it.id })

        val cached = HomeBlock(
            "NEOMUSIC_FOLLOWED_RELEASES",
            HomeElement(subTitle = HomeTextTitle("你关注的艺人新动向")),
            listOf(HomeCreative("c", null, null, listOf(HomeResource("album", "500", HomeElement(HomeTextTitle("CachedAlb"), null, HomeImage("https://p1.music.126.net/cached.jpg")), null)))),
        )
        val followed = home.followedArtistReleases(TEST_CRED, cached)
        assertEquals("https://p1.music.126.net/cached.jpg", followed.resources[0].artworkUrl)
        assertEquals("https://p1.music.126.net/s1.jpg", followed.resources[2].artworkUrl)
        assertEquals(1, authCallbackCount)
    }
}
