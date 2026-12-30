package com.niki914.neomusic.feature.infra

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ArtworkLoaderTest {

    private class FakeArtworkCache : ArtworkCachePort {
        override val evictions = MutableSharedFlow<ArtworkEvictionEvent>(extraBufferCapacity = 16)
        val cached = mutableMapOf<Pair<String, String>, String>()
        val fetchCalls = mutableListOf<Triple<String, String, ArtworkDemand>>()
        var fetchBehavior: suspend (String, String, ArtworkDemand) -> String = { url, scope, _ ->
            val path = "/cache/$scope/${url.hashCode()}.jpg"
            cached[scope to url] = path
            path
        }

        override fun cachedUrl(url: String, scope: String): String? = cached[scope to url]
        override fun cachedFilePath(url: String, scope: String): String? = cached[scope to url]
        override suspend fun fetch(
            url: String,
            scope: String,
            demand: ArtworkDemand,
            maxPixelSize: Int,
        ): String {
            fetchCalls.add(Triple(url, scope, demand))
            return fetchBehavior(url, scope, demand)
        }
    }

    @Test
    fun artworkUrlPolicyRewritesNeteaseHostsAndIdentifiesDefaultAvatars() {
        val canonical = "https://p1.music.126.net/abc/123.jpg?param=100y100#top"
        assertEquals(
            "https://p1.music.126.net/abc/123.jpg?param=1024y1024#top",
            ArtworkUrlPolicy.downloadUrl(canonical),
        )
        assertEquals(
            "https://p2.music.126.net/abc/123.jpg?param=400y400",
            ArtworkUrlPolicy.downloadUrl("https://p2.music.126.net/abc/123.jpg", ArtworkUrlPolicy.AVATAR_PIXEL_SIZE),
        )
        assertEquals(
            "https://example.com/a.jpg?x=1",
            ArtworkUrlPolicy.downloadUrl("https://example.com/a.jpg?x=1"),
        )
        assertTrue(ArtworkUrlPolicy.isHttpsUrl(canonical))
        assertFalse(ArtworkUrlPolicy.isHttpsUrl("http://p1.music.126.net/abc/123.jpg"))
        assertTrue(ArtworkUrlPolicy.isDefaultArtistAvatar("https://p1.music.126.net/a/5639395138885805.jpg"))
        assertTrue(ArtworkUrlPolicy.isDefaultArtistAvatar("https://p1.music.126.net/a/18686200114669622.jpg?param=200y200"))
        assertFalse(ArtworkUrlPolicy.isDefaultArtistAvatar(canonical))
    }

    @Test
    fun coalescesSameOrLowerDemandAndSupersedesWithHigherDemand() = runTest {
        val session = SessionScope(this)
        val cache = FakeArtworkCache()
        val gate = CompletableDeferred<String>()
        cache.fetchBehavior = { _, _, _ -> gate.await() }
        val url = "https://p1.music.126.net/cover/1.jpg"
        val loader = ScopedArtworkLoader(
            sessionScope = session,
            scope = this,
            cache = cache,
            scopeProvider = { "owner-1" },
            isReady = { true },
        )

        loader.request(listOf(url), demand = ArtworkDemand.PREFETCH)
        val firstJob = loader.task(url)
        loader.request(listOf(url), demand = ArtworkDemand.PREFETCH)
        assertSame(firstJob, loader.task(url))

        loader.request(listOf(url), demand = ArtworkDemand.FOREGROUND)
        val secondJob = loader.task(url)
        assertNotSame(firstJob, secondJob)

        val bag = SessionTaskBag()
        loader.takePending(bag)
        bag.cancelAll()
        bag.waitForAll()
        loader.close()
    }

    @Test
    fun queuesRequestsUntilReadyThenFlushesInDescendingDemandOrder() = runTest {
        val session = SessionScope(this)
        val cache = FakeArtworkCache()
        var ready = false
        var currentScope: String? = null
        val changed = mutableListOf<Set<String>>()
        val loader = ScopedArtworkLoader(
            sessionScope = session,
            scope = this,
            cache = cache,
            scopeProvider = { currentScope },
            isReady = { ready },
            onChange = { changed.add(it) },
            retryBaseDelayMs = 10L,
            retryMaxDelayMs = 40L,
            maxReadinessAttempts = 20,
        )

        val lowUrl = "https://p1.music.126.net/cover/low.jpg"
        val highUrl = "https://p1.music.126.net/cover/high.jpg"
        loader.request(listOf(lowUrl), demand = ArtworkDemand.PREFETCH)
        loader.request(listOf(highUrl), demand = ArtworkDemand.FOREGROUND)
        loader.request(listOf("http://insecure.example.com/skip.jpg"), demand = ArtworkDemand.FOREGROUND)
        runCurrent()
        assertTrue(cache.fetchCalls.isEmpty())

        ready = true
        currentScope = "owner-2"
        advanceTimeBy(15L)
        advanceUntilIdle()

        assertEquals(2, cache.fetchCalls.size)
        assertEquals(highUrl, cache.fetchCalls[0].first)
        assertEquals(ArtworkDemand.FOREGROUND, cache.fetchCalls[0].third)
        assertEquals(lowUrl, cache.fetchCalls[1].first)
        assertEquals(ArtworkDemand.PREFETCH, cache.fetchCalls[1].third)
        assertEquals(2, changed.size)
        loader.close()
    }

    @Test
    fun evictionEventsNotifyOnlyForMatchingReadyScope() = runTest {
        val session = SessionScope(this)
        val cache = FakeArtworkCache()
        var ready = false
        val notified = mutableListOf<Set<String>>()
        val loader = ScopedArtworkLoader(
            sessionScope = session,
            scope = this,
            cache = cache,
            scopeProvider = { "owner-1" },
            isReady = { ready },
            onChange = { notified.add(it) },
        )
        runCurrent()

        val url = "https://p1.music.126.net/cover/2.jpg"
        cache.evictions.emit(ArtworkEvictionEvent("owner-1", setOf(url)))
        runCurrent()
        assertTrue(notified.isEmpty())

        ready = true
        cache.evictions.emit(ArtworkEvictionEvent("owner-2", setOf(url)))
        runCurrent()
        assertTrue(notified.isEmpty())

        cache.evictions.emit(ArtworkEvictionEvent("owner-1", setOf(url)))
        runCurrent()
        assertEquals(listOf(setOf(url)), notified)
        loader.close()
    }

    @Test
    fun takePendingCancelsActiveAndSupersededTasks() = runTest {
        val session = SessionScope(this)
        val cache = FakeArtworkCache()
        val started = mutableListOf<ArtworkDemand>()
        val cancelled = mutableListOf<ArtworkDemand>()
        cache.fetchBehavior = { _, _, demand ->
            started.add(demand)
            try {
                awaitCancellation()
            } catch (error: CancellationException) {
                cancelled.add(demand)
                throw error
            }
        }
        val url = "https://p1.music.126.net/cover/3.jpg"
        val loader = ScopedArtworkLoader(
            sessionScope = session,
            scope = this,
            cache = cache,
            scopeProvider = { "owner-1" },
            isReady = { true },
        )

        loader.request(listOf(url), demand = ArtworkDemand.PREFETCH)
        runCurrent()
        loader.request(listOf(url), demand = ArtworkDemand.FOREGROUND)
        runCurrent()
        assertEquals(listOf(ArtworkDemand.PREFETCH, ArtworkDemand.FOREGROUND), started)

        val bag = SessionTaskBag()
        loader.takePending(bag)
        bag.cancelAll()
        bag.waitForAll()

        assertEquals(setOf(ArtworkDemand.PREFETCH, ArtworkDemand.FOREGROUND), cancelled.toSet())
        loader.close()
    }
}
