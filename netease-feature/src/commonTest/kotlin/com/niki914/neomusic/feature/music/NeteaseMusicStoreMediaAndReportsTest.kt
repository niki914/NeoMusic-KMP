package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PendingPlaybackReport
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.feature.cache.NeteasePlaybackReportStore
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.saveJson
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseMusicStoreMediaAndReportsTest {

    @Test
    fun lyricsCacheFreshnessOfflineFallbackAndNeverClobbersNonEmptyWithEmpty() = runTest {
        withFileBackedDatabase { _, openDb ->
            val db = openDb()
            try {
                val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                val v3 = RawLyrics("[00:01]v3", "", timingVersion = RawLyrics.CURRENT_TIMING_VERSION)
                val stale = RawLyrics("[00:01]old", "", timingVersion = 1)
                val staleWordTimed = RawLyrics("<0,100>word", "", timingChecked = true, timingVersion = 1)
                val freshWordTimed = RawLyrics("<0,100>word-v3", "", timingChecked = true, timingVersion = RawLyrics.CURRENT_TIMING_VERSION)
                pages.saveJson("1", MusicLibraryPersistence.lyricsKey(1L), v3.toDto(), FeatureJson)
                pages.saveJson("1", MusicLibraryPersistence.lyricsKey(2L), staleWordTimed.toDto(), FeatureJson)
                pages.saveJson("1", MusicLibraryPersistence.lyricsKey(3L), stale.toDto(), FeatureJson)
                pages.saveJson("1", MusicLibraryPersistence.lyricsKey(4L), stale.toDto(), FeatureJson)

                val lyricsGw = FakeLyricsGateway().apply {
                    rawHandler = { id, _ ->
                        when (id) {
                            2L -> freshWordTimed
                            3L -> RawLyrics("", "")
                            4L -> throw DomainError.AuthenticationRequired
                            else -> error("unexpected $id")
                        }
                    }
                }
                val store = NeteaseMusicStore(
                    catalogGateway = FakeCatalogGateway(),
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = lyricsGw,
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                    clock = FakeMusicClock(),
                )
                store.activateMusic(MusicTestSamples.session(1L), refresh = false)

                assertEquals(v3, store.lyrics(1L))
                assertEquals(0, lyricsGw.fetchCalls)

                assertEquals(freshWordTimed, store.lyrics(2L))
                assertEquals(1, lyricsGw.fetchCalls)

                assertEquals(stale, store.lyrics(3L))
                assertEquals(2, lyricsGw.fetchCalls)
                store.waitForCacheWrites()
                val persisted = MusicLibraryPersistence(pages, KeyedCacheWriter(pages, backgroundScope)).loadLyrics("1", 3L)
                assertEquals(stale, persisted)

                assertFailsWith<DomainError.AuthenticationRequired> { store.lyrics(4L) }

                store.applyMonitoredNetworkPath(isOffline = true, isCellular = null)
                assertEquals(stale, store.lyrics(4L))
                assertEquals(3, lyricsGw.fetchCalls)
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun playbackReportsPromoteDraftFlushOnReconnectDrop400AndRetainMinus460() = withTempDirectory { dir ->
        runTest {
            withFileBackedDatabase { _, openDb ->
                val db = openDb()
                try {
                    val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                    val clock = FakeMusicClock(1_800_000_000_000L)
                    val reportStore = NeteasePlaybackReportStore(platformFileSystem(dir), clock)
                    val playbackGw = FakePlaybackGateway()
                    val store = NeteaseMusicStore(
                        catalogGateway = FakeCatalogGateway(),
                        playlistWriteGateway = FakePlaylistWriteGateway(),
                        playbackGateway = playbackGw,
                        lyricsGateway = FakeLyricsGateway(),
                        pageCache = pages,
                        preferences = InMemoryKeyValueStore(),
                        scope = backgroundScope,
                        playbackReportStore = reportStore,
                        clock = clock,
                        uuidGenerator = FakeUuidGenerator(),
                    )
                    reportStore.saveDraft(
                        PendingPlaybackReport("draft-1", 1L, 300L, 90L, PlaybackReportSource.LIST, 45, PlaybackReportEndReason.INTERRUPT, false, true, clock.nowMs),
                        ownerId = 1L,
                        nowMs = clock.nowMs,
                    )
                    store.applyMonitoredNetworkPath(isOffline = true, isCellular = null)
                    store.activateMusic(MusicTestSamples.session(1L), refresh = false)
                    store.recordPlaybackStart("1", 999L, null)
                    assertTrue(playbackGw.startReports.isEmpty())
                    store.recordPlaybackDuration("1", 101L, null, seconds = 60)
                    assertEquals(listOf(300L, 101L), reportStore.loadForFlush(1L, nowMs = clock.nowMs).map { it.trackId })

                    var failFirst = true
                    playbackGw.reportDurationHandler = { trackId, _, _, _, _, _, _, _ ->
                        if (trackId == 300L && failFirst) {
                            failFirst = false
                            throw DomainError.Server(400)
                        }
                    }
                    store.applyMonitoredNetworkPath(isOffline = false, isCellular = false)
                    store.awaitPlaybackReports()
                    assertTrue(reportStore.loadForFlush(1L, nowMs = clock.nowMs).isEmpty())
                    assertEquals(listOf(300L, 101L), playbackGw.durationReports)

                    playbackGw.durationReports.clear()
                    reportStore.append(PendingPlaybackReport("r1", 1L, 88001L, null, PlaybackReportSource.LIST, 60, PlaybackReportEndReason.PLAY_END, false, true, clock.nowMs), clock.nowMs)
                    reportStore.append(PendingPlaybackReport("r2", 1L, 103L, 900L, PlaybackReportSource.LIST, 120, PlaybackReportEndReason.PLAY_END, false, true, clock.nowMs), clock.nowMs)
                    playbackGw.reportDurationHandler = { _, _, _, _, _, _, _, _ -> throw DomainError.Server(-460) }
                    store.flushPendingPlaybackReports(nowMs = clock.nowMs)
                    store.awaitPlaybackReports()
                    assertEquals(listOf(88001L, 103L), reportStore.loadForFlush(1L, nowMs = clock.nowMs).map { it.trackId })
                    assertEquals(listOf(88001L), playbackGw.durationReports)

                    playbackGw.durationReports.clear()
                    playbackGw.reportDurationHandler = { _, _, _, _, _, _, _, _ -> }
                    store.flushPendingPlaybackReportsBeforeLogout(whileCurrent = { true })
                    assertTrue(reportStore.loadForFlush(1L, nowMs = clock.nowMs).isEmpty())
                    assertEquals(listOf(88001L, 103L), playbackGw.durationReports)

                    store.recordPlaybackStart("1", 555L, 77L)
                    store.awaitPlaybackReports()
                    assertEquals(listOf<Pair<Long, Long?>>(555L to 77L), playbackGw.startReports)

                    store.waitForCacheWrites()
                    store.close()
                } finally {
                    db.close()
                }
            }
        }
    }
}
