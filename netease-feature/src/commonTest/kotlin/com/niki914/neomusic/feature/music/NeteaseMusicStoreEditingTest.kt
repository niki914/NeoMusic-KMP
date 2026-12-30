package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseMusicStoreEditingTest {

    @Test
    fun prepareEditingTracksRestoresCachedTrackIdsOrRefreshesFromNetwork() = runTest {
        withFileBackedDatabase { _, openDb ->
            val db = openDb()
            try {
                val pages = RoomPageCacheStore(
                    db.pageCacheDao(),
                    PageCacheNamespaces.MUSIC,
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )
                val playlist = MusicTestSamples.playlist(id = 42L, creatorId = 1L, trackCount = 2)
                val t1 = MusicTestSamples.track(101L)
                val t2 = MusicTestSamples.track(102L)
                val cachedDetail = PlaylistDetail(playlist, listOf(t1, t2), emptyMap(), listOf(101L, 102L), 2)
                val catalog = FakeCatalogGateway().apply {
                    playlistsHandler = { _, _ -> listOf(playlist) }
                    detailHandler = { _, _, _, _ -> cachedDetail }
                }
                val store = NeteaseMusicStore(
                    catalogGateway = catalog,
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = FakeLyricsGateway(),
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                )
                store.activateMusic(MusicTestSamples.session(1L), refresh = false)

                val loadedIds = store.prepareEditingTracks(42L)
                assertEquals(listOf(101L, 102L), loadedIds)
                assertEquals(1, catalog.detailCalls)
                store.waitForCacheWrites()

                val reopenedStore = NeteaseMusicStore(
                    catalogGateway = catalog,
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = FakeLyricsGateway(),
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                )
                reopenedStore.activateMusic(MusicTestSamples.session(1L), refresh = false)
                val restoredIds = reopenedStore.prepareEditingTracks(42L)
                assertEquals(listOf(101L, 102L), restoredIds)
                assertEquals(1, catalog.detailCalls)

                catalog.detailHandler = { _, _, _, _ -> error("network unavailable") }
                assertFailsWith<PlaylistWriteFailure.Message> {
                    reopenedStore.prepareEditingTracks(99L)
                }

                reopenedStore.close()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun confirmedEditingOrderValidatesOwnershipAndCompletenessAndRequiresAuth() = runTest {
        withFileBackedDatabase { _, openDb ->
            val db = openDb()
            try {
                val pages = RoomPageCacheStore(
                    db.pageCacheDao(),
                    PageCacheNamespaces.MUSIC,
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )
                val owned = MusicTestSamples.playlist(id = 10L, creatorId = 1L, trackCount = 2)
                val foreign = MusicTestSamples.playlist(id = 11L, creatorId = 2L, trackCount = 2)
                val t1 = MusicTestSamples.track(1L)
                val t2 = MusicTestSamples.track(2L)
                val catalog = FakeCatalogGateway()
                val store = NeteaseMusicStore(
                    catalogGateway = catalog,
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = FakeLyricsGateway(),
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                )

                assertFailsWith<DomainError.AuthenticationRequired> {
                    store.confirmedEditingOrder(10L)
                }

                store.activateMusic(MusicTestSamples.session(1L), refresh = false)
                catalog.detailHandler = { _, _, _, _ ->
                    PlaylistDetail(owned, listOf(t1, t2), emptyMap(), listOf(2L, 1L), 2)
                }
                assertEquals(listOf(2L, 1L), store.confirmedEditingOrder(10L))
                assertEquals(listOf(2L, 1L), store.fullTrackIds(10L))

                catalog.detailHandler = { _, _, _, _ ->
                    PlaylistDetail(foreign, listOf(t1, t2), emptyMap(), listOf(1L, 2L), 2)
                }
                assertFailsWith<PlaylistWriteFailure.Message> {
                    store.confirmedEditingOrder(11L)
                }

                catalog.detailHandler = { _, _, _, _ ->
                    PlaylistDetail(owned, listOf(t1), emptyMap(), listOf(1L), 1)
                }
                assertFailsWith<PlaylistWriteFailure.Message> {
                    store.confirmedEditingOrder(10L)
                }

                store.waitForCacheWrites()
                store.close()
            } finally {
                db.close()
            }
        }
    }
}
