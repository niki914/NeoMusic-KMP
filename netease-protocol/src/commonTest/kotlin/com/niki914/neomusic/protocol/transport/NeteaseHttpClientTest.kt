package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.crypto.EapiCodec
import com.niki914.neomusic.protocol.crypto.NeteaseCrypto
import com.niki914.neomusic.protocol.crypto.SortedJson
import com.niki914.neomusic.protocol.gateway.NeteaseAccountGateway
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal val TEST_CRED = AuthCredential("fixture-token", "fixture-csrf")
internal const val TEST_NOW = 1_700_000_000_000L

internal fun makeTestHttpClient(
    deviceId: String = "fixture-device",
    delays: MutableList<Long>? = null,
    handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
) = NeteaseHttpClient(
    engine = MockEngine(handler),
    deviceIdProvider = object : DeviceIdProvider { override fun deviceId() = deviceId },
    clockMillis = { TEST_NOW },
    delayMillis = { delays?.add(it) },
    randomHex = { "ab".repeat(it) },
)

class NeteaseHttpClientTest {
    private val fixedCred = TEST_CRED
    private val fixedNow = TEST_NOW

    private fun makeClient(
        deviceId: String = "fixture-device",
        delays: MutableList<Long>? = null,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) = makeTestHttpClient(deviceId, delays, handler)

    private fun decryptEapiBody(body: String): Triple<String, JsonObject, String> {
        assertTrue(body.startsWith("params="))
        val parts = EapiCodec.decryptPayload(body.removePrefix("params=")).split(EapiCodec.DELIMITER)
        assertEquals(3, parts.size)
        return Triple(parts[0], Json.parseToJsonElement(parts[1]).jsonObject, parts[2])
    }

    @Test
    fun cookieImportFiltersDomainsPriorityAndRejectsInvalid() {
        val cred = extractAuthCredential(
            listOf(
                RawHttpCookie("MUSIC_U", "foreign", "evil163.com"),
                RawHttpCookie("MUSIC_U", "subdomain", "accounts.music.163.com"),
                RawHttpCookie("MUSIC_U", "root", ".163.com"),
                RawHttpCookie("MUSIC_U", "music", ".music.163.com"),
                RawHttpCookie("__csrf", "csrf", "music.163.com"),
                RawHttpCookie("unrelated", "ignored", "music.163.com"),
            ),
            nowMs = fixedNow,
        )
        assertEquals("music" to "csrf", cred.token to cred.csrfToken)
        listOf(
            emptyList(),
            listOf(RawHttpCookie("__csrf", "csrf", "music.163.com")),
            listOf(RawHttpCookie("MUSIC_U", "   ", "music.163.com")),
            listOf(RawHttpCookie("MUSIC_U", "expired", "music.163.com", expiresAtMs = fixedNow - 1_000)),
            listOf(RawHttpCookie("MUSIC_U", "foreign", "music.163.com.example.com")),
        ).forEach { assertFailsWith<DomainError.AuthenticationRequired> { extractAuthCredential(it, fixedNow) } }
    }

    @Test
    fun authenticatedRedirectsRequireSameOriginAndLiveAuxiliaryCookie() = runTest {
        val origin = Url("https://music.163.com/eapi/w")
        val client = makeClient { respond("""{"code":200}""") }
        client.sessionCookieJar.accept(fixedCred, 0L, origin, listOf("NMTID=fixture; Domain=.music.163.com; Path=/; Secure"))
        val aux = assertNotNull(client.sessionCookieJar.snapshot(fixedCred, origin).cookie)
        for (value in listOf(null, aux)) {
            assertTrue(client.allowsRedirect(origin, Url("https://music.163.com/account"), fixedCred, value))
            assertFalse(client.allowsRedirect(origin, Url("https://example.org"), fixedCred, value))
            assertFalse(client.allowsRedirect(origin, Url("http://music.163.com"), fixedCred, value))
            assertFalse(client.allowsRedirect(origin, Url("https://music.163.com:444"), fixedCred, value))
        }
        client.clearSessionCookies(fixedCred)
        assertFalse(client.allowsRedirect(origin, origin, fixedCred, aux))

        var calls = 0
        val redirectClient = makeClient { req ->
            calls++
            if (req.url.host == "interface.music.163.com") {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.org/steal"))
            } else respond("""{"code":200}""")
        }
        assertEquals(302, assertFailsWith<DomainError.Http> { redirectClient.eapiRaw("/api/test", credential = fixedCred) }.statusCode)
        assertEquals(1, calls)
    }

