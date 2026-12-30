package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.feature.persistence.createInMemoryTestDatabase
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseArtistStoreDetailAndPortraitTest {

    @Test
    fun freshnessTtlOf300SecondsIsEnforced() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            val clock = MutableClock(nowMs = 1_000_000L)
            val catalog = FakeArtistCatalogGateway()
            val pageCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs })
            val portraitCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs })
            val store = NeteaseArtistStore(catalog, FakeArtistWriteGateway(), pageCache, portraitCache, backgroundScope, clock = clock)
            try {
                store.activate(artistTestSession, refresh = false)

                store.loadArtistSongs(42L)
                assertEquals(1, catalog.artistDetailCalls)

                clock.nowMs += 299_999L
                store.loadArtistSongs(42L)
                assertEquals(1, catalog.artistDetailCalls)

                clock.nowMs += 1L
                store.loadArtistSongs(42L)
                assertEquals(2, catalog.artistDetailCalls)
            } finally {
                store.shutdownForTest()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun trackIndexRefCountsAndColdRestoreMatchesArtistAndAlbumPages() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val clock = MutableClock()
            val sharedTrackArtist = Track(500L, "Shared", "A", "Alb", durationSeconds = 120.0, trackNumber = 1, discNumber = 1)
            val sharedTrackAlbum = Track(500L, "Shared Album", "A", "Alb", durationSeconds = 120.0, trackNumber = 2, discNumber = 1)
            val catalog = FakeArtistCatalogGateway().apply {
                artistDetailHandler = { id, _ -> ArtistDetail(ArtistRef(id, "A"), "", listOf(sharedTrackArtist)) }
                albumDetailHandler = { id, _ -> AlbumDetail(Album(id, "Alb", "A", artists = listOf(ArtistRef(1L, "A"))), listOf(sharedTrackAlbum)) }
            }
            val firstDb = openDatabase()
            try {
                val pageCache = RoomPageCacheStore(firstDb.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs })
                val portraitCache = RoomPageCacheStore(firstDb.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs })
                val store = NeteaseArtistStore(catalog, FakeArtistWriteGateway(), pageCache, portraitCache, backgroundScope, clock = clock)
                try {
                    store.activate(artistTestSession, refresh = false)
                    store.loadArtistSongs(10L)
                    store.loadAlbum(20L)
                    assertNotNull(store.cachedTrack(500L))
                    store.waitForCacheWrites()

                    catalog.artistDetailHandler = { id, _ -> ArtistDetail(ArtistRef(id, "A"), "", emptyList()) }
                    store.loadArtistSongs(10L, force = true)
                    assertEquals("Shared Album", store.cachedTrack(500L)?.title)
                } finally {
                    store.shutdownForTest()
                }
            } finally {
                firstDb.close()
            }

            val secondDb = openDatabase()
            try {
                val pageCache = RoomPageCacheStore(secondDb.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs })
                val portraitCache = RoomPageCacheStore(secondDb.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs })
                val reloaded = NeteaseArtistStore(catalog, FakeArtistWriteGateway(), pageCache, portraitCache, backgroundScope, clock = clock)
                try {
                    reloaded.activate(artistTestSession, refresh = false)
                    val restored = reloaded.restoreCachedTracks(setOf(500L))
                    assertEquals(1, restored.size)
                    assertEquals(500L, restored.first().id)
                } finally {
                    reloaded.shutdownForTest()
                }
            } finally {
                secondDb.close()
            }
        }
    }

    @Test
    fun portraitQueueIsLifoAndAppliesRateLimitBackoffSchedule() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            val clock = MutableClock(nowMs = 10_000L)
            val catalog = FakeArtistCatalogGateway()
            val artworkCache = FakeArtworkCache()
            val release = CompletableDeferred<Unit>()
            catalog.artistPortraitHandler = { id, _ ->
                if (id in 1L..4L) release.await()
                "https://p1.music.126.net/p-$id.jpg"
            }
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            val pageCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs }, ioDispatcher = ioDispatcher)
            val portraitCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs }, ioDispatcher = ioDispatcher)
            val store = NeteaseArtistStore(catalog, FakeArtistWriteGateway(), pageCache, portraitCache, backgroundScope, artworkCache = artworkCache, clock = clock)
            try {
                store.activate(artistTestSession, refresh = false)

                val jobs = (1L..7L).map { id -> async { store.prepareLibraryPortrait(id) } }
                advanceUntilIdle()
                val reprioritize = async { store.prepareLibraryPortrait(5L) }
                advanceUntilIdle()
                release.complete(Unit)
                jobs.forEach { it.await() }
                reprioritize.await()
                advanceUntilIdle()

                assertEquals(listOf(5L, 7L, 6L), catalog.portraitCallOrder.drop(4))
                assertEquals(400, artworkCache.fetchedMaxPixels["https://p1.music.126.net/p-5.jpg"])

                catalog.portraitCallOrder.clear()
                catalog.artistPortraitHandler = { _, _ -> throw DomainError.Server(-460) }
                store.prepareLibraryPortrait(100L)
                assertEquals(listOf(100L), catalog.portraitCallOrder)
                clock.nowMs += 4_999L
                store.prepareLibraryPortrait(101L)
                assertEquals(listOf(100L), catalog.portraitCallOrder)
                clock.nowMs += 1L
                store.prepareLibraryPortrait(101L)
                assertEquals(listOf(100L, 101L), catalog.portraitCallOrder)

                clock.nowMs += 14_999L
                store.prepareLibraryPortrait(102L)
                assertEquals(listOf(100L, 101L), catalog.portraitCallOrder)
                clock.nowMs += 1L
                store.prepareLibraryPortrait(102L)
                assertEquals(listOf(100L, 101L, 102L), catalog.portraitCallOrder)

                catalog.artistPortraitHandler = { id, _ -> "https://p1.music.126.net/ok-$id.jpg" }
                clock.nowMs += 30_000L
                store.prepareLibraryPortrait(103L)
                assertEquals("https://p1.music.126.net/ok-103.jpg", store.currentState.portraitMetadata[103L]?.url)
            } finally {
                store.shutdownForTest()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun portraitQueueSessionResetCompletesWaitersWithoutHanging() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            val gate = CompletableDeferred<Unit>()
            val catalog = FakeArtistCatalogGateway().apply {
                artistPortraitHandler = { _, _ ->
                    gate.await()
                    "https://p1.music.126.net/never.jpg"
                }
            }
            val pageCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES)
            val portraitCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS)
            val store = NeteaseArtistStore(catalog, FakeArtistWriteGateway(), pageCache, portraitCache, backgroundScope)
            try {
                store.activate(artistTestSession, refresh = false)

                val waiter = async { store.prepareLibraryPortrait(99L) }
                advanceUntilIdle()
                store.invalidate()
                waiter.await()
                assertFalse(store.currentState.isReady)
                assertNull(store.currentState.userId)
                assertTrue(store.currentState.portraitMetadata.isEmpty())
            } finally {
                store.shutdownForTest()
            }
        } finally {
            db.close()
        }
    }
}
