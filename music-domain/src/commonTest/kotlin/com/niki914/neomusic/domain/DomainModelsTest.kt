package com.niki914.neomusic.domain

import com.niki914.neomusic.domain.model.*
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

class DomainModelsTest {
    @Test
    fun audioQualityFallbacksMatchHierarchy() {
        assertEquals(listOf(AudioQuality.STANDARD), AudioQuality.STANDARD.fallbacks)
        assertEquals(listOf(AudioQuality.HIGH, AudioQuality.STANDARD), AudioQuality.HIGH.fallbacks)
        assertEquals(listOf(AudioQuality.LOSSLESS, AudioQuality.HIGH, AudioQuality.STANDARD), AudioQuality.LOSSLESS.fallbacks)
        assertEquals(
            listOf(AudioQuality.HI_RES, AudioQuality.LOSSLESS, AudioQuality.HIGH, AudioQuality.STANDARD),
            AudioQuality.HI_RES.fallbacks,
        )
    }

    @Test
    fun playbackStreamContentVersionRequiresChecksum() {
        val without = PlaybackStream("https://example.com/a.mp3", 1L, AudioQuality.HIGH)
        assertNull(without.contentVersion)
        assertEquals("lossless:abc123", without.copy(quality = AudioQuality.LOSSLESS, checksum = "abc123").contentVersion)
    }

    @Test
    fun playlistManageableAndOfficialChartRules() {
        val owned = Playlist(1L, "My Mix", "Alice", 42L, trackCount = 10, isFavorites = false, isSubscribed = false, specialType = 0)
        assertTrue(owned.isManageable(42L))
        assertFalse(owned.isManageable(99L))
        assertFalse(owned.copy(isFavorites = true).isManageable(42L))
        assertFalse(owned.copy(isSubscribed = true).isManageable(42L))
        assertFalse(owned.copy(specialType = 5).isManageable(42L))
        assertFalse(owned.copy(specialType = null).isManageable(42L))
        assertTrue(owned.copy(specialType = 10).isOfficialChart)
        assertTrue(owned.copy(creator = "网易云音乐", title = "热歌榜").isOfficialChart)
        assertTrue(owned.copy(creator = "NeoMusic 官方", title = "飙升排行榜").isOfficialChart)
        assertFalse(owned.copy(creator = "Alice", title = "热歌榜").isOfficialChart)
        assertFalse(owned.copy(creator = "网易云音乐", title = "周末听歌").isOfficialChart)
    }

    @Test
    fun shouldReconcileWriteCoversAllErrorVariants() {
        val nonReconcile = listOf(
            CancellationException("cancelled"),
            DomainError.AuthenticationRequired,
            DomainError.RequestEncoding(),
            DomainError.CredentialStoreFailure(-25300),
            DomainError.InvalidSavedSession,
            DomainError.Unavailable(),
            DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE),
            DomainError.PartialTrackWrite(listOf(1L), listOf(2L), listOf(3L), RuntimeException("boom")),
            DomainError.Network(-1009, isTransient = false),
            DomainError.Http(404),
            DomainError.Server(400),
            IllegalStateException("other"),
        )
        nonReconcile.forEach { assertFalse(DomainErrorPolicy.shouldReconcileWrite(it), "Expected false for $it") }

        val reconcile = listOf(
            DomainError.EmptyResponse(200),
            DomainError.InvalidResponse("bad json"),
            DomainError.Network(-1001, isTransient = true),
            DomainError.Http(408),
            DomainError.Http(500),
            DomainError.Http(503),
            DomainError.Server(408),
            DomainError.Server(502),
        )
        reconcile.forEach { assertTrue(DomainErrorPolicy.shouldReconcileWrite(it), "Expected true for $it") }
    }

    @Test
    fun paginationRunnerDeduplicatesStopsAndRejectsStalls() {
        val offsets = mutableListOf<Int>()
        val items = runSuspend {
            PaginationRunner.collect(id = { it.id }) { offset ->
                offsets.add(offset)
                when (offset) {
                    0 -> PageResult(listOf(track(1), track(2), track(2)), hasMore = true, advance = 2)
                    2 -> PageResult(listOf(track(2), track(3)), hasMore = false, advance = 2)
                    else -> error("unexpected offset $offset")
                }
            }
        }
        assertEquals(listOf(0, 2), offsets)
        assertEquals(listOf(1L, 2L, 3L), items.map { it.id })

        val emptyAfterFirst = runSuspend {
            PaginationRunner.collect(id = { it.id }) { offset ->
                if (offset == 0) PageResult(listOf(track(1)), hasMore = true, advance = 1)
                else PageResult(emptyList(), hasMore = true, advance = 1)
            }
        }
        assertEquals(listOf(1L), emptyAfterFirst.map { it.id })

        assertFailsWith<DomainError.InvalidResponse> {
            runSuspend {
                PaginationRunner.collect(id = { it.id }) { PageResult(listOf(track(1)), hasMore = true, advance = 1) }
            }
        }
        assertFailsWith<DomainError.InvalidResponse> {
            runSuspend {
                PaginationRunner.collect(id = { it.id }) { PageResult(listOf(track(1)), hasMore = true, advance = 0) }
            }
        }
        val cancelled = Job().apply { cancel() }
        assertFailsWith<CancellationException> {
            runSuspend(cancelled) {
                PaginationRunner.collect<Track>(id = { it.id }) { PageResult(emptyList(), hasMore = false, advance = 0) }
            }
        }
    }

    @Test
    fun authCredentialNormalizesOnConstructionAndCopy() {
        val cred = AuthCredential(" tok ", "   ")
        assertEquals("tok", cred.token)
        assertNull(cred.csrfToken)
        assertEquals(cred, AuthCredential.normalized("tok", null))
        assertEquals(cred.hashCode(), AuthCredential("tok").hashCode())
        assertEquals("csrf", cred.copy(csrfToken = " csrf ").csrfToken)
        assertFailsWith<DomainError.AuthenticationRequired> { AuthCredential("   ", "abc") }
        assertFailsWith<DomainError.AuthenticationRequired> { cred.copy(token = "  ") }
        val described = AuthCredential("secret-token", "secret-csrf").toString()
        assertFalse(described.contains("secret-token"))
        assertFalse(described.contains("secret-csrf"))
    }

    @Test
    fun domainErrorsUseValueEquality() {
        assertEquals(DomainError.Http(404), DomainError.Http(404))
        assertEquals(DomainError.Http(404).hashCode(), DomainError.Http(404).hashCode())
        assertEquals("HTTP 404", DomainError.Http(404).message)
        assertEquals("HTTP 404", DomainError.Http(404, null).message)
        assertNotEquals(DomainError.Http(404), DomainError.Http(500))
        assertEquals(DomainError.EmptyResponse(200), DomainError.EmptyResponse(200))
        assertEquals(DomainError.Server(-460), DomainError.Server(-460))
        assertEquals(DomainError.Network(-1001, "timeout", true, RuntimeException("a")),
            DomainError.Network(-1001, "timeout", true, RuntimeException("b")))
        assertEquals(DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE),
            DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE))
    }

    private fun track(id: Long) = Track(id, "T$id", "A$id", "Al$id", durationSeconds = 180.0)

    private fun <T> runSuspend(context: CoroutineContext = EmptyCoroutineContext, block: suspend () -> T): T {
        var outcome: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context: CoroutineContext = context
            override fun resumeWith(result: Result<T>) { outcome = result }
        })
        return requireNotNull(outcome) { "Coroutine suspended unexpectedly" }.getOrThrow()
    }
}
