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
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.saveJson
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseArtistStoreSubscriptionsTest {

    @Test
    fun albumLibraryAdditionsRecordsBaselineThenStampsAndPrunes() {
        val initial = AlbumLibraryAdditions()
        val afterBaseline = initial.observe(previous = emptyList(), current = listOf(1L, 2L), nowMs = 1_000L)
        assertTrue(afterBaseline.baselineRecorded)
        assertNull(afterBaseline.dateMs(1L))
        assertNull(afterBaseline.dateMs(2L))

        val afterAdd = afterBaseline.observe(previous = listOf(1L, 2L), current = listOf(1L, 3L), nowMs = 2_000L)
        assertNull(afterAdd.dateMs(1L))
        assertNull(afterAdd.dateMs(2L))
        assertEquals(2_000L, afterAdd.dateMs(3L))

        val stamped = afterAdd.stamp(4L, 3_000L)
        assertEquals(3_000L, stamped.dateMs(4L))
        val pruned = stamped.observe(previous = listOf(1L, 3L, 4L), current = listOf(3L), nowMs = 4_000L)
        assertEquals(2_000L, pruned.dateMs(3L))
        assertNull(pruned.dateMs(4L))
    }

    @Test
    fun subscriptionWritesTrustServerSuccessOverStaleListCache() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            val clock = MutableClock()
            val catalog = FakeArtistCatalogGateway()
            val writer = FakeArtistWriteGateway()
            val listGate = CompletableDeferred<Unit>()
            val listStarted = CompletableDeferred<Unit>()
            catalog.subscribedArtistsHandler = {
                listStarted.complete(Unit)
                listGate.await()
                emptyList()
            }
            catalog.artistDetailHandler = { id, _ ->
                ArtistDetail(ArtistRef(id, "KAF", "https://p1.music.126.net/kaf.jpg"), "", emptyList())
            }
            catalog.albumDetailHandler = { id, _ ->
                AlbumDetail(
                    Album(id, "Observation", "KAF", "https://p1.music.126.net/obs.jpg", artists = listOf(ArtistRef(77L, "KAF"))),
                    emptyList(),
                )
            }
            val pageCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs })
            val portraitCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs })
            val store = NeteaseArtistStore(catalog, writer, pageCache, portraitCache, backgroundScope, clock = clock)
            try {
                store.activate(artistTestSession, refresh = false)
                assertEquals(1L, store.currentState.userId)
                assertTrue(store.currentState.isReady)

                val refreshJob = launch { store.refresh(force = true) }
                listStarted.await()

                store.setArtistSubscribed(77L, true)
                assertEquals(77L, store.currentState.subscribedArtists.firstOrNull()?.id)
                assertEquals("KAF", store.currentState.subscribedArtists.firstOrNull()?.name)

                store.setAlbumSubscribed(88L, true)
                assertEquals(88L, store.currentState.subscribedAlbums.firstOrNull()?.id)
                assertEquals("Observation", store.currentState.subscribedAlbums.firstOrNull()?.title)
                assertEquals(clock.nowMs, store.albumAddedAtMs(88L))

                listGate.complete(Unit)
                refreshJob.join()

                assertTrue(store.currentState.isArtistSubscribed(77L))
                assertEquals("KAF", store.currentState.subscribedArtists.firstOrNull()?.name)
            } finally {
                store.shutdownForTest()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun uncachedSubscriptionNeverInsertsOrPersistsBlankRowAcrossColdRestart() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val clock = MutableClock()
            val catalog = FakeArtistCatalogGateway().apply {
                subscribedArtistsHandler = { emptyList() }
                subscribedAlbumsHandler = { emptyList() }
                artistDetailHandler = { _, _ -> throw DomainError.Server(500) }
                albumDetailHandler = { _, _ -> throw DomainError.Server(500) }
            }
            val writer = FakeArtistWriteGateway()

            val firstDb = openDatabase()
            try {
                val pageCache = RoomPageCacheStore(firstDb.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs })
                val portraitCache = RoomPageCacheStore(firstDb.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs })
                val store = NeteaseArtistStore(catalog, writer, pageCache, portraitCache, backgroundScope, clock = clock)
                try {
                    store.activate(artistTestSession, refresh = false)
                    store.setArtistSubscribed(77L, true)
                    store.setAlbumSubscribed(88L, true)
                    store.waitForCacheWrites()

                    assertTrue(store.currentState.subscribedArtists.isEmpty())
                    assertTrue(store.currentState.subscribedAlbums.isEmpty())
                    assertTrue(store.currentState.isArtistSubscribed(77L))
                    assertTrue(store.currentState.isAlbumSubscribed(88L))
                    assertTrue(77L in store.currentState.unhydratedSubscribedArtistIds)
                    assertTrue(88L in store.currentState.unhydratedSubscribedAlbumIds)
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
                val reloaded = NeteaseArtistStore(catalog, writer, pageCache, portraitCache, backgroundScope, clock = clock)
                try {
                    reloaded.activate(artistTestSession, refresh = false)
                    assertTrue(reloaded.currentState.subscribedArtists.isEmpty())
                    assertTrue(reloaded.currentState.subscribedAlbums.isEmpty())
                } finally {
                    reloaded.shutdownForTest()
                }
            } finally {
                secondDb.close()
            }
        }
    }

    @Test
    fun coldStartRestoreFiltersBlankRowsAndClearsStaleAlbumTimestamps() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            val clock = MutableClock(nowMs = 1_000_000L)
            val pageCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs })
            val portraitCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs })
            pageCache.saveJson(
                scope = "1",
                key = NeteaseArtistStore.SUBSCRIPTIONS_KEY,
                value = ArtistSubscriptionsDto(
                    artists = listOf(ArtistRef(1L, "   ").toDto(), ArtistRef(2L, "Valid").toDto()),
                    albums = listOf(Album(10L, "NoCredits", "A", artists = null).toDto()),
                    refreshedAtMs = mapOf(
                        "subscriptions:artists" to clock.nowMs,
                        "subscriptions:albums" to clock.nowMs,
                    ),
                ),
                json = FeatureJson,
            )
            pageCache.saveJson(
                scope = "1",
                key = "album:10",
                value = AlbumPageDto(
                    detail = AlbumDetail(
                        album = Album(10L, "NoCredits", "A", artists = listOf(ArtistRef(2L, "Valid"))),
                        tracks = listOf(Track(100L, "T1", "A", "NoCredits", durationSeconds = 100.0, trackNumber = null, discNumber = null)),
                    ).toDto(),
                    refreshedAtMs = clock.nowMs,
                ),
                json = FeatureJson,
            )
            val catalog = FakeArtistCatalogGateway().apply {
                subscribedArtistsHandler = { listOf(ArtistRef(2L, "Valid")) }
                subscribedAlbumsHandler = { listOf(Album(10L, "WithCredits", "A", artists = listOf(ArtistRef(2L, "Valid")))) }
                albumDetailHandler = { id, _ ->
                    AlbumDetail(
                        album = Album(id, "WithCredits", "A", artists = listOf(ArtistRef(2L, "Valid"))),
                        tracks = listOf(Track(100L, "T1", "A", "WithCredits", durationSeconds = 100.0, trackNumber = 1, discNumber = 1)),
                    )
                }
            }
            val store = NeteaseArtistStore(catalog, FakeArtistWriteGateway(), pageCache, portraitCache, backgroundScope, clock = clock)
            try {
                store.activate(artistTestSession, refresh = true)

                assertEquals(1, catalog.subscribedArtistsCalls)
                assertEquals(1, catalog.subscribedAlbumsCalls)
                store.loadAlbum(10L, force = false)
                assertEquals(1, catalog.albumDetailCalls)
            } finally {
                store.shutdownForTest()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun writeErrorReconciliationAndAuthGuard() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            val clock = MutableClock()
            val catalog = FakeArtistCatalogGateway()
            val writer = FakeArtistWriteGateway()
            val pageCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PAGES, clockMillis = { clock.nowMs })
            val portraitCache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = { clock.nowMs })
            val store = NeteaseArtistStore(catalog, writer, pageCache, portraitCache, backgroundScope, clock = clock)
            try {
                store.activate(null, refresh = false)
                assertNull(store.currentState.userId)
                assertTrue(store.currentState.isReady)
                assertFailsWith<DomainError.AuthenticationRequired> {
                    store.setArtistSubscribed(5L, true)
                }

                store.activate(artistTestSession, refresh = false)
                assertEquals(1L, store.currentState.userId)
                assertTrue(store.currentState.isReady)
                writer.artistSubHandler = { _, _, _ -> throw DomainError.Network(code = -1, isTransient = true) }
                catalog.subscribedArtistsHandler = { listOf(ArtistRef(5L, "Reconciled")) }
                store.setArtistSubscribed(5L, true)
                assertTrue(store.currentState.isArtistSubscribed(5L))
                assertEquals("Reconciled", store.currentState.subscribedArtists.first().name)

                catalog.subscribedArtistsHandler = { emptyList() }
                assertFailsWith<DomainError.Network> {
                    store.setArtistSubscribed(6L, true)
                }
                assertFalse(store.currentState.isArtistSubscribed(6L))
                assertTrue("write:true:6" in store.currentState.errors)

                val beforeNonReconcilable = catalog.subscribedArtistsCalls
                writer.artistSubHandler = { _, _, _ -> throw DomainError.Server(400, "Bad request") }
                assertFailsWith<DomainError.Server> {
                    store.setArtistSubscribed(7L, true)
                }
                assertEquals(beforeNonReconcilable, catalog.subscribedArtistsCalls)
            } finally {
                store.shutdownForTest()
            }
        } finally {
            db.close()
        }
    }
}
