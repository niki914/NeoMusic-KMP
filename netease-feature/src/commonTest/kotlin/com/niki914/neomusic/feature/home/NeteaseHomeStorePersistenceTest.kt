package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.feature.cache.DailyHistoryStore
import com.niki914.neomusic.feature.infra.AsiaShanghaiCalendar
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.feature.persistence.dto.DailySnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.HomeBlockDto
import com.niki914.neomusic.feature.persistence.dto.HomeFeedDto
import com.niki914.neomusic.feature.persistence.dto.PlaylistDto
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.saveJson
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseHomeStorePersistenceTest {
    @Test
    fun coldRestartRestoresChartsUpdatesLateDetailCoverAndIsolatesScope() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val session = testSession(userId = 7L)
            val ids = listOf(101L, 102L, 103L)
            val charts = testBlock(
                code = "PAGE_RECOMMEND_RANK",
                title = "排行榜",
                creatives = listOf(
                    HomeCreative(
                        creativeId = "rank",
                        resources = ids.map { testResource("list", it, "榜单 $it") },
                    ),
                ),
            )
            val db1 = openDatabase()
            try {
                val cache1 = RoomPageCacheStore(db1.pageCacheDao(), PageCacheNamespaces.HOME)
                cache1.saveJson("7", "feed", HomeFeed(listOf(charts), false, null).toDto(), FeatureJson)
                for (id in listOf(101L, 102L)) {
                    val detail = PlaylistDetail(testPlaylist(id, "榜单"), listOf(testTrack(id)))
                    cache1.saveJson("7", "playlist:$id", detail.toDto(), FeatureJson)
                }
            } finally {
                db1.close()
            }

            val db2 = openDatabase()
            try {
                val cache2 = RoomPageCacheStore(db2.pageCacheDao(), PageCacheNamespaces.HOME)
                val store = NeteaseHomeStore(
                    catalogGateway = FakeHomeCatalogGateway(),
                    pageCache = cache2,
                    scope = backgroundScope,
                    clock = StubFeatureClock(),
                    uuidGenerator = SequentialUuidGenerator(),
                )
                val publishedDetails = mutableListOf<Long>()
                val collector = backgroundScope.launch {
                    store.effects.collect { effect ->
                        if (effect is HomeEffect.DetailChanged) publishedDetails.add(effect.playlistId)
                    }
                }
                runCurrent()
                store.activate(session, refresh = false)
                runCurrent()

                assertEquals(listOf(101L, 102L), publishedDetails.sorted())
                assertEquals(listOf(101L, 102L), store.cachedTracks.map { it.id })
                assertEquals(1L, store.currentState.trackCatalogRevision)
                assertTrue(store.currentState.isChartPlaylist(103L))
                assertNull(store.currentState.displayFeedBlocks.first().resources.last().artworkUrl)

                val lateCover = "https://example.org/cover.jpg"
                val detail103 = PlaylistDetail(testPlaylist(103L, "榜单"), listOf(testTrack(103L, artworkUrl = lateCover)))
                cache2.saveJson("7", "playlist:103", detail103.toDto(), FeatureJson)
                store.restoreCachedDetail(103L)
                assertEquals(lateCover, store.currentState.displayFeedBlocks.first().resources.last().artworkUrl)

                store.activate(null, refresh = false)
                assertFalse(store.currentState.isChartPlaylist(103L))
                assertTrue(store.currentState.displayFeedBlocks.isEmpty())
                store.flush()
                collector.cancel()
                store.close()
            } finally {
                db2.close()
            }
        }
    }

    @Test
    fun dailySnapshotPersistsToPageCacheAndDailyHistoryAcrossRestart() = withTempDirectory { tempDir ->
        runTest {
            withFileBackedDatabase { _, openDatabase ->
                val clock = StubFeatureClock(1_765_440_000_000L)
                val today = AsiaShanghaiCalendar.todayString(clock.nowMs)
                val session = testSession(userId = 9L)
                val fs = platformFileSystem(tempDir)
                val historyStore = DailyHistoryStore(fs)
                val gateway = FakeHomeCatalogGateway().apply {
                    dailyHandler = { listOf(testTrack(11L), testTrack(12L)) }
                }

                val db1 = openDatabase()
                val snapshotId: String
                try {
                    val cache1 = RoomPageCacheStore(db1.pageCacheDao(), PageCacheNamespaces.HOME)
                    val store1 = NeteaseHomeStore(
                        catalogGateway = gateway,
                        pageCache = cache1,
                        scope = backgroundScope,
                        dailyHistoryStore = historyStore,
                        clock = clock,
                        uuidGenerator = SequentialUuidGenerator(),
                    )
                    store1.activate(session, refresh = false)
                    store1.refresh(force = true)
                    store1.flush()
                    snapshotId = assertNotNull(store1.currentState.daily?.id)
                    assertEquals(today, store1.currentState.daily?.date)
                    store1.close()
                } finally {
                    db1.close()
                }

                val archived = historyStore.load(9L, snapshotId)
                assertEquals(listOf(11L, 12L), archived?.tracks?.map { it.id })

                val db2 = openDatabase()
                try {
                    val cache2 = RoomPageCacheStore(db2.pageCacheDao(), PageCacheNamespaces.HOME)
                    val store2 = NeteaseHomeStore(
                        catalogGateway = FakeHomeCatalogGateway(),
                        pageCache = cache2,
                        scope = backgroundScope,
                        dailyHistoryStore = historyStore,
                        clock = clock,
                        uuidGenerator = SequentialUuidGenerator(),
                    )
                    store2.activate(session, refresh = false)
                    assertEquals(listOf(11L, 12L), store2.currentState.currentDailySnapshot(today)?.tracks?.map { it.id })
                    store2.flush()
                    store2.close()

                    cache2.remove("9", "daily:$snapshotId")
                    cache2.remove("9", "daily:$today")
                    val store3 = NeteaseHomeStore(
                        catalogGateway = FakeHomeCatalogGateway(),
                        pageCache = cache2,
                        scope = backgroundScope,
                        dailyHistoryStore = historyStore,
                        clock = clock,
                        uuidGenerator = SequentialUuidGenerator(),
                    )
                    store3.activate(session, refresh = false)
                    assertNull(store3.currentState.currentDailySnapshot(today))
                    val loadedFromArchive = store3.loadDailySnapshot(snapshotId)
                    assertEquals(listOf(11L, 12L), loadedFromArchive?.tracks?.map { it.id })
                    store3.flush()
                    store3.close()
                } finally {
                    db2.close()
                }
            }
        }
    }

    @Test
    fun displayFeedBlocksPreservesNativeFeedWithoutDuplicatingSupplementals() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val session = testSession(userId = 7L)
            val db = openDatabase()
            try {
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME)
                val fallbackPlaylist = testPlaylist(501L, "每日精选歌单")
                val fallbackFollowed = testBlock(
                    "NEOMUSIC_FOLLOWED_RELEASES",
                    "你关注的艺人新动向",
                    listOf(HomeCreative("f1", resources = listOf(testResource("album", 601L, "明透", "明透")))),
                )
                val fallbackNewSongs = testBlock(
                    "NEOMUSIC_NEW_SONGS",
                    "新歌速递",
                    listOf(HomeCreative("n1", resources = listOf(HomeResource(resourceType = "song", resourceId = "701", track = testTrack(701L, "新歌一号"))))),
                )
                val fallbackCharts = testBlock(
                    "NEOMUSIC_CHARTS",
                    "排行榜",
                    listOf(HomeCreative("ch1", resources = listOf(testResource("list", 801L, "热歌榜")))),
                )
                val sparseFeed = HomeFeed(
                    blocks = listOf(
                        testBlock("HOMEPAGE_BLOCK_STYLE_RCMD", "根据你喜欢的歌曲推荐", listOf(HomeCreative("c1", resources = listOf(HomeResource(resourceType = "song", resourceId = "11", track = testTrack(11L)))))),
                        testBlock("HOMEPAGE_BLOCK_MGC_PLAYLIST", "你的雷达歌单", listOf(HomeCreative("c2", resources = listOf(testResource("list", 12L, "私人雷达"))))),
                        testBlock("HOMEPAGE_BLOCK_STYLE_RCMD", "专属你的「夜晚」精选", listOf(HomeCreative("c3", resources = listOf(HomeResource(resourceType = "song", resourceId = "13", track = testTrack(13L)))))),
                    ),
                )

                cache.saveJson("7", "feed", sparseFeed.toDto(), FeatureJson)
                cache.saveJson<List<PlaylistDto>>("7", "recommendations", listOf(fallbackPlaylist.toDto()), FeatureJson)
                cache.saveJson<HomeBlockDto>("7", "home-followed", fallbackFollowed.toDto(), FeatureJson)
                cache.saveJson<HomeBlockDto>("7", "home-new-songs", fallbackNewSongs.toDto(), FeatureJson)
                cache.saveJson<HomeBlockDto>("7", "home-charts", fallbackCharts.toDto(), FeatureJson)

                val store = NeteaseHomeStore(
                    catalogGateway = FakeHomeCatalogGateway(),
                    pageCache = cache,
                    scope = backgroundScope,
                    clock = StubFeatureClock(),
                    uuidGenerator = SequentialUuidGenerator(),
                )
                store.activate(session, refresh = false)
                assertEquals(
                    listOf("根据你喜欢的歌曲推荐", "你的雷达歌单", "专属你的「夜晚」精选"),
                    store.currentState.displayFeedBlocks.map { it.title },
                )
                assertEquals(listOf(601L), store.currentState.heroReleaseCandidates.map { it.resource.numericId })
                assertEquals(801L, store.currentState.hotChartId)
                assertEquals(HomeCategory.RADAR_PLAYLISTS, store.officialPlaylistCategory(12L))
                assertNull(store.officialPlaylistCategory(13L))

                store.activate(null, refresh = false)
                assertNull(store.officialPlaylistCategory(12L))
                store.flush()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun refreshFeedUsesShuffleFlagOnlyWhenForcedWithLoadedHeroCardsAndRespectsTtl() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val clock = StubFeatureClock(1_765_440_000_000L)
            val heroCard = HomeHeroCard(
                id = "hero-1",
                kind = HomeHeroCardKind.DAILY_SONGS,
                eyebrow = "每日推荐",
                title = "Daily",
                subtitle = "",
                resourceId = "daily",
            )
            val gateway = FakeHomeCatalogGateway().apply {
                homeRecommendFeedHandler = { _, _ ->
                    HomeFeed(blocks = emptyList(), heroCards = listOf(heroCard))
                }
                dailyHandler = { listOf(testTrack(1L)) }
            }
            val db = openDatabase()
            try {
                val ioDispatcher = StandardTestDispatcher(testScheduler)
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME, ioDispatcher = ioDispatcher)
                val store = NeteaseHomeStore(
                    catalogGateway = gateway,
                    pageCache = cache,
                    scope = backgroundScope,
                    clock = clock,
                    uuidGenerator = SequentialUuidGenerator(),
                )
                store.activate(testSession(7L), refresh = true)
                assertEquals(listOf(false), gateway.recommendFeedRefreshFlags)
                assertEquals(1, gateway.dailyCalls)

                clock.nowMs += 100_000L
                store.refresh(force = false)
                assertEquals(listOf(false), gateway.recommendFeedRefreshFlags)
                assertEquals(1, gateway.dailyCalls)

                store.refresh(force = true)
                assertEquals(listOf(false, true), gateway.recommendFeedRefreshFlags)
                assertEquals(2, gateway.dailyCalls)

                clock.nowMs += 301_000L
                store.refresh(force = false)
                assertEquals(listOf(false, true, false), gateway.recommendFeedRefreshFlags)
                assertEquals(3, gateway.dailyCalls)

                store.flush()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun retryFeedAllowedWhileOverallRefreshBlockedOnOtherSource() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val dailyStarted = CompletableDeferred<Unit>()
            val dailyGate = CompletableDeferred<Unit>()
            val feedFailed = CompletableDeferred<Unit>()
            var feedAttempts = 0
            val gateway = FakeHomeCatalogGateway().apply {
                homeRecommendFeedHandler = { _, _ ->
                    feedAttempts += 1
                    if (feedAttempts == 1) {
                        feedFailed.complete(Unit)
                        throw IllegalStateException("feed boom")
                    }
                    HomeFeed(blocks = emptyList(), heroCards = emptyList())
                }
                dailyHandler = {
                    dailyStarted.complete(Unit)
                    dailyGate.await()
                    listOf(testTrack(1L))
                }
            }
            val db = openDatabase()
            try {
                val ioDispatcher = StandardTestDispatcher(testScheduler)
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME, ioDispatcher = ioDispatcher)
                val store = NeteaseHomeStore(
                    catalogGateway = gateway,
                    pageCache = cache,
                    scope = backgroundScope,
                    clock = StubFeatureClock(),
                    uuidGenerator = SequentialUuidGenerator(),
                )
                store.activate(testSession(7L), refresh = false)
                val refreshJob = async { store.refresh(force = true) }
                dailyStarted.await()
                feedFailed.await()
                advanceUntilIdle()
                assertEquals(
                    "feed boom",
                    store.currentState.feedError,
                    "feedAttempts=$feedAttempts, refreshActive=${refreshJob.isActive}, refreshCancelled=${refreshJob.isCancelled}, refreshing=${store.currentState.refreshingSources}",
                )
                assertFalse(HomeRetrySource.FEED in store.currentState.refreshingSources)

                store.retry(HomeRetrySource.FEED)
                assertNull(store.currentState.feedError)
                assertEquals(2, feedAttempts)

                dailyGate.complete(Unit)
                refreshJob.await()
                store.flush()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun publicScopeUsesPublicCacheKeyAndSkipsSignedInKeys() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val db = openDatabase()
            try {
                val cache = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.HOME)
                val publicFeed = HomeFeed(
                    blocks = listOf(testBlock("HOMEPAGE_BLOCK_TOPLIST", "公开榜", listOf(HomeCreative("p1", resources = listOf(testResource("list", 901L, "公开热歌榜")))))),
                )
                cache.saveJson<HomeFeedDto>("public", "feed", publicFeed.toDto(), FeatureJson)
                cache.saveJson<DailySnapshotDto>("public", "daily:${AsiaShanghaiCalendar.todayString(1_765_440_000_000L)}", DailySnapshot("2025-12-11", listOf(testTrack(99L))).toDto(), FeatureJson)

                val store = NeteaseHomeStore(
                    catalogGateway = FakeHomeCatalogGateway(),
                    pageCache = cache,
                    scope = backgroundScope,
                    clock = StubFeatureClock(1_765_440_000_000L),
                    uuidGenerator = SequentialUuidGenerator(),
                )
                store.activate(null, refresh = false)
                assertEquals("public", store.currentScope())
                assertEquals(listOf("公开榜"), store.currentState.displayFeedBlocks.map { it.title })
                assertNull(store.currentState.daily)
                assertTrue(store.cachedTracks.isEmpty())
                store.flush()
                store.close()
            } finally {
                db.close()
            }
        }
    }
}
