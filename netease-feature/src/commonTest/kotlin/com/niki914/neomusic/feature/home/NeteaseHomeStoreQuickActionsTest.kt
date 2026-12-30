package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeQuickActionResult
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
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
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseHomeStoreQuickActionsTest {
    @Test
    fun similarSongStationSingleSeedHop2Cap14MultiSeedSkipsHop2AndEmptyFallsBack() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val db = openDatabase()
            try {
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME)

                val singleGateway = FakeHomeCatalogGateway().apply {
                    val simiMap = mapOf(
                        101L to listOf(201L, 202L, 203L, 204L, 205L),
                        201L to listOf(301L, 302L, 303L, 304L, 305L),
                        202L to listOf(201L, 401L, 402L, 403L, 404L, 405L),
                    )
                    similarTracksHandler = { id, _, _ -> simiMap[id].orEmpty().map { testTrack(it) } }
                }
                val singleStore = NeteaseHomeStore(singleGateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                singleStore.activate(testSession(7L), refresh = false)
                val singleTracks = singleStore.performSimilarSongStation("card-single", listOf(101L))
                assertEquals(
                    listOf(101L, 201L, 202L, 203L, 204L, 205L, 301L, 401L, 302L, 402L, 303L, 403L, 304L, 404L),
                    singleTracks.map { it.id },
                )
                assertTrue(singleGateway.similarRoamingFmCalls.isEmpty())
                assertEquals(setOf(101L, 201L, 202L), singleGateway.queriedSimilarTrackIds.toSet())
                singleStore.flush()
                singleStore.close()

                val multiGateway = FakeHomeCatalogGateway().apply {
                    val simiMap = mapOf(
                        101L to listOf(201L, 202L, 203L, 204L, 205L),
                        102L to listOf(301L, 302L, 303L, 304L, 305L),
                    )
                    similarTracksHandler = { id, _, _ -> simiMap[id].orEmpty().map { testTrack(it) } }
                }
                val multiStore = NeteaseHomeStore(multiGateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                multiStore.activate(testSession(7L), refresh = false)
                val multiTracks = multiStore.performSimilarSongStation("card-multi", listOf(101L, 102L))
                assertEquals(
                    listOf(101L, 102L, 201L, 301L, 202L, 302L, 203L, 303L, 204L, 304L, 205L, 305L),
                    multiTracks.map { it.id },
                )
                assertTrue(multiGateway.similarRoamingFmCalls.isEmpty())
                assertEquals(setOf(101L, 102L), multiGateway.queriedSimilarTrackIds.toSet())
                multiStore.flush()
                multiStore.close()

                val obscureGateway = FakeHomeCatalogGateway().apply {
                    similarTracksHandler = { _, _, _ -> emptyList() }
                    similarRoamingFmHandler = { _, _, _, _ -> listOf(testTrack(801L), testTrack(802L)) }
                }
                val obscureStore = NeteaseHomeStore(obscureGateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                obscureStore.activate(testSession(7L), refresh = false)
                val obscureTracks = obscureStore.performSimilarSongStation("card-obscure", listOf(999L))
                assertEquals(listOf(999L, 801L, 802L), obscureTracks.map { it.id })
                assertEquals(listOf(SimilarRoamingSourceType.SONG to listOf(999L)), obscureGateway.similarRoamingFmCalls)
                obscureStore.flush()
                obscureStore.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun nextSimilarRoamingTracksForSongBatchesRelaysIgnoresTransientErrorsAndNeverCallsFm() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val db = openDatabase()
            try {
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME)
                val gateway = FakeHomeCatalogGateway().apply {
                    similarTracksHandler = { id, _, _ ->
                        when (id) {
                            201L, 202L, 203L -> listOf(101L, 102L, 201L).map { testTrack(it) }
                            204L -> throw DomainError.Server(500, "transient")
                            205L -> (401L..410L).map { testTrack(it) }
                            206L -> (501L..510L).map { testTrack(it) }
                            else -> emptyList()
                        }
                    }
                }
                val store = NeteaseHomeStore(gateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                store.activate(testSession(7L), refresh = false)
                val nextTracks = store.nextSimilarRoamingTracks(
                    sourceType = SimilarRoamingSourceType.SONG,
                    sourceIds = listOf(101L),
                    relaySeedIds = listOf(201L, 202L, 203L, 204L, 205L, 206L),
                    excluding = setOf(101L, 102L, 201L, 202L, 203L, 204L, 205L, 206L),
                )
                assertEquals(
                    listOf(401L, 501L, 402L, 502L, 403L, 503L, 404L, 504L, 405L, 505L, 406L, 506L),
                    nextTracks.map { it.id },
                )
                assertTrue(gateway.similarRoamingFmCalls.isEmpty())
                assertEquals(setOf(201L, 202L, 203L, 204L, 205L, 206L), gateway.queriedSimilarTrackIds.toSet())
                store.flush()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun nextSimilarRoamingTracksForArtistPrioritizesNovelArtistsAndFallsBackToParentsWithoutFm() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val db = openDatabase()
            try {
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME)

                val relayGateway = FakeHomeCatalogGateway().apply {
                    val simiMap = mapOf(
                        201L to listOf(101L, 301L, 302L),
                        202L to listOf(201L, 303L),
                    )
                    val hotMap = mapOf(
                        301L to (3101L..3106L).toList(),
                        302L to (3201L..3206L).toList(),
                        303L to (3301L..3306L).toList(),
                        101L to listOf(1101L, 1102L),
                    )
                    similarArtistsHandler = { id, _ -> simiMap[id].orEmpty().map { ArtistRef(it, "A$it") } }
                    artistDetailHandler = { id, _ -> ArtistDetail(ArtistRef(id, "A$id"), "", hotMap[id].orEmpty().map { testTrack(it) }) }
                }
                val relayStore = NeteaseHomeStore(relayGateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                relayStore.activate(testSession(7L), refresh = false)
                val nextTracks = relayStore.nextSimilarRoamingTracks(
                    sourceType = SimilarRoamingSourceType.ARTIST,
                    sourceIds = listOf(101L),
                    relaySeedIds = listOf(201L, 202L),
                    excluding = setOf(3101L, 1101L),
                )
                assertEquals(12, nextTracks.size)
                assertFalse(nextTracks.any { it.id == 3101L || it.id == 1101L })
                assertEquals(listOf(3102L, 3301L, 3201L, 1102L), nextTracks.take(4).map { it.id })
                assertTrue(relayGateway.similarRoamingFmCalls.isEmpty())
                relayStore.flush()
                relayStore.close()

                val parentFallbackGateway = FakeHomeCatalogGateway().apply {
                    similarArtistsHandler = { _, _ -> listOf(ArtistRef(301L, "A301")) }
                    artistDetailHandler = { id, _ ->
                        val ids = if (id == 301L) listOf(1001L) else listOf(1001L, 1002L, 1003L)
                        ArtistDetail(ArtistRef(id, "A$id"), "", ids.map { testTrack(it) })
                    }
                }
                val fallbackStore = NeteaseHomeStore(parentFallbackGateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                fallbackStore.activate(testSession(7L), refresh = false)
                val fallbackTracks = fallbackStore.nextSimilarRoamingTracks(
                    sourceType = SimilarRoamingSourceType.ARTIST,
                    sourceIds = listOf(101L),
                    excluding = setOf(1001L),
                )
                assertEquals(listOf(1002L, 1003L), fallbackTracks.map { it.id })
                assertTrue(parentFallbackGateway.similarRoamingFmCalls.isEmpty())
                fallbackStore.flush()
                fallbackStore.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun similarArtistStationReturnsTracksAndFallsBackToFmOnlyWhenEmptyAndSignedIn() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val db = openDatabase()
            try {
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME)

                val filledGateway = FakeHomeCatalogGateway().apply {
                    similarArtistStationHandler = { _, _, limit ->
                        (1L..limit.toLong()).map { testTrack(it) }
                    }
                }
                val filledStore = NeteaseHomeStore(filledGateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                filledStore.activate(testSession(7L), refresh = false)
                val filled = filledStore.performSimilarArtistStation("artist-card-1", listOf(10L, 20L))
                assertEquals(20, filled.size)
                assertTrue(filledGateway.similarRoamingFmCalls.isEmpty())
                filledStore.flush()
                filledStore.close()

                val emptyGateway = FakeHomeCatalogGateway().apply {
                    similarArtistStationHandler = { _, _, _ -> emptyList() }
                    similarRoamingFmHandler = { _, _, _, _ -> listOf(testTrack(9001L), testTrack(9002L)) }
                }
                val emptyStore = NeteaseHomeStore(emptyGateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                emptyStore.activate(testSession(7L), refresh = false)
                val fallback = emptyStore.performSimilarArtistStation("artist-card-empty", listOf(99L))
                assertEquals(listOf(9001L, 9002L), fallback.map { it.id })
                assertEquals(listOf(SimilarRoamingSourceType.ARTIST to listOf(99L)), emptyGateway.similarRoamingFmCalls)
                emptyStore.flush()
                emptyStore.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun heartModeUsesHeroPlaylistAndSeedBeforeLikedPlaylistLoads() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val db = openDatabase()
            try {
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME)
                val seedTrack = testTrack(42L, title = "Seed Song")
                val heartCard = HomeHeroCard(
                    id = "heart-hero",
                    kind = HomeHeroCardKind.HEART_MODE,
                    eyebrow = "心动模式",
                    title = "心动模式",
                    subtitle = "",
                    resourceId = "987654",
                    seedTrack = seedTrack,
                )
                val gateway = FakeHomeCatalogGateway().apply {
                    homeRecommendFeedHandler = { _, _ -> HomeFeed(emptyList(), heroCards = listOf(heartCard)) }
                    intelligenceModeHandler = { playlistId, seedId, _ ->
                        assertEquals(987654L, playlistId)
                        assertEquals(42L, seedId)
                        listOf(testTrack(43L), testTrack(44L))
                    }
                }
                val store = NeteaseHomeStore(gateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                store.activate(testSession(7L), refresh = false)
                assertFalse(store.canRequestHeartRecommendations)

                store.refresh(force = false)
                assertEquals(987654L, store.currentState.heroHeartPlaylistId)
                assertTrue(store.canRequestHeartRecommendations)

                val result = store.performQuickAction(HomeQuickAction.HEART_MODE)
                assertTrue(result is HomeQuickActionResult.Tracks)
                assertEquals(listOf(42L, 43L, 44L), result.tracks.map { it.id })
                store.flush()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun roamingWaitersAreReferenceCountedSoSingleCancellationDoesNotCancelSharedFetch() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val db = openDatabase()
            try {
                val ioDispatcher = StandardTestDispatcher(testScheduler)
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME, ioDispatcher = ioDispatcher)
                val dailyStarted = CompletableDeferred<Unit>()
                val fmStarted = CompletableDeferred<Unit>()
                val fmGate = CompletableDeferred<Unit>()
                val gateway = FakeHomeCatalogGateway().apply {
                    dailyHandler = {
                        dailyStarted.complete(Unit)
                        emptyList()
                    }
                    personalFmHandler = { _, _, _ ->
                        fmStarted.complete(Unit)
                        fmGate.await()
                        listOf(testTrack(701L), testTrack(702L))
                    }
                }
                val store = NeteaseHomeStore(gateway, cache, backgroundScope, clock = StubFeatureClock(), uuidGenerator = SequentialUuidGenerator())
                store.activate(testSession(7L), refresh = false)

                val refreshJob = async { store.refresh(force = false) }
                val actionJob = async { store.performQuickAction(HomeQuickAction.PRIVATE_ROAMING) }
                dailyStarted.await()
                fmStarted.await()
                advanceUntilIdle()
                assertEquals(
                    1,
                    gateway.personalFmCallCount,
                    "refreshActive=${refreshJob.isActive}, actionActive=${actionJob.isActive}, restored=${store.currentState.restored}",
                )

                refreshJob.cancel()
                advanceUntilIdle()
                fmGate.complete(Unit)

                val result = actionJob.await()
                assertTrue(result is HomeQuickActionResult.Roaming)
                assertEquals(listOf(701L, 702L), result.tracks.map { it.id })
                assertEquals(1, gateway.personalFmCallCount)
                store.flush()
                store.close()
            } finally {
                db.close()
            }
        }
    }
}
