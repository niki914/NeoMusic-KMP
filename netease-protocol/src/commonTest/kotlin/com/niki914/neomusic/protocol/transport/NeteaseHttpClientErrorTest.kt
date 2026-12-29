package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.gateway.NeteaseAccountGateway
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeteaseHttpClientErrorTest {
    private val fixedCred = TEST_CRED

    @Test
    fun errorClassificationMatchesUpstreamForProfileEapiWeapiAndFallback() = runTest {
        val profileCases: List<Triple<String, Int, (DomainError) -> Boolean>> = listOf(
            Triple("""{"code":301}""", 200) { it is DomainError.AuthenticationRequired },
            Triple("""{"code":401}""", 200) { it is DomainError.AuthenticationRequired },
            Triple("""{"code":200,"account":null,"profile":null}""", 200) { it is DomainError.AuthenticationRequired },
            Triple("""{"code":301,"profile":{"unexpected":true}}""", 200) { it is DomainError.AuthenticationRequired },
            Triple("", 401) { it is DomainError.AuthenticationRequired },
            Triple("", 503) { it is DomainError.Http && it.statusCode == 503 },
            Triple("""{"code":460}""", 200) { it is DomainError.Server && it.code == 460 },
            Triple("", 200) { it is DomainError.EmptyResponse && it.statusCode == 200 },
            Triple("""{"code":200}""", 200) { it is DomainError.InvalidResponse },
            Triple("""{"code":200,"profile":null}""", 200) { it is DomainError.InvalidResponse },
            Triple("""{"code":200,"account":{"id":7},"profile":null}""", 200) { it is DomainError.InvalidResponse },
            Triple("""{"code":200,"profile":{"userId":0,"nickname":"invalid"}}""", 200) { it is DomainError.InvalidResponse },
            Triple("""{"code":200,"profile":{"userId":8,"nickname":" "}}""", 200) { it is DomainError.InvalidResponse },
        )
        for ((body, status, check) in profileCases) {
            val err = assertFailsWith<DomainError> { NeteaseAccountGateway(makeTestHttpClient { respond(body, HttpStatusCode.fromValue(status)) }).profile(fixedCred) }
            assertTrue(check(err), "Unexpected error for $status $body: $err")
        }
        for (body in listOf("<html>Unavailable</html>", "{}", """{"code":"200"}""")) {
            assertFailsWith<DomainError.InvalidResponse> { makeTestHttpClient { respond(body) }.eapiRaw("/api/test", credential = fixedCred) }
            assertFailsWith<DomainError.InvalidResponse> { makeTestHttpClient { respond(body) }.weapiRaw("/api/test", credential = fixedCred, retryEmptyResponse = false) }
        }
        for (body in listOf("""{"code":301}""", """{"code":301,"message":null,"msg":"  "}""", """{"code":301,"message":"请先登录。"}""", """{"code":301,"msg":"Session expired"}""", """{"code":401,"message":"专辑暂不支持收藏"}""", """{"code":401,"message":1}""")) {
            assertFailsWith<DomainError.AuthenticationRequired> { makeTestHttpClient { respond(body) }.weapiRaw("/api/test", credential = fixedCred) }
        }
        listOf(
            Triple("""{"code":301,"msg":"专辑暂不支持收藏"}""", 301, "专辑暂不支持收藏"),
            Triple("""{"code":301,"message":" ","msg":"暂时无法收藏"}""", 301, "暂时无法收藏"),
            Triple("""{"code":301,"message":"暂时无法收藏","msg":"请先登录"}""", 301, "暂时无法收藏"),
            Triple("""{"code":301,"message":"登录状态正常，但专辑暂不支持收藏"}""", 301, "登录状态正常，但专辑暂不支持收藏"),
            Triple("""{"code":-460,"message":"primary","msg":"fallback"}""", -460, "primary"),
            Triple("""{"code":-460,"msg":"fallback"}""", -460, "fallback"),
        ).forEach { (body, code, msg) ->
            val err = assertFailsWith<DomainError.Server> { makeTestHttpClient { respond(body) }.weapiRaw("/api/test", credential = fixedCred) }
            assertEquals(code to msg, err.code to err.message)
        }
        val fb1 = NeteaseHttpClient.decodingFallbackError("""{"code":400,"msg":"参数异常"}""".encodeToByteArray()) as DomainError.Server
        assertEquals(400 to "参数异常", fb1.code to fb1.message)
        val fb2 = NeteaseHttpClient.decodingFallbackError("""{"code":200,"message":"服务暂不可用"}""".encodeToByteArray()) as DomainError.Server
        assertEquals(200 to "服务暂不可用", fb2.code to fb2.message)
    }

    @Test
    fun weapiRetriesEmptyResponseThreeTimesAndCancellationPropagates() = runTest {
        val delays = mutableListOf<Long>()
        val paths = mutableListOf<String>()
        val client = makeTestHttpClient(delays = delays) { req ->
            assertEquals(HttpMethod.Post, req.method)
            paths.add(req.url.encodedPath)
            if (paths.size < 3) respond("") else respond("""{"code":200,"ok":true}""")
        }
        assertEquals(200, client.weapiRaw("/api/v3/song/detail", credential = fixedCred)["code"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf("/weapi/v3/song/detail", "/weapi/v3/song/detail", "/weapi/v3/song/detail"), paths)
        assertEquals(listOf(180L, 360L), delays)
        assertEquals(200, assertFailsWith<DomainError.EmptyResponse> { makeTestHttpClient { respond("") }.weapiRaw("/api/test", credential = fixedCred) }.statusCode)
        assertFailsWith<CancellationException> { NeteaseAccountGateway(makeTestHttpClient { throw CancellationException("cancelled") }).profile(fixedCred) }
        val started = CompletableDeferred<Unit>()
        val job = async {
            NeteaseAccountGateway(makeTestHttpClient { started.complete(Unit); CompletableDeferred<Unit>().await(); respond("""{"code":200}""") }).profile(fixedCred)
        }
        started.await()
        job.cancel()
        assertFailsWith<CancellationException> { job.await() }
    }

    @Test
    fun redirectsHandleRelativeQueryGetSwitchCrossOriginStrippingMaxHopsAndClose() = runTest {
        val seen = mutableListOf<Triple<HttpMethod, String, Map<String, String>>>()
        val sameOriginClient = makeTestHttpClient { req ->
            seen.add(Triple(req.method, req.url.toString(), mapOf(
                HttpHeaders.Cookie to req.headers[HttpHeaders.Cookie].orEmpty(),
                HttpHeaders.Referrer to req.headers[HttpHeaders.Referrer].orEmpty(),
            )))
            when (seen.size) {
                1 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "next?a=1#frag"))
                2 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "?b=2"))
                else -> respond("""{"code":200}""")
            }
        }
        assertEquals(200, sameOriginClient.eapiRaw("/api/v1/start", credential = fixedCred)["code"]!!.jsonPrimitive.content.toInt())
        assertEquals(HttpMethod.Post, seen[0].first)
        assertEquals(HttpMethod.Get, seen[1].first)
        assertEquals("https://interface.music.163.com/eapi/v1/next?a=1#frag", seen[1].second)
        assertEquals(HttpMethod.Get, seen[2].first)
        assertEquals("https://interface.music.163.com/eapi/v1/next?b=2", seen[2].second)

        val crossOrigin = mutableListOf<HttpRequestData>()
        val unauthClient = makeTestHttpClient { req ->
            crossOrigin.add(req)
            if (crossOrigin.size == 1) {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.example/dest"))
            } else respond("""{"code":200}""")
        }
        unauthClient.eapiRaw("/api/test", credential = null)
        assertEquals(2, crossOrigin.size)
        assertEquals(HttpMethod.Get, crossOrigin[1].method)
        assertNull(crossOrigin[1].headers[HttpHeaders.Cookie])
        assertNull(crossOrigin[1].headers[HttpHeaders.Origin])
        assertNull(crossOrigin[1].headers[HttpHeaders.Referrer])

        var post307Calls = 0
        val cross307Client = makeTestHttpClient { req ->
            post307Calls++
            if (req.url.host == "interface.music.163.com") {
                respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://other.example/post"))
            } else respond("""{"code":200}""")
        }
        assertEquals(307, assertFailsWith<DomainError.Http> { cross307Client.eapiRaw("/api/test", credential = null) }.statusCode)
        assertEquals(1, post307Calls)

        var hops = 0
        val loopClient = makeTestHttpClient { req ->
            hops++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/eapi/hop/$hops"))
        }
        assertEquals(302, assertFailsWith<DomainError.Http> { loopClient.eapiRaw("/api/hop/0", credential = fixedCred) }.statusCode)
        assertEquals(6, hops)

        val externalEngine = MockEngine { respond("""{"code":200}""") }
        val closable = NeteaseHttpClient(engine = externalEngine)
        closable.close()
        closable.close()
        assertTrue(externalEngine.isActive)
        externalEngine.close()
    }
}
