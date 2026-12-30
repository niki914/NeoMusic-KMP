package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.feature.cache.NeteasePlaybackReportStore
import com.niki914.neomusic.feature.cache.OnlineAudioCacheStore
import com.niki914.neomusic.feature.infra.MutableNetworkPathMonitor
import com.niki914.neomusic.feature.infra.NetworkPathState
import com.niki914.neomusic.feature.persistence.FeaturePreferenceKeys
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.RoomKeyValueStore
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.putBoolean
import com.niki914.neomusic.feature.persistence.saveJson
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseMusicStorePersistenceAndNetworkTest {

    @Test
    fun coldRestartRestoresLibrarySummaryPlaylistLyricsAndQualityPreferences() = runTest {
        withFileBackedDatabase { _, openDb ->
            val fav = MusicTestSamples.playlist(id = 900L, title = "Liked", isFavorites = true, trackCount = 1)
            val other = MusicTestSamples.playlist(id = 901L, title = "Focus", isFavorites = false, trackCount = 1)
            val t1 = MusicTestSamples.track(id = 11L, title = "Song 11")
            val t2 = MusicTestSamples.track(id = 22L, title = "Song 22")
            val favDetail = PlaylistDetail(fav, listOf(t1), mapOf(11L to 5000L), listOf(11L), 1)
            val otherDetail = PlaylistDetail(other, listOf(t2), emptyMap(), listOf(22L), 1)
            val lyric = RawLyrics("[00:01.00]Hello", "", timingChecked = true, timingVersion = RawLyrics.CURRENT_TIMING_VERSION)

            val db1 = openDb()
            try {
                val pages1 = RoomPageCacheStore(db1.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                val prefs1 = RoomKeyValueStore(db1.keyValueDao(), ioDispatcher = StandardTestDispatcher(testScheduler))
                val catalog1 = FakeCatalogGateway().apply {
                    playlistsHandler = { _, _ -> listOf(fav, other) }
                    likedIdsHandler = { _, _ -> setOf(11L) }
                    detailHandler = { id, _, _, _ -> if (id == 900L) favDetail else otherDetail }
                }
                val lyrics1 = FakeLyricsGateway().apply { rawHandler = { _, _ -> lyric } }
                val store1 = NeteaseMusicStore(
                    catalogGateway = catalog1,
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = lyrics1,
                    pageCache = pages1,
                    preferences = prefs1,
                    scope = backgroundScope,
                    clock = FakeMusicClock(),
                )
                store1.setWifiQuality(AudioQuality.HI_RES)
                store1.setCellularQuality(AudioQuality.STANDARD)
                store1.activateMusic(MusicTestSamples.session(1L), refresh = true)
                store1.loadPlaylist(901L)
                assertEquals(lyric, store1.lyrics(11L))
                store1.waitForCacheWrites()
                store1.close()
            } finally {
                db1.close()
            }

            val db2 = openDb()
            try {
                val pages2 = RoomPageCacheStore(db2.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                val prefs2 = RoomKeyValueStore(db2.keyValueDao(), ioDispatcher = StandardTestDispatcher(testScheduler))
                val lyrics2 = FakeLyricsGateway()
                val store2 = NeteaseMusicStore(
                    catalogGateway = FakeCatalogGateway(),
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = lyrics2,
                    pageCache = pages2,
                    preferences = prefs2,
                    scope = backgroundScope,
                    clock = FakeMusicClock(),
                )
                store2.loadPreferences()
                assertEquals(AudioQuality.HI_RES, store2.currentState.wifiQuality)
                assertEquals(AudioQuality.STANDARD, store2.currentState.cellularQuality)

                store2.activateMusic(MusicTestSamples.session(1L), refresh = false)
                assertTrue(store2.currentState.restored)
                assertEquals(listOf(900L, 901L), store2.currentState.playlists.map { it.id })
                assertEquals(setOf(11L), store2.currentState.likedIds)
                assertEquals(listOf(11L), store2.currentState.favoritesTrackIds)
                assertNull(store2.currentState.playlistTracks[900L])
                assertEquals(listOf(t2), store2.restoreCachedTracks(setOf(22L)))
                assertEquals(lyric, store2.lyrics(11L))
                assertEquals(0, lyrics2.fetchCalls)
                store2.waitForCacheWrites()
                store2.close()
            } finally {
                db2.close()
            }
        }
    }

    @Test
    fun activateBackfillsFavoritesPreviewFromPlaylistCacheWhenSummaryOmitsIt() = runTest {
        withFileBackedDatabase { _, openDb ->
            val db = openDb()
            try {
                val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                val fav = MusicTestSamples.playlist(id = 900L, isFavorites = true, trackCount = 1)
                val t1 = MusicTestSamples.track(id = 101L)
                val detail = PlaylistDetail(fav, listOf(t1), mapOf(101L to 1234L), listOf(101L), 1)
                pages.saveJson("1", MusicLibraryPersistence.LIBRARY_KEY, MusicLibrarySummaryDto(listOf(fav.toDto()), setOf(101L)), FeatureJson)
                pages.saveJson("1", MusicLibraryPersistence.playlistKey(900L), detail.toDto(), FeatureJson)

                val store = NeteaseMusicStore(
                    catalogGateway = FakeCatalogGateway(),
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = FakeLyricsGateway(),
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                    clock = FakeMusicClock(),
                )
                store.activateMusic(MusicTestSamples.session(1L), refresh = false)
                store.waitForCacheWrites()
                assertEquals(listOf(101L), store.currentState.favoritesTrackIds)
                assertNull(store.currentState.playlistTracks[900L])
                val resaved = MusicLibraryPersistence(pages, KeyedCacheWriter(pages, backgroundScope)).loadSummary("1")
                assertNotNull(resaved?.favoritesPreview)
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun cellularToggleUpdatesImmediateCellularImmediatelyAndDebouncesQuality() = withTempDirectory { dir ->
        runTest {
            withFileBackedDatabase { _, openDb ->
                val db = openDb()
                try {
                    val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                    val prefs = InMemoryKeyValueStore()
                    prefs.putBoolean(FeaturePreferenceKeys.ONLINE_CACHE_CELLULAR, false)
                    val audioCache = OnlineAudioCacheStore(platformFileSystem(dir), prefs, backgroundScope)
                    audioCache.loadPreferences()
                    val monitor = MutableNetworkPathMonitor(NetworkPathState(isOffline = false, isCellular = false))
                    val store = NeteaseMusicStore(
                        catalogGateway = FakeCatalogGateway(),
                        playlistWriteGateway = FakePlaylistWriteGateway(),
                        playbackGateway = FakePlaybackGateway(),
                        lyricsGateway = FakeLyricsGateway(),
                        pageCache = pages,
                        preferences = prefs,
                        scope = backgroundScope,
                        onlineAudioCacheStore = audioCache,
                        networkPathMonitor = monitor,
                        networkTypeDebounceMs = 3_000L,
                    )
                    val effects = mutableListOf<MusicEffect>()
                    val collector = async { store.effects.collect { effects.add(it) } }
                    runCurrent()

                    val stream = PlaybackStream("https://example.com/1.flac", 999_999L, AudioQuality.LOSSLESS, "flac", 20_000_000L)
                    assertFalse(store.currentState.isCellular)
                    assertTrue(store.streamCacheConfiguration(1L, 1L, stream)!!.prefetchFullTrack)

                    store.applyMonitoredNetworkPath(isOffline = false, isCellular = true)
                    assertFalse(store.currentState.isCellular)
                    assertTrue(store.currentState.isImmediateCellular)
                    assertFalse(store.streamCacheConfiguration(1L, 1L, stream)!!.prefetchFullTrack)

                    advanceTimeBy(1_500L)
                    runCurrent()
                    store.applyMonitoredNetworkPath(isOffline = false, isCellular = false)
                    assertFalse(store.currentState.isImmediateCellular)
                    assertTrue(store.streamCacheConfiguration(1L, 1L, stream)!!.prefetchFullTrack)
                    advanceTimeBy(3_000L)
                    runCurrent()
                    assertFalse(store.currentState.isCellular)

                    store.applyMonitoredNetworkPath(isOffline = false, isCellular = true)
                    advanceTimeBy(3_000L)
                    runCurrent()
                    assertTrue(store.currentState.isCellular)
                    assertEquals(AudioQuality.HIGH, store.currentState.playbackQuality)
                    assertTrue(effects.contains(MusicEffect.NetworkQualityChanged(true)))

                    collector.cancel()
                    store.waitForCacheWrites()
                    store.close()
                } finally {
                    db.close()
                }
            }
        }
    }

    @Test
    fun purgeDiskStateSkipsActiveOwnerAndRemovesInactiveOwner() = withTempDirectory { dir ->
        runTest {
            withFileBackedDatabase { _, openDb ->
                val db = openDb()
                try {
                    val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                    val reportStore = NeteasePlaybackReportStore(platformFileSystem(dir), FakeMusicClock())
                    val store = NeteaseMusicStore(
                        catalogGateway = FakeCatalogGateway(),
                        playlistWriteGateway = FakePlaylistWriteGateway(),
                        playbackGateway = FakePlaybackGateway(),
                        lyricsGateway = FakeLyricsGateway(),
                        pageCache = pages,
                        preferences = InMemoryKeyValueStore(),
                        scope = backgroundScope,
                        playbackReportStore = reportStore,
                        clock = FakeMusicClock(),
                        uuidGenerator = FakeUuidGenerator(),
                    )
                    store.activateMusic(MusicTestSamples.session(1L), refresh = false)
                    store.applyMonitoredNetworkPath(isOffline = true, isCellular = null)
                    store.recordPlaybackDuration("1", 10L, null, seconds = 30)
                    store.purgeDiskState(1L)
                    assertEquals(1, reportStore.loadForFlush(1L).size)

                    store.activateMusic(MusicTestSamples.session(2L), refresh = false, preservePriorOwnerDiskState = true)
                    assertEquals(1, reportStore.loadForFlush(1L).size)
                    store.purgeDiskState(1L)
                    assertTrue(reportStore.loadForFlush(1L).isEmpty())
                    store.waitForCacheWrites()
                    store.close()
                } finally {
                    db.close()
                }
            }
        }
    }
}
