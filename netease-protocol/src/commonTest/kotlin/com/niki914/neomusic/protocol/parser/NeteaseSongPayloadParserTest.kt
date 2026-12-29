package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeteaseSongPayloadParserTest {
    private fun obj(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun emptyEmbeddedPrivilegeDoesNotMaskExternalUnavailablePrivilege() {
        val payload = obj(
            """
            {
                "songs": [
                    {"id": 1001, "name": "Unavailable", "status": 0, "privilege": {}},
                    {"id": 1002, "name": "Cloud", "status": 0, "privilege": {}},
                    {"id": 1003, "name": "EmbeddedCloud", "status": 0, "privilege": {"cs": true}},
                    {"id": 1004, "name": "StatusFallback", "status": -200, "privilege": {}},
                    {"id": 1005, "name": "IntCloud", "status": 0, "privilege": {"cs": 1}}
                ],
                "privileges": [
                    {"id": 1001, "st": -200},
                    {"id": 1002, "st": -200, "cs": true},
                    {"id": 1003, "st": -200},
                    {"id": 1005, "st": -200}
                ]
            }
            """.trimIndent(),
        )
        val privileges = NeteaseSongPayloadParser.privilegeMap(
            NeteaseSongPayloadParser.parsePrivilegeList(payload.arr("privileges")),
        )
        val songsById = NeteaseSongPayloadParser.parseMusicTrackList(payload.arr("songs"), privileges)
            .associateBy { it.id }

        assertEquals(true, songsById[1001]?.unavailable)
        assertEquals(false, songsById[1002]?.unavailable)
        assertEquals(false, songsById[1003]?.unavailable)
        assertEquals(true, songsById[1004]?.unavailable)
        assertEquals(false, songsById[1005]?.unavailable)
    }

    @Test
    fun playlistDetailToleratesCloudDiskMissingFieldsAndMalformedEntries() {
        val playlistJson = obj(
            """
            {
                "id": 457585183,
                "name": "喜爱歌曲",
                "creator": { "userId": 328183782, "nickname": "老假三" },
                "trackCount": 3,
                "specialType": 5,
                "trackIds": [
                    { "id": 101, "at": 1700000000000 },
                    { "id": 102, "at": 1700000001000 },
                    { "id": 103, "at": 0 }
                ],
                "tracks": [
                    {
                        "id": 101,
                        "name": "repro_no_meta_test",
                        "ar": [{ "id": 0, "name": null }],
                        "al": { "id": 0, "name": null, "picUrl": null },
                        "dt": null,
                        "cd": 1
                    },
                    { "name": "missing-id" },
                    null
                ]
            }
            """.trimIndent(),
        )
        val songsJson = obj(
            """
            {
                "songs": [
                    {
                        "id": 102,
                        "name": "无标签云盘曲目",
                        "ar": null,
                        "al": null,
                        "dt": 12000
                    },
                    { "id": "corrupted" },
                    {
                        "id": 103,
                        "name": "正常歌曲",
                        "ar": [{ "id": 1, "name": "正常歌手" }],
                        "al": { "id": 2, "name": "正常专辑", "picUrl": "http://p1.music.126.net/ok.jpg" },
                        "dt": 215000
                    }
                ]
            }
            """.trimIndent(),
        )

        val parsed = assertNotNull(NeteaseSongPayloadParser.parsePlaylistObject(playlistJson))
        assertTrue(parsed.playlist.isFavorites)
        assertEquals(listOf(101L, 102L, 103L), parsed.trackIds)
        assertEquals(mapOf(101L to 1_700_000_000_000L, 102L to 1_700_000_001_000L), parsed.addedTimesMs)

        val extraSongs = NeteaseSongPayloadParser.parseMusicTrackList(songsJson.arr("songs"))
        val tracks = parsed.tracks + extraSongs
        assertEquals(listOf(101L, 102L, 103L), tracks.map { it.id })
        assertEquals("repro_no_meta_test", tracks[0].title)
        assertEquals("——", tracks[0].artist)
        assertEquals("——", tracks[0].album)
        assertNull(tracks[0].albumId)
        assertNull(tracks[0].artists)
        assertEquals(0.0, tracks[0].durationSeconds)
        assertEquals(1, tracks[0].discNumber)
        assertEquals("无标签云盘曲目", tracks[1].title)
        assertEquals("——", tracks[1].artist)
        assertEquals("——", tracks[1].album)
        assertNull(tracks[1].albumId)
        assertNull(tracks[1].artists)
        assertEquals("正常歌曲", tracks[2].title)
        assertEquals("正常歌手", tracks[2].artist)
        assertEquals("正常专辑", tracks[2].album)
        assertEquals("https://p1.music.126.net/ok.jpg", tracks[2].artworkUrl)
        assertEquals(2L, tracks[2].albumId)
        assertEquals(listOf(1L), tracks[2].artists?.map { it.id })
    }

    @Test
    fun unmatchedCloudSongDropsZeroCatalogReferencesAndExcludesPlaceholder() {
        val track = assertNotNull(
            NeteaseSongPayloadParser.parseMusicTrack(
                obj(
                    """
                    {
                        "id": 99001,
                        "name": "私有录音",
                        "ar": [{ "id": 0, "name": "独立乐队" }],
                        "al": { "id": 0, "name": "Demo合集", "picUrl": null },
                        "dt": 180000
                    }
                    """.trimIndent(),
                ),
            ),
        )
        assertEquals("独立乐队", track.artist)
        assertEquals("Demo合集", track.album)
        assertNull(track.albumId)
        assertNull(track.artists)
        assertNull(NeteaseSongPayloadParser.realText("——"))
        assertNull(NeteaseSongPayloadParser.realText("   "))
        assertEquals("独立乐队", NeteaseSongPayloadParser.realText(" 独立乐队 "))
    }

    @Test
    fun playlistLevelPrivilegeOverridesTopLevelPrivilege() {
        val topPriv = obj("""{"privileges":[{"id":1,"st":-200},{"id":2,"st":0}]}""").arr("privileges")
        val playlistJson = obj(
            """
            {
                "id": 10,
                "name": "Mixed",
                "tracks": [{"id":1,"name":"A"},{"id":2,"name":"B"}],
                "privileges": [{"id":1,"st":-200,"cs":true},{"id":2,"st":-100}]
            }
            """.trimIndent(),
        )
        val parsed = assertNotNull(NeteaseSongPayloadParser.parsePlaylistObject(playlistJson, topPriv))
        assertFalse(parsed.tracks[0].unavailable)
        assertTrue(parsed.tracks[1].unavailable)
    }

    @Test
    fun parsesHomeSearchDownloadAndAlbumEnvelopes() {
        val homeTrack = assertNotNull(
            NeteaseSongPayloadParser.parseHomeTrack(
                obj(
                    """
                    {
                        "id": 11,
                        "name": "Home Song",
                        "artists": [{"id": 7, "name": "Artist A"}],
                        "album": {"id": 9, "name": "Album X", "picUrl": "http://p1.music.126.net/h.jpg"},
                        "duration": 123000,
                        "privilege": {"st": -200}
                    }
                    """.trimIndent(),
                ),
            ),
        )
        assertEquals(123.0, homeTrack.durationSeconds)
        assertTrue(homeTrack.unavailable)
        assertNull(homeTrack.trackNumber)
        assertNull(homeTrack.discNumber)

        val searchTrack = assertNotNull(
            NeteaseSongPayloadParser.parseSearchTrack(
                obj(
                    """
                    {
                        "id": 12,
                        "name": "Search Song",
                        "ar": [{"id": 8, "name": "Singer", "img1v1Url": "http://p1.music.126.net/x/5639395138885805.jpg"}],
                        "al": {"id": 10, "name": "Search Album", "picUrl": "http://p1.music.126.net/s.jpg"},
                        "dt": 65000
                    }
                    """.trimIndent(),
                ),
            ),
        )
        assertEquals(
            "https://p1.music.126.net/VnZiScyynLG7atLIZ2YPkw==/18686200114669622.jpg",
            searchTrack.artists?.single()?.artworkUrl,
        )
        assertNull(searchTrack.trackNumber)
        assertNull(searchTrack.discNumber)

        val downloadTrack = assertNotNull(
            NeteaseSongPayloadParser.parseDownloadTrack(
                obj(
                    """
                    {
                        "id": 13,
                        "name": "DL",
                        "ar": [{"id": 0, "name": "Local"}, {"id": 5, "name": "Real"}],
                        "al": {"id": 0, "name": "Unknown"},
                        "dt": 30000,
                        "no": -2,
                        "cd": "2"
                    }
                    """.trimIndent(),
                ),
            ),
        )
        assertEquals("Local / Real", downloadTrack.albumArtist)
        assertNull(downloadTrack.track.albumId)
        assertEquals(listOf(5L), downloadTrack.track.artists?.map { it.id })
        assertEquals(0, downloadTrack.trackNumber)
        assertEquals(2, downloadTrack.discNumber)
        assertNull(downloadTrack.year)

        val albumDetail = NeteaseSongPayloadParser.parseAlbumDetailEnvelope(
            obj(
                """
                {
                    "album": {
                        "id": 99,
                        "name": "New Year Album",
                        "picUrl": "http://p1.music.126.net/alb.jpg",
                        "publishTime": 1672502400000,
                        "type": "EP",
                        "size": 2,
                        "artist": {"id": 4, "name": "Solo"}
                    },
                    "songs": [{"id": 201, "name": "Track 1", "dt": 10000}],
                    "privileges": [{"id": 201, "st": -200}]
                }
                """.trimIndent(),
            ),
        )
        assertEquals(2023, albumDetail.album.releaseYear)
        assertEquals("Solo", albumDetail.album.artist)
        assertTrue(albumDetail.tracks.single().unavailable)

        assertFailsWith<DomainError.InvalidResponse> {
            NeteaseSongPayloadParser.parseAlbumDetailEnvelope(obj("""{"songs":[]}"""))
        }
    }

    @Test
    fun fetchSongsByIdsFallsBackFromEapiToWeapiOnEmptyResponse() = runTest {
        val paths = mutableListOf<String>()
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            if (req.url.encodedPath.startsWith("/eapi/")) {
                respond("", HttpStatusCode.OK)
            } else {
                respond("""{"code":200,"songs":[{"id":777,"name":"Recovered","dt":15000}]}""", HttpStatusCode.OK)
            }
        }
        val tracks = client.fetchSongsByIds(listOf(777L), credential = null)
        assertEquals(listOf("/eapi/v3/song/detail", "/weapi/v3/song/detail"), paths)
        assertEquals(listOf(777L), tracks.map { it.id })
        assertEquals("Recovered", tracks.single().title)
        assertEquals(15.0, tracks.single().durationSeconds)
        assertEquals("""[{"id":1},{"id":2}]""", songDetailRequestFields(listOf(1L, 2L))["c"]?.content)
    }
}
