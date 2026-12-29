package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.transport.RawHttpResponse
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeteaseArtworkAndDateTest {
    @Test
    fun urlNormalizerUpgradesHttpAndRejectsInvalidSchemesOrEmptyHost() {
        val cases = listOf(
            "http://p1.music.126.net/avatar.jpg?param=160y160" to "https://p1.music.126.net/avatar.jpg?param=160y160",
            "HTTP://p2.music.126.net/cover.jpg" to "https://p2.music.126.net/cover.jpg",
            "https://p1.music.126.net/avatar.jpg" to "https://p1.music.126.net/avatar.jpg",
            "  http://p1.music.126.net/a.jpg  " to "https://p1.music.126.net/a.jpg",
            "file:///tmp/avatar.jpg" to null,
            "https:///avatar.jpg" to null,
            "https://user:pass@/avatar.jpg" to null,
            "/avatar.jpg" to null,
            "" to null,
            null to null,
        )
        for ((input, expected) in cases) {
            assertEquals(expected, NeteaseUrlNormalizer.httpsUrl(input), "input=$input")
        }
    }

    @Test
    fun urlNormalizerDetectsAuthorityCredentialsAndHelpers() {
        assertTrue(NeteaseUrlNormalizer.hasAuthorityCredentials("https://user:pass@example.com/a"))
        assertTrue(NeteaseUrlNormalizer.hasAuthorityCredentials("https://token@example.com"))
        assertFalse(NeteaseUrlNormalizer.hasAuthorityCredentials("https://example.com/@user"))
        assertFalse(NeteaseUrlNormalizer.hasAuthorityCredentials("https://example.com/a?at=@b"))
        assertFalse(NeteaseUrlNormalizer.hasAuthorityCredentials("/relative/@user"))

        assertEquals("p1.music.126.net", NeteaseUrlNormalizer.hostOf("https://p1.music.126.net:443/a.jpg"))
        assertEquals("example.com", NeteaseUrlNormalizer.hostOf("https://user@example.com/path"))
        assertNull(NeteaseUrlNormalizer.hostOf("/relative/path"))
        assertEquals("18686200114669622.jpg", NeteaseUrlNormalizer.lastPathComponent("https://p1.music.126.net/abc==/18686200114669622.jpg?param=400y400#frag"))
    }

    @Test
    fun artworkUrlReplacesDefaultAvatarAndSizesNeteaseHostsOnly() {
        val squareDefault = "https://p1.music.126.net/VnZiScyynLG7atLIZ2YPkw==/18686200114669622.jpg"
        assertEquals(
            squareDefault,
            NeteaseArtworkUrl.artist(
                img1v1Url = "http://p1.music.126.net/6y-UleORITEDbvrOLV0Q8A==/5639395138885805.jpg",
                picUrl = "http://p1.music.126.net/fallback.jpg",
            ),
        )
        assertEquals(
            "https://p1.music.126.net/fallback.jpg",
            NeteaseArtworkUrl.artist(img1v1Url = "   ", picUrl = "http://p1.music.126.net/fallback.jpg"),
        )
        assertEquals(
            "https://p1.music.126.net/custom.jpg",
            NeteaseArtworkUrl.artist(img1v1Url = "http://p1.music.126.net/custom.jpg", picUrl = "http://p1.music.126.net/fallback.jpg"),
        )

        assertTrue(NeteaseArtworkUrl.isDefaultArtistAvatar(squareDefault))
        assertTrue(NeteaseArtworkUrl.isDefaultArtistAvatar("https://p1.music.126.net/abc/5639395138885805.jpg?param=200y200"))
        assertFalse(NeteaseArtworkUrl.isDefaultArtistAvatar("https://p1.music.126.net/abc/12345.jpg"))
        assertFalse(NeteaseArtworkUrl.isDefaultArtistAvatar(null))

        assertTrue(NeteaseArtworkUrl.storesSizedVariant("https://music.126.net/a.jpg"))
        assertTrue(NeteaseArtworkUrl.storesSizedVariant("https://P1.MUSIC.126.NET/a.jpg"))
        assertFalse(NeteaseArtworkUrl.storesSizedVariant("http://p1.music.126.net/a.jpg"))
        assertFalse(NeteaseArtworkUrl.storesSizedVariant("https://evilmusic.126.net/a.jpg"))
        assertFalse(NeteaseArtworkUrl.storesSizedVariant("https://cdn.example.com/a.jpg"))

        assertEquals(
            "https://p1.music.126.net/cover.jpg?param=400y400#top",
            NeteaseArtworkUrl.downloadUrl("https://p1.music.126.net/cover.jpg?param=160y160&x=1#top", NeteaseArtworkUrl.AVATAR_PIXEL_SIZE),
        )
        assertEquals(
            "https://p1.music.126.net/cover.jpg?param=1024y1024",
            NeteaseArtworkUrl.downloadUrl("https://p1.music.126.net/cover.jpg"),
        )
        val external = "https://cdn.example.com/cover.jpg?size=small"
        assertEquals(external, NeteaseArtworkUrl.downloadUrl(external))
    }

    @Test
    fun asiaShanghaiDateUsesFixedUtcPlus8AndHandlesBoundariesAndLeapYears() {
        assertEquals(2023, AsiaShanghaiDate.releaseYear(1_672_502_400_000L))
        assertEquals(2022, AsiaShanghaiDate.releaseYear(1_672_502_399_999L))
        assertNull(AsiaShanghaiDate.releaseYear(null))
        assertNull(AsiaShanghaiDate.releaseYear(0L))
        assertNull(AsiaShanghaiDate.releaseYear(-1_000L))

        assertEquals("2023-01-01 00:00:00", AsiaShanghaiDate.formatClientTime(1_672_502_400_000L))
        assertEquals("2022-12-31 23:59:59", AsiaShanghaiDate.formatClientTime(1_672_502_399_999L))
        assertEquals("2024-02-29 12:34:56", AsiaShanghaiDate.formatClientTime(1_709_181_296_000L))
        assertEquals("1970-01-01 08:00:00", AsiaShanghaiDate.formatClientTime(0L))
    }

    @Test
    fun rawGetIsCookieLessAndPreservesResponseBytesAndContentType() = runTest {
        var seenCookie: String? = "unset"
        var seenUrl = ""
        val payload = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val client = makeTestHttpClient { req ->
            seenCookie = req.headers[HttpHeaders.Cookie]
            seenUrl = req.url.toString()
            respond(payload, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Image.PNG.toString()))
        }
        val response = client.rawGet("https://p1.music.126.net/avatar.png", mapOf("X-Test" to "1"))
        assertEquals("https://p1.music.126.net/avatar.png", seenUrl)
        assertNull(seenCookie)
        assertEquals(200, response.statusCode)
        assertEquals("image/png", response.contentType)
        assertEquals(RawHttpResponse(200, "image/png", payload.copyOf()), response)
        assertEquals(RawHttpResponse(200, "image/png", payload.copyOf()).hashCode(), response.hashCode())
        assertNotEquals(RawHttpResponse(200, "image/jpeg", payload), response)

        assertFailsWith<DomainError.RequestEncoding> { client.rawGet("://bad url") }
    }

    @Test
    fun flexibleBoolSupportsBooleanIntAndString() {
        val obj = Json.parseToJsonElement(
            """{"b":true,"f":false,"one":1,"zero":0,"s1":"true","s2":"1","s3":"false","s4":"0","bad":"maybe"}""",
        ).jsonObject
        assertEquals(true, obj.flexibleBool("b"))
        assertEquals(false, obj.flexibleBool("f"))
        assertEquals(true, obj.flexibleBool("one"))
        assertEquals(false, obj.flexibleBool("zero"))
        assertEquals(true, obj.flexibleBool("s1"))
        assertEquals(true, obj.flexibleBool("s2"))
        assertEquals(false, obj.flexibleBool("s3"))
        assertEquals(false, obj.flexibleBool("s4"))
        assertNull(obj.flexibleBool("bad"))
    }
}