    @Test
    fun eapiProfilesMatchHostsEncryptionHeadersCookiesAndStableDeviceId() = runTest {
        val provider = InMemoryDeviceIdProvider()
        assertEquals(52, provider.deviceId().length)
        assertEquals(provider.deviceId(), provider.deviceId())

        val client = makeClient { respond("""{"code":200}""") }
        val acc = client.prepareEapiRequest("/api/w/nuser/account/get", credential = fixedCred, profile = EapiProfile.ACCOUNT)
        assertEquals("https://interface.music.163.com/eapi/w/nuser/account/get", acc.url.toString())
        assertEquals("NeteaseMusic 9.0.90/5038 (iPhone; iOS 16.2; zh_CN)", acc.headers[HttpHeaders.UserAgent])
        assertEquals("https://music.163.com/", acc.headers[HttpHeaders.Referrer])
        val accCookie = acc.headers[HttpHeaders.Cookie]!!
        assertTrue(accCookie.contains("MUSIC_U=fixture-token") && accCookie.contains("os=pc") && accCookie.contains("appver=3.1.17.204416"))
        assertFalse(accCookie.contains("NMTID=") || acc.body.contains("fixture-token"))

        val (path, payload, digest) = decryptEapiBody(acc.body)
        val header = payload["header"]!!.jsonObject
        assertEquals("/api/w/nuser/account/get", path)
        assertEquals("fixture-token", header["MUSIC_U"]!!.jsonPrimitive.content)
        assertEquals("fixture-csrf", header["__csrf"]!!.jsonPrimitive.content)
        assertEquals("fixture-device", header["deviceId"]!!.jsonPrimitive.content)
        assertEquals("pc", header["os"]!!.jsonPrimitive.content)
        assertEquals("Microsoft-Windows-10-Professional-build-19045-64bit", header["osver"]!!.jsonPrimitive.content)
        assertEquals("3.1.17.204416", header["appver"]!!.jsonPrimitive.content)
        assertEquals("netease", header["channel"]!!.jsonPrimitive.content)
        assertEquals("140", header["versioncode"]!!.jsonPrimitive.content)
        assertEquals("1920x1080", header["resolution"]!!.jsonPrimitive.content)
        assertNull(header["NMTID"])
        assertEquals(false, payload["e_r"]!!.jsonPrimitive.boolean)
        val canonical = SortedJson.encodeToString(payload)
        assertEquals(NeteaseCrypto.md5HexLower("nobody${path}use${canonical}md5forencrypt".encodeToByteArray()), digest)

        val playback = client.prepareEapiRequest("/api/song/enhance/player/url/v1", credential = fixedCred, profile = EapiProfile.PLAYBACK)
        val pHeader = decryptEapiBody(playback.body).second["header"]!!.jsonObject
        assertEquals("ios" to "9.0.90", pHeader["os"]!!.jsonPrimitive.content to pHeader["appver"]!!.jsonPrimitive.content)
        assertNull(playback.headers[HttpHeaders.Referrer])

        val log = client.prepareEapiRequest("/api/feedback/weblog", credential = fixedCred, profile = EapiProfile.CLIENT_LOG)
        assertEquals("https://clientlog.music.163.com/eapi/feedback/weblog", log.url.toString())
        val lHeader = decryptEapiBody(log.body).second["header"]!!.jsonObject
        assertEquals("osx" to "3.1.17.204416", lHeader["os"]!!.jsonPrimitive.content to lHeader["appver"]!!.jsonPrimitive.content)

        val rec = client.prepareEapiRequest("/api/homepage/block/page", credential = fixedCred, profile = EapiProfile.RECOMMEND)
        val recPayload = decryptEapiBody(rec.body).second
        assertEquals(true, recPayload["e_r"]!!.jsonPrimitive.boolean)
        assertTrue(recPayload["header"]!!.jsonPrimitive.isString)
        assertEquals("android", Json.parseToJsonElement(recPayload["header"]!!.jsonPrimitive.content).jsonObject["os"]!!.jsonPrimitive.content)
        assertTrue(rec.headers[HttpHeaders.Cookie]!!.contains("NMTID=00O"))
    }

