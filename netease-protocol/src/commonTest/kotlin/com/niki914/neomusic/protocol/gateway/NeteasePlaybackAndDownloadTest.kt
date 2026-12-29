package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.protocol.crypto.EapiCodec
import com.niki914.neomusic.protocol.transport.TEST_CRED
import com.niki914.neomusic.protocol.transport.TEST_NOW
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeteasePlaybackAndDownloadTest {
    private fun bodyText(req: HttpRequestData): String = when (val content = req.body) {
        is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
        else -> ""
    }

    private fun decodeEapi(req: HttpRequestData): JsonObject {
        val raw = bodyText(req)
        assertTrue(raw.startsWith("params="))
        val parts = EapiCodec.decryptPayload(raw.removePrefix("params=")).split(EapiCodec.DELIMITER)
        assertEquals(3, parts.size)
        return Json.parseToJsonElement(parts[1]).jsonObject
    }

    @Test
    fun playbackReportingSendsStartPlayAndDurationLogsToClientLog() = runTest {
        val urls = mutableListOf<String>()
        val payloads = mutableListOf<JsonObject>()
        val client = makeTestHttpClient { req ->
            urls.add(req.url.toString())
            payloads.add(decodeEapi(req))
            respond("""{"code":200}""")
        }
        val gateway = NeteasePlaybackGateway(client, clockMillis = { TEST_NOW })
        gateway.reportPlaybackStart(trackId = 186016L, sourceId = 24381616L, credential = TEST_CRED)
        gateway.reportPlaybackDuration(
            trackId = 186016L,
            sourceId = 24381616L,
            seconds = 215,
            wifi = true,
            credential = TEST_CRED,
        )
        assertEquals(2, urls.size)
        assertEquals("https://clientlog.music.163.com/eapi/feedback/weblog", urls[0])
        assertEquals("https://clientlog.music.163.com/eapi/feedback/weblog", urls[1])
        assertEquals("osx", payloads[0]["header"]!!.jsonObject["os"]!!.jsonPrimitive.content)

        val firstLogs = Json.parseToJsonElement(payloads[0]["logs"]!!.jsonPrimitive.content).jsonArray
        val firstEntry = firstLogs.first().jsonObject
        assertEquals("startplay", firstEntry["action"]!!.jsonPrimitive.content)
        val firstJson = firstEntry["json"]!!.jsonObject
        assertEquals("186016", firstJson["id"]!!.jsonPrimitive.content)
        assertEquals("id=24381616", firstJson["content"]!!.jsonPrimitive.content)

        val secondLogs = Json.parseToJsonElement(payloads[1]["logs"]!!.jsonPrimitive.content).jsonArray
        val secondEntry = secondLogs.first().jsonObject
        assertEquals("play", secondEntry["action"]!!.jsonPrimitive.content)
        val secondJson = secondEntry["json"]!!.jsonObject
        assertEquals("playend", secondJson["end"]!!.jsonPrimitive.content)
        assertEquals("186016", secondJson["id"]!!.jsonPrimitive.content)
        assertEquals("24381616", secondJson["sourceId"]!!.jsonPrimitive.content)
        assertEquals("215", secondJson["time"]!!.jsonPrimitive.content)
        assertEquals(1, secondJson["wifi"]!!.jsonPrimitive.int)
        assertEquals(0, secondJson["download"]!!.jsonPrimitive.int)
        assertEquals("list", secondJson["source"]!!.jsonPrimitive.content)

        gateway.reportPlaybackDuration(
            trackId = 186017L,
            sourceId = 9988L,
            sourceType = PlaybackReportSource.ALBUM,
            seconds = 42,
            endReason = PlaybackReportEndReason.UI,
            downloaded = true,
            wifi = false,
            credential = TEST_CRED,
        )
        val thirdLogs = Json.parseToJsonElement(payloads[2]["logs"]!!.jsonPrimitive.content).jsonArray
        val thirdJson = thirdLogs.first().jsonObject["json"]!!.jsonObject
        assertEquals("ui", thirdJson["end"]!!.jsonPrimitive.content)
        assertEquals("album", thirdJson["source"]!!.jsonPrimitive.content)
        assertEquals("9988", thirdJson["sourceId"]!!.jsonPrimitive.content)
        assertEquals(1, thirdJson["download"]!!.jsonPrimitive.int)
        assertEquals(0, thirdJson["wifi"]!!.jsonPrimitive.int)

        gateway.reportPlaybackDuration(
            trackId = 186018L,
            sourceId = 0L,
            seconds = 10,
            endReason = PlaybackReportEndReason.INTERRUPT,
            wifi = true,
            credential = TEST_CRED,
        )
        val fourthJson = Json.parseToJsonElement(payloads[3]["logs"]!!.jsonPrimitive.content)
            .jsonArray.first().jsonObject["json"]!!.jsonObject
        assertEquals("interrupt", fourthJson["end"]!!.jsonPrimitive.content)
        assertEquals("id=0", fourthJson["content"]!!.jsonPrimitive.content)
        assertNull(fourthJson["sourceId"])

        gateway.reportPlaybackStart(0L, 1L, TEST_CRED)
        gateway.reportPlaybackDuration(1L, 1L, seconds = 0, wifi = true, credential = TEST_CRED)
        assertEquals(4, urls.size)
    }

    @Test
    fun streamFallbacksValidateTrialMd5AndExpiry() = runTest {
        val validMd5 = "0123456789abcdef0123456789abcdef"
        val replies = ArrayDeque(
            listOf(
                """{"code":200,"data":[{"id":12,"url":"https://m.music.126.net/t.flac","level":"lossless","freeTrialInfo":{}}]}""",
                """{"code":200,"data":[{"id":12,"url":"http://m.music.126.net/s.mp3","level":"exhigh","type":"mp3","size":512,"expi":1200,"md5":"${validMd5.uppercase()}"}]}""",
            ),
        )
        val client = makeTestHttpClient { respond(replies.removeFirst()) }
        val gateway = NeteasePlaybackGateway(client, clockMillis = { TEST_NOW })
        val stream = gateway.stream(12L, AudioQuality.LOSSLESS, TEST_CRED)
        assertEquals("https://m.music.126.net/s.mp3", stream.url)
        assertEquals(AudioQuality.HIGH, stream.quality)
        assertEquals("mp3", stream.fileExtension)
        assertEquals(512L, stream.byteCount)
        assertEquals(validMd5, stream.checksum)
        assertEquals(TEST_NOW + 1_170_000L, stream.expiresAtMs)

        val badMd5Client = makeTestHttpClient {
            respond("""{"code":200,"data":[{"id":12,"url":"https://m.music.126.net/s.mp3","level":"standard","md5":"not-md5","size":0}]}""")
        }
        val badMd5Stream = NeteasePlaybackGateway(badMd5Client, clockMillis = { TEST_NOW })
            .stream(12L, AudioQuality.STANDARD, TEST_CRED)
        assertNull(badMd5Stream.checksum)
        assertNull(badMd5Stream.byteCount)
        assertEquals(TEST_NOW + 270_000L, badMd5Stream.expiresAtMs)
    }

    @Test
    fun trialAndWrongIdentityFallBackToCompleteDownloadSource() = runTest {
        val paths = mutableListOf<String>()
        val replies = ArrayDeque(
            listOf(
                """{"code":200,"data":{"id":12,"url":"https://example.com/trial","level":"hires","type":"ncm","freeTrialInfo":{}}}""",
                """{"code":200,"data":{"id":99,"url":"https://example.com/wrong","level":"lossless","type":"flac"}}""",
                """{"code":200,"data":{"id":12,"url":"http://example.com/song","level":"exhigh","type":"mp3","size":200}}""",
            ),
        )
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            respond(replies.removeFirst())
        }
        val result = NeteasePlaybackGateway(client).downloadSource(12L, AudioQuality.HI_RES, TEST_CRED)
        assertEquals(AudioQuality.HIGH, result.quality)
        assertEquals("https://example.com/song", result.url)
        assertEquals(200L, result.size)
        assertEquals(3, paths.size)
        assertTrue(paths.all { it.contains("/download/") })
    }

    @Test
    fun unavailableDownloadNeverFallsBackToPlayerEndpoint() = runTest {
        val paths = mutableListOf<String>()
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            respond("""{"code":200,"data":null}""")
        }
        val error = assertFailsWith<DomainError.DownloadFailure> {
            NeteasePlaybackGateway(client).downloadSource(12L, AudioQuality.STANDARD, TEST_CRED)
        }
        assertEquals(DownloadFailureReason.UNAVAILABLE, error.reason)
        assertEquals(1, paths.size)
    }

    @Test
    fun downloadSourceSkipsNonWritableFormatsAndFallsBack() = runTest {
        val paths = mutableListOf<String>()
        val replies = ArrayDeque(
            listOf(
                """{"code":200,"data":{"id":12,"url":"https://example.com/song.m4a","level":"hires","type":"m4a","size":500}}""",
                """{"code":200,"data":{"id":12,"url":"https://example.com/song.ogg","level":"lossless","type":"ogg","size":400}}""",
                """{"code":200,"data":{"id":12,"url":"https://example.com/song.aac","level":"exhigh","type":"aac","size":300}}""",
                """{"code":200,"data":{"id":12,"url":"https://example.com/song.mp3","level":"standard","type":"mp3","size":200}}""",
            ),
        )
        val fallbackClient = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            respond(replies.removeFirst())
        }
        val source = NeteasePlaybackGateway(fallbackClient).downloadSource(12L, AudioQuality.HI_RES, TEST_CRED)
        assertEquals("mp3", source.type)
        assertEquals(AudioQuality.STANDARD, source.quality)
        assertEquals(200L, source.size)
        assertEquals(4, paths.size)

        val wavClient = makeTestHttpClient {
            respond("""{"code":200,"data":{"id":12,"url":"https://example.com/song.wav","level":"standard","type":"wav","size":900}}""")
        }
        val error = assertFailsWith<DomainError.DownloadFailure> {
            NeteasePlaybackGateway(wavClient).downloadSource(12L, AudioQuality.STANDARD, TEST_CRED)
        }
        assertEquals(DownloadFailureReason.UNAVAILABLE, error.reason)
    }

    @Test
    fun songPlanningReadsAllThreeBatchesFor201Songs() = runTest {
        val paths = mutableListOf<String>()
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            respond("""{"code":200,"songs":[]}""")
        }
        val result = NeteasePlaybackGateway(client).downloadTracks((1L..201L).toList() + 1L, TEST_CRED)
        assertTrue(result.isEmpty())
        assertEquals(3, paths.size)
    }

    @Test
    fun songPlanningKeepsArtistIdentityAlbumYearAndTrackNumber() = runTest {
        val paths = mutableListOf<String>()
        val replies = ArrayDeque(
            listOf(
                """{"code":200,"songs":[{"id":12,"name":"Song","ar":[{"id":7,"name":"Artist"}],"al":{"id":3,"name":"Album"},"dt":60000}]}""",
                """{"code":200,"album":{"id":3,"name":"Album","size":2,"publishTime":1672502400000,"artist":{"id":7,"name":"Album Artist"}},"songs":[{"id":99,"name":"Intro","ar":[{"id":7,"name":"Artist"}],"al":{"id":3,"name":"Album"},"dt":10000},{"id":12,"name":"Song","ar":[{"id":7,"name":"Artist"}],"al":{"id":3,"name":"Album"},"dt":60000}]}""",
            ),
        )
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            respond(replies.removeFirst())
        }
        val songs = NeteasePlaybackGateway(client).downloadTracks(listOf(12L), TEST_CRED)
        val item = songs.first()
        assertEquals(listOf("/eapi/v3/song/detail", "/eapi/v1/album/3"), paths)
        assertEquals(listOf(7L), item.track.artists?.map { it.id })
        assertEquals(2023, item.year)
        assertEquals("Album Artist", item.albumArtist)
        assertEquals(2, item.trackNumber)
    }

    @Test
    fun downloadSourceFallsBackToRequestedQualityWhenCloudLevelMissing() = runTest {
        val client = makeTestHttpClient {
            respond("""{"code":200,"data":{"id":88001,"url":"http://m7.music.126.net/cloud.mp3","type":"mp3","level":null,"size":4096}}""")
        }
        val source = NeteasePlaybackGateway(client).downloadSource(88001L, AudioQuality.LOSSLESS, TEST_CRED)
        assertEquals("mp3", source.type)
        assertEquals(AudioQuality.LOSSLESS, source.quality)
        assertEquals(4096L, source.size)
    }

    @Test
    fun cloudDownloadPlanningSkipsZeroAlbumIdAndStripsPlaceholders() = runTest {
        val paths = mutableListOf<String>()
        val client = makeTestHttpClient { req ->
            paths.add(req.url.encodedPath)
            respond("""{"code":200,"songs":[{"id":88001,"name":"云盘无标签","ar":[{"id":0,"name":null}],"al":{"id":0,"name":null,"picUrl":null},"dt":60000}]}""")
        }
        val planned = NeteasePlaybackGateway(client).downloadTracks(listOf(88001L), TEST_CRED)
        val item = planned.first()
        assertEquals(listOf("/eapi/v3/song/detail"), paths)
        assertNull(item.track.albumId)
        assertNull(item.track.artists)
    }
}
