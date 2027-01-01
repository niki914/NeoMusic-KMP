package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.QrLoginStatus
import com.niki914.neomusic.protocol.transport.makeTestHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class NeteaseQrLoginGatewayTest {

    private fun gatewayFor(
        body: String,
        headers: Headers = headersOf(),
        onRequest: ((String) -> Unit)? = null,
    ): NeteaseAccountGateway {
        val client = makeTestHttpClient { req ->
            onRequest?.invoke(req.url.encodedPath)
            respond(body, HttpStatusCode.OK, headers)
        }
        return NeteaseAccountGateway(client)
    }

    @Test
    fun createQrKeySuccessVerifiesWeapiPath() = runTest {
        val paths = mutableListOf<String>()
        val gateway = gatewayFor("""{"code":200,"unikey":"abc123"}""") { paths.add(it) }
        assertEquals("abc123", gateway.createQrKey())
        assertEquals(listOf("/weapi/login/qrcode/unikey"), paths)
    }

    @Test
    fun createQrKeyBlankOrMissingUnikeyThrowsInvalidResponse() = runTest {
        assertFailsWith<DomainError.InvalidResponse> {
            gatewayFor("""{"code":200,"unikey":"   "}""").createQrKey()
        }
        assertFailsWith<DomainError.InvalidResponse> {
            gatewayFor("""{"code":200}""").createQrKey()
        }
    }

    @Test
    fun buildQrUrlFormatsAndRejectsBlank() = runTest {
        val gateway = gatewayFor("""{"code":200}""")
        assertEquals(
            "https://music.163.com/login?codekey=abc123",
            gateway.buildQrUrl("  abc123  "),
        )
        assertFailsWith<DomainError.RequestEncoding> { gateway.buildQrUrl("   ") }
        assertFailsWith<DomainError.RequestEncoding> { gateway.checkQrStatus("  ") }
    }

    @Test
    fun checkQrStatusWaitingAndExpired() = runTest {
        assertEquals(QrLoginStatus.Waiting, gatewayFor("""{"code":801}""").checkQrStatus("k"))
        assertEquals(QrLoginStatus.Expired, gatewayFor("""{"code":800}""").checkQrStatus("k"))
    }

    @Test
    fun checkQrStatusScannedNormalizesAvatarAndOptionalFields() = runTest {
        val scanned = gatewayFor(
            """{"code":802,"nickname":"  Alice  ","avatarUrl":"http://p1.music.126.net/a.jpg?param=1"}""",
        ).checkQrStatus("k")
        assertEquals(
            QrLoginStatus.Scanned(
                nickname = "Alice",
                avatarUrl = "https://p1.music.126.net/a.jpg?param=1",
            ),
            scanned,
        )
        assertEquals(
            QrLoginStatus.Scanned(null, null),
            gatewayFor("""{"code":802}""").checkQrStatus("k"),
        )
        assertEquals(
            QrLoginStatus.Scanned(null, null),
            gatewayFor("""{"code":802,"nickname":"   ","avatarUrl":"/a.jpg"}""").checkQrStatus("k"),
        )
    }

    @Test
    fun checkQrStatusConfirmedViaSetCookieIgnoringExpiredAndForeign() = runTest {
        val headers = Headers.build {
            append(HttpHeaders.SetCookie, "MUSIC_U=expired; Domain=.music.163.com; Path=/; Expires=Wed, 01 Jan 2020 00:00:00 GMT")
            append(HttpHeaders.SetCookie, "MUSIC_U=foreign; Domain=example.com; Path=/")
            append(HttpHeaders.SetCookie, "MUSIC_U=good-token; Domain=.music.163.com; Path=/; Max-Age=3600")
            append(HttpHeaders.SetCookie, "__csrf=csrf-token; Path=/")
        }
        val status = gatewayFor("""{"code":803}""", headers).checkQrStatus("k")
        val confirmed = assertIs<QrLoginStatus.Confirmed>(status)
        assertEquals("good-token", confirmed.credential.token)
        assertEquals("csrf-token", confirmed.credential.csrfToken)
    }

    @Test
    fun checkQrStatusConfirmedViaDarwinCombinedSetCookieHeader() = runTest {
        val combined = listOf(
            "__csrf=darwin-csrf; Max-Age=1296000; Expires=Sat, 16 Jan 2027 04:22:00 GMT; Path=/",
            "MUSIC_U=darwin-token; Max-Age=1296000; Expires=Sat, 16 Jan 2027 04:22:00 GMT; Path=/; HTTPOnly",
            "NMTID=00O123; Max-Age=315360000; Expires=Mon, 30 Dec 2036 04:22:00 GMT; Path=/",
        ).joinToString(", ")
        val headers = headersOf(HttpHeaders.SetCookie, combined)
        val status = gatewayFor("""{"code":803}""", headers).checkQrStatus("k")
        val confirmed = assertIs<QrLoginStatus.Confirmed>(status)
        assertEquals("darwin-token", confirmed.credential.token)
        assertEquals("darwin-csrf", confirmed.credential.csrfToken)
    }

    @Test
    fun checkQrStatusConfirmedViaCookieStringFallback() = runTest {
        val headers = headersOf(HttpHeaders.SetCookie, "NMTID=unrelated; Path=/")
        val status = gatewayFor(
            """{"code":803,"cookie":"MUSIC_U=fallback-token; __csrf=fallback-csrf; Path=/; HttpOnly"}""",
            headers,
        ).checkQrStatus("k")
        val confirmed = assertIs<QrLoginStatus.Confirmed>(status)
        assertEquals("fallback-token", confirmed.credential.token)
        assertEquals("fallback-csrf", confirmed.credential.csrfToken)
    }

    @Test
    fun checkQrStatusConfirmedWithoutMusicUThrowsInvalidResponse() = runTest {
        val error = assertFailsWith<DomainError.InvalidResponse> {
            gatewayFor("""{"code":803}""").checkQrStatus("k")
        }
        assertEquals("QR login confirmed without MUSIC_U cookie", error.message)
        assertFailsWith<DomainError.InvalidResponse> {
            gatewayFor("""{"code":803,"cookie":"__csrf=only-csrf"}""").checkQrStatus("k")
        }
    }

    @Test
    fun checkQrStatusUnexpectedAndAuthCodes() = runTest {
        val server = assertFailsWith<DomainError.Server> {
            gatewayFor("""{"code":-460,"msg":"cheating"}""").checkQrStatus("k")
        }
        assertEquals(-460, server.code)
        assertFailsWith<DomainError.AuthenticationRequired> {
            gatewayFor("""{"code":401}""").checkQrStatus("k")
        }
        val server301 = assertFailsWith<DomainError.Server> {
            gatewayFor("""{"code":301,"message":"temporary busy"}""").checkQrStatus("k")
        }
        assertEquals(301, server301.code)
    }
}
