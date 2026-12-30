package com.niki914.neomusic.protocol.lyrics

import com.niki914.neomusic.domain.lyrics.LyricsDocumentParser
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AmllAndLyricsGatewayTest {
    private val testCred = AuthCredential("test-token", "test-csrf")

    private val sampleTtml = """
        <tt xmlns="http://www.w3.org/ns/ttml" itunes:timing="Word" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
          <body><div>
            <p begin="1.000" end="2.000"><span begin="1.000" end="1.400">春</span><span begin="1.400" end="2.000">风</span></p>
          </div></body>
        </tt>
    """.trimIndent()

    private val nightTtml = """
        <tt xmlns="http://www.w3.org/ns/ttml" itunes:timing="Word" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
          <body><div>
            <p begin="1.000" end="2.000"><span begin="1.000" end="1.500">夜</span><span begin="1.500" end="2.000">曲</span></p>
          </div></body>
        </tt>
    """.trimIndent()

    private val lineOnlyTtml = """
        <tt xmlns="http://www.w3.org/ns/ttml">
          <body><div><p begin="1.000" end="2.000">只有逐行</p></div></body>
        </tt>
    """.trimIndent()

    private fun jsonGateway(replies: List<String>): NeteaseLyricsGateway {
        var index = 0
        val engine = MockEngine {
            val body = replies[index++]
            respond(
                content = body,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        return NeteaseLyricsGateway(NeteaseHttpClient(engine = engine))
    }

    @Test
    fun serviceResponseKeepsSpacesAndRests() = runTest {
        val gateway = jsonGateway(
            listOf("""{"code":200,"lrc":{"lyric":"[00:01]春 风"},"yrc":{"lyric":"[1000,900](1000,150,0)春(1500,400,0)风"}}"""),
        )
        val response = gateway.fetchRawLyrics(1L, testCred)
        val doc = LyricsDocumentParser.merge(response.original, response.translation)
        val line = doc.lines.first()
        assertEquals("春 风", line.text)
        assertEquals(line.text, line.words.joinToString("") { it.text })
        assertEquals(listOf(1.0, 1.5), line.words.map { it.startSeconds })
        assertEquals(1.15, line.words.first().endSeconds)
    }

    @Test
    fun legacyServiceFallbackAndAuthErrorDoesNotFallback() = runTest {
        val fallbackGateway = jsonGateway(
            listOf("""{"code":404}""", """{"code":200,"lrc":{"lyric":"[00:01]春风"}}"""),
        )
        val response = fallbackGateway.fetchRawLyrics(1L, testCred)
        assertEquals("[00:01]春风", response.original)
        assertNull(response.timingChecked)
        assertNull(response.timingVersion)
        assertEquals(emptyList(), LyricsDocumentParser.parse(response.original).lines.first().words)

        var requests = 0
        val authEngine = MockEngine {
            requests++
            respond(
                content = """{"code":301}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val authGateway = NeteaseLyricsGateway(NeteaseHttpClient(engine = authEngine))
        assertFailsWith<DomainError.AuthenticationRequired> {
            authGateway.fetchRawLyrics(1L, testCred)
        }
        assertEquals(1, requests)
    }

    @Test
    fun serviceResponsePreservesTranslationsAcrossLrcAndYrcClocks() = runTest {
        val gateway = jsonGateway(
            listOf(
                """{"code":200,"lrc":{"lyric":"[00:01.00]Hello\n[00:03.20]I'm fine!"},"yrc":{"lyric":"[1000,600](1000,600,0)Hello\n[4000,900](4000,400,0)I'm (4400,500,0)fine!"},"tlyric":{"lyric":"[00:01.00]你好\n[00:03.20]我很好"},"ytlrc":{"lyric":"[00:01.000]你好(Y)\n[00:04.000]我很好(Y)"}}""",
                """{"code":200,"lrc":{"lyric":"[00:01.00]Hello\n[00:03.20]I'm fine!"},"yrc":{"lyric":"[1000,600](1000,600,0)Hello\n[4000,900](4000,400,0)I'm (4400,500,0)fine!"},"ytlrc":{"lyric":"[00:01.000]你好\n[00:04.000]我很好"}}""",
                """{"code":200,"lrc":{"lyric":"[01:53.21][00:17.23]First phrase Second phrase\n[02:01.16][00:25.12]Third phrase Fourth phrase"},"yrc":{"lyric":"[17210,1500](17210,700,0)First (17910,800,0)phrase\n[20710,1500](20710,700,0)Second (21410,800,0)phrase\n[25210,1500](25210,700,0)Third (25910,800,0)phrase\n[28210,1500](28210,700,0)Fourth (28910,800,0)phrase"},"tlyric":{"lyric":"[00:17.23]第一句与第二句"},"ytlrc":{"lyric":"[00:17.210]第一句\n[00:20.710]第二句\n[00:25.210]第三句\n[00:28.210]第四句"}}""",
                """{"code":200,"lrc":{"lyric":"[01:53.21][00:17.65]First phrase Second phrase"},"yrc":{"lyric":"[17210,1500](17210,700,0)First (17910,800,0)phrase\n[20710,1500](20710,700,0)Second (21410,800,0)phrase\n[25210,1500](25210,700,0)Third (25910,800,0)phrase\n[28210,1500](28210,700,0)Fourth (28910,800,0)phrase"},"tlyric":{"lyric":"[00:17.65]第一句译文\n[00:25.60]第三句译文"}}""",
            ),
        )

        val r1 = gateway.fetchRawLyrics(1L, testCred)
        val d1 = LyricsDocumentParser.merge(r1.original, r1.translation)
        assertTrue(d1.hasWordTimings)
        assertEquals(listOf("你好", "我很好"), d1.lines.map { it.translation })

        val r2 = gateway.fetchRawLyrics(2L, testCred)
        val d2 = LyricsDocumentParser.decodeStored(LyricsDocumentParser.storedText(r2.original, r2.translation))
        assertTrue(d2.hasWordTimings)
        assertEquals(listOf("你好", "我很好"), d2.lines.map { it.translation })

        val r3 = gateway.fetchRawLyrics(3L, testCred)
        val d3 = LyricsDocumentParser.merge(r3.original, r3.translation)
        assertTrue(d3.hasWordTimings)
        assertEquals(listOf("第一句", "第二句", "第三句", "第四句"), d3.lines.map { it.translation })

        val r4 = gateway.fetchRawLyrics(4L, testCred)
        val d4 = LyricsDocumentParser.decodeStored(LyricsDocumentParser.storedText(r4.original, r4.translation))
        assertTrue(d4.hasWordTimings)
        assertEquals(listOf("第一句译文", "", "第三句译文", ""), d4.lines.map { it.translation })
    }

    @Test
    fun amllFallbackRespectsPriorityOrderAndMirrorCacheStore() = runTest {
        val requests = mutableListOf<String>()
        val cacheStore = InMemoryAmllLyricsCacheStore()
        val mockEngine = MockEngine { request ->
            val url = request.url.toString()
            requests.add(url)
            when {
                url.contains("primary.test/101.ttml") -> respond("", HttpStatusCode.ServiceUnavailable)
                url.contains("fallback.test/101.ttml") -> respond(sampleTtml, HttpStatusCode.OK)
                url.contains("primary.test/404.ttml") -> respond("", HttpStatusCode.NotFound)
                url.contains("primary.test/202.ttml") -> respond(lineOnlyTtml, HttpStatusCode.OK)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val amll = AmllLyricsClient(
            engine = mockEngine,
            cacheStore = cacheStore,
            mirrorUrlBuilders = listOf(
                { "https://primary.test/$it.ttml" },
                { "https://fallback.test/$it.ttml" },
            ),
        )
        val gateway = NeteaseLyricsGateway(
            client = NeteaseHttpClient(engine = MockEngine { respond("""{"code":200}""") }),
            providers = listOf(amll),
        )

        val officialWordTimed = LyricsDocumentParser.parse("[00:01.00]<00:01.00>官<00:01.50>方<00:02.00>")
        val p1 = gateway.resolveLyricsWithFallback(101L, officialWordTimed, enabled = true)
        assertEquals(officialWordTimed, p1)
        assertTrue(requests.isEmpty())

        val ordinary = LyricsDocumentParser.merge("[00:01.00]春风", "[00:01.10]Spring Breeze", source = "网易云音乐")
        val disabled = gateway.resolveLyricsWithFallback(101L, ordinary, "[00:01.10]Spring Breeze", enabled = false)
        assertEquals(ordinary, disabled)
        assertTrue(requests.isEmpty())

        val p2 = gateway.resolveLyricsWithFallback(101L, ordinary, "[00:01.10]Spring Breeze", enabled = true)
        assertEquals("AMLL 逐词库", p2.source)
        assertTrue(p2.hasWordTimings)
        assertEquals(listOf("春", "风"), p2.lines.first().words.map { it.text })
        assertEquals("Spring Breeze", p2.lines.first().translation)
        assertEquals(2, requests.size)

        val offlineAmll = AmllLyricsClient(
            engine = MockEngine { respond("", HttpStatusCode.InternalServerError) },
            cacheStore = cacheStore,
            mirrorUrlBuilders = emptyList(),
        )
        val cached = offlineAmll.fetchWordTimedLyrics(101L, cachedOnly = true)
        assertEquals(listOf("春", "风"), cached?.lines?.first()?.words?.map { it.text })

        val beforeMiss = requests.size
        assertEquals(ordinary, gateway.resolveLyricsWithFallback(404L, ordinary, enabled = true))
        assertEquals(beforeMiss + 1, requests.size)
        assertEquals(ordinary, gateway.resolveLyricsWithFallback(404L, ordinary, enabled = true))
        assertEquals(beforeMiss + 1, requests.size)

        assertEquals(ordinary, gateway.resolveLyricsWithFallback(202L, ordinary, enabled = true))

        amll.close()
        offlineAmll.close()
    }

    @Test
    fun amllTransientCooldownCancellationAndOfflineReset() = runTest {
        assertEquals(2_000L, AmllLyricsClient.DEFAULT_REQUEST_TIMEOUT_MS)

        var nowMs = 1_700_000_000_000L
        val mutex = Mutex()
        val requests = mutableListOf<String>()
        val hangStarted = CompletableDeferred<Unit>()
        val hangCancelled = CompletableDeferred<Unit>()
        val sharedStarted = CompletableDeferred<Unit>()
        val sharedRelease = CompletableDeferred<Unit>()

        val mockEngine = MockEngine { request ->
            val path = request.url.toString()
            mutex.withLock { requests.add(path) }
            when {
                path.contains("/999.ttml") -> {
                    hangStarted.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        hangCancelled.complete(Unit)
                    }
                }
                path.contains("/888.ttml") -> {
                    sharedStarted.complete(Unit)
                    sharedRelease.await()
                    respond(nightTtml, HttpStatusCode.OK)
                }
                path.contains("/500.ttml") || path.contains("/501.ttml") -> respond("", HttpStatusCode.ServiceUnavailable)
                path.contains("primary.test/600.ttml") -> respond("<html><body>Login Required</body></html>", HttpStatusCode.OK)
                path.contains("fallback.test/600.ttml") -> respond(nightTtml, HttpStatusCode.OK)
                else -> respond(nightTtml, HttpStatusCode.OK)
            }
        }

        val client = AmllLyricsClient(
            engine = mockEngine,
            cacheStore = InMemoryAmllLyricsCacheStore(),
            mirrorUrlBuilders = listOf(
                { "https://primary.test/$it.ttml" },
                { "https://fallback.test/$it.ttml" },
            ),
            clockMillis = { nowMs },
            transientCooldownTtlMs = 180_000L,
        )

        val hangingJob = async { client.fetchWordTimedLyrics(999L) }
        hangStarted.await()
        hangingJob.cancel()
        hangCancelled.await()

        val portalRecovered = client.fetchWordTimedLyrics(600L)
        assertEquals("夜曲", portalRecovered?.lines?.first()?.text)

        val waiter1 = async { client.fetchWordTimedLyrics(888L) }
        sharedStarted.await()
        val waiter2 = async { client.fetchWordTimedLyrics(888L) }
        testScheduler.runCurrent()
        waiter1.cancel()
        sharedRelease.complete(Unit)
        assertNotNull(waiter2.await())
        assertEquals(1, mutex.withLock { requests.count { it.contains("/888.ttml") } })

        val countBeforeFail = mutex.withLock { requests.size }
        assertNull(client.fetchWordTimedLyrics(500L))
        assertEquals(countBeforeFail + 2, mutex.withLock { requests.size })

        nowMs += 60_000L
        assertNull(client.fetchWordTimedLyrics(700L))
        assertEquals(countBeforeFail + 2, mutex.withLock { requests.size })

        assertNull(client.fetchWordTimedLyrics(700L, cachedOnly = true))
        val recoveredAfterOffline = client.fetchWordTimedLyrics(700L, cachedOnly = false)
        assertEquals("夜曲", recoveredAfterOffline?.lines?.first()?.text)

        assertNull(client.fetchWordTimedLyrics(501L))
        val countDuringSecondCooldown = mutex.withLock { requests.size }
        assertNull(client.fetchWordTimedLyrics(701L))
        assertEquals(countDuringSecondCooldown, mutex.withLock { requests.size })

        nowMs += 181_000L
        val recoveredAfterExpiry = client.fetchWordTimedLyrics(701L)
        assertEquals("夜曲", recoveredAfterExpiry?.lines?.first()?.text)

        client.close()
    }

    @Test
    fun amllReturnsNullAfterCloseWithoutHanging() = runTest {
        var requests = 0
        val client = AmllLyricsClient(
            engine = MockEngine {
                requests++
                respond(sampleTtml, HttpStatusCode.OK)
            },
            cacheStore = InMemoryAmllLyricsCacheStore(),
            mirrorUrlBuilders = listOf { "https://primary.test/$it.ttml" },
        )
        client.close()
        assertNull(client.fetchWordTimedLyrics(123L))
        assertEquals(0, requests)
    }

    @Test
    fun amllCompletesWaitersWhenCacheStoreSaveFails() = runTest {
        val failingStore = object : AmllLyricsCacheStore {
            override suspend fun loadHit(trackId: Long): ByteArray? = null
            override suspend fun saveHit(trackId: Long, bytes: ByteArray) {
                throw IllegalStateException("disk full")
            }
            override suspend fun loadMisses(): Map<Long, Long> = emptyMap()
            override suspend fun saveMisses(misses: Map<Long, Long>) {
                throw IllegalStateException("disk full")
            }
        }
        val client = AmllLyricsClient(
            engine = MockEngine { request ->
                if (request.url.toString().contains("/404.ttml")) {
                    respond("", HttpStatusCode.NotFound)
                } else {
                    respond(sampleTtml, HttpStatusCode.OK)
                }
            },
            cacheStore = failingStore,
            mirrorUrlBuilders = listOf { "https://primary.test/$it.ttml" },
        )
        val doc = assertNotNull(client.fetchWordTimedLyrics(101L))
        assertEquals("春风", doc.lines.first().text)
        assertNull(client.fetchWordTimedLyrics(404L))
        client.close()
    }
}