    @Test
    fun nmtidReusedScopedDeletedAndProtectedAgainstLateResponseRace() = runTest {
        val token = "issued+value=="
        val sentCookies = mutableListOf<String>()
        var nextSetCookie: String? = null
        val client = makeClient { req ->
            sentCookies.add(req.headers[HttpHeaders.Cookie].orEmpty())
            val headers = nextSetCookie?.let { headersOf(HttpHeaders.SetCookie, it) } ?: headersOf()
            respond("""{"code":200,"profile":{"userId":7,"nickname":"Name"}}""", HttpStatusCode.OK, headers)
        }
        val gw = NeteaseAccountGateway(client)
        assertFalse(client.prepareWeapiRequest("/api/album/sub", credential = fixedCred).headers[HttpHeaders.Cookie]!!.contains("NMTID=$token"))

        nextSetCookie = "NMTID=$token; Domain=.music.163.com; Path=/; Secure; HttpOnly"
        client.weapiRaw("/api/album/sub", credential = fixedCred, retryEmptyResponse = false)
        nextSetCookie = null
        for (profile in listOf(EapiProfile.ACCOUNT, EapiProfile.PLAYBACK, EapiProfile.SEARCH)) {
            val req = client.prepareEapiRequest("/api/w/nuser/account/get", credential = fixedCred, profile = profile)
            assertEquals(token, decryptEapiBody(req.body).second["header"]!!.jsonObject["NMTID"]!!.jsonPrimitive.content)
            assertTrue(req.headers[HttpHeaders.Cookie]!!.contains("NMTID=$token"))
        }
        gw.profile(fixedCred)
        client.weapiRaw("/api/album/sub", credential = fixedCred, retryEmptyResponse = false)
        assertEquals(listOf(false, true, true), sentCookies.map { it.contains("NMTID=$token") })

        for (c in listOf(AuthCredential("other-credential"), null)) {
            val req = client.prepareEapiRequest("/api/w/nuser/account/get", credential = c)
            assertNull(decryptEapiBody(req.body).second["header"]!!.jsonObject["NMTID"])
            assertFalse(req.headers[HttpHeaders.Cookie]!!.contains("NMTID="))
        }
        client.clearSessionCookies(fixedCred)
        assertNull(decryptEapiBody(client.prepareEapiRequest("/api/w/nuser/account/get", credential = fixedCred).body).second["header"]!!.jsonObject["NMTID"])

        nextSetCookie = "NMTID=host-only; Path=/eapi/w; Secure"
        gw.profile(fixedCred)
        assertEquals("host-only", decryptEapiBody(client.prepareEapiRequest("/api/w/nuser/account/get", credential = fixedCred).body).second["header"]!!.jsonObject["NMTID"]!!.jsonPrimitive.content)
        assertFalse(client.prepareWeapiRequest("/api/album/sub", credential = fixedCred).headers[HttpHeaders.Cookie]!!.contains("NMTID=host-only"))
        assertNull(decryptEapiBody(client.prepareEapiRequest("/api/artist/sub", credential = fixedCred).body).second["header"]!!.jsonObject["NMTID"])
        nextSetCookie = "NMTID=; Path=/eapi/w; Max-Age=0; Secure"
        gw.profile(fixedCred)
        assertNull(decryptEapiBody(client.prepareEapiRequest("/api/w/nuser/account/get", credential = fixedCred).body).second["header"]!!.jsonObject["NMTID"])

        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val raceClient = makeClient {
            started.complete(Unit); release.await()
            respond("""{"code":200,"profile":{"userId":7,"nickname":"Name"}}""", HttpStatusCode.OK, headersOf(HttpHeaders.SetCookie, "NMTID=old; Path=/; Secure"))
        }
        val inFlight = async { NeteaseAccountGateway(raceClient).profile(fixedCred) }
        started.await()
        raceClient.clearSessionCookies(fixedCred)
        release.complete(Unit)
        inFlight.await()
        assertNull(decryptEapiBody(raceClient.prepareEapiRequest("/api/w/nuser/account/get", credential = fixedCred).body).second["header"]!!.jsonObject["NMTID"])
    }

    @Test
    fun profileDecodesIdentityAndNormalizesAvatarUrls() = runTest {
        val avatars = listOf(
            "http://p1.music.126.net/avatar.jpg?param=160y160" to "https://p1.music.126.net/avatar.jpg?param=160y160",
            "https://p1.music.126.net/avatar.jpg" to "https://p1.music.126.net/avatar.jpg",
            "file:///tmp/avatar.jpg" to null, "https:///avatar.jpg" to null, "/avatar.jpg" to null, "" to null,
        )
        for ((avatar, expected) in avatars) {
            val profile = NeteaseAccountGateway(makeClient {
                respond("""{"code":200,"profile":{"userId":922337203685477,"nickname":" 听众 ","avatarUrl":"$avatar"}}""")
            }).profile(fixedCred)
            assertEquals(922337203685477L, profile.userId)
            assertEquals("听众", profile.nickname)
            assertEquals(expected, profile.avatarUrl)
        }
        assertNull(NeteaseAccountGateway(makeClient { respond("""{"code":200,"profile":{"userId":7,"nickname":"无头像"}}""") }).profile(fixedCred).avatarUrl)
    }
}
