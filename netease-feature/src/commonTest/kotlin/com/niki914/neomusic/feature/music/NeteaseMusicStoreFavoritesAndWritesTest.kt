package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PlaylistChange
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.domain.model.TrackChange
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseMusicStoreFavoritesAndWritesTest {

    @Test
    fun setLikedUpdatesOptimisticallyProtectsFromStaleRefreshAndFallsBackExceptMinus460() = runTest {
        withFileBackedDatabase { _, openDb ->
            val db = openDb()
            try {
                val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                val fav = MusicTestSamples.playlist(id = 900L, isFavorites = true, trackCount = 1)
                val t1 = MusicTestSamples.track(id = 88001L)
                val t2 = MusicTestSamples.track(id = 88002L)
                val refreshGate = CompletableDeferred<Unit>()
                val writeGate = CompletableDeferred<Unit>()
                val catalog = FakeCatalogGateway().apply {
                    playlistsHandler = { _, _ -> listOf(fav) }
                    likedIdsHandler = { _, _ ->
                        refreshGate.await()
                        setOf(88001L)
                    }
                    detailHandler = { _, _, _, _ -> PlaylistDetail(fav, listOf(t1), mapOf(88001L to 1000L), listOf(88001L), 1) }
                }
                val writes = FakePlaylistWriteGateway().apply {
                    setLikedHandler = { id, liked, _ ->
                        if (id == 88001L && !liked) throw DomainError.Server(400)
                        if (id == 88002L && liked) throw DomainError.Server(-460)
                        writeGate.await()
                    }
                }
                val clock = FakeMusicClock(nowMs = 5_000L)
                val store = NeteaseMusicStore(
                    catalogGateway = catalog,
                    playlistWriteGateway = writes,
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = FakeLyricsGateway(),
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                    clock = clock,
                )
                val effects = mutableListOf<MusicEffect>()
                val collector = async { store.effects.collect { effects.add(it) } }
                runCurrent()

                refreshGate.complete(Unit)
                writeGate.complete(Unit)
                store.activateMusic(MusicTestSamples.session(1L), refresh = true)
                assertEquals(listOf(88001L), store.currentState.favoritesTrackIds)
                assertNull(store.currentState.playlistTracks[900L])
                assertEquals(true, store.knownFavorite(88001L))
                assertEquals(false, store.knownFavorite(999L))

                store.setLiked(88001L, liked = false)
                assertFalse(88001L in store.currentState.likedIds)
                assertEquals(emptyList(), store.currentState.favoritesTrackIds)
                assertEquals(listOf("like:88001:false", "likeFallback:900:88001:false"), writes.callLog)
                assertTrue(effects.contains(MusicEffect.PlaylistTracksRemoved(1L, 900L, setOf(88001L))))

                assertFailsWith<DomainError.Server> { store.setLiked(88002L, liked = true, track = t2) }
                assertFalse(writes.callLog.any { it.startsWith("likeFallback:900:88002") })
                assertFalse(88002L in store.currentState.likedIds)

                val staleRefresh = CompletableDeferred<Unit>()
                catalog.likedIdsHandler = { _, _ ->
                    staleRefresh.await()
                    setOf(88001L)
                }
                val refreshJob = async { store.refresh(force = true) }
                runCurrent()
                writes.setLikedHandler = { _, _, _ -> }
                store.setLiked(88001L, liked = false)
                staleRefresh.complete(Unit)
                refreshJob.await()
                assertFalse(88001L in store.currentState.likedIds)

                collector.cancel()
                store.waitForCacheWrites()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun updatingFavoriteDetailOrdersNewestFirst() {
        val fav = MusicTestSamples.playlist(id = 900L, isFavorites = true, trackCount = 2)
        val t1 = MusicTestSamples.track(1L)
        val t2 = MusicTestSamples.track(2L)
        val t3 = MusicTestSamples.track(3L)
        val detail = PlaylistDetail(fav, listOf(t2, t1), mapOf(2L to 2000L, 1L to 1000L), listOf(2L, 1L), 2)
        val updated = MusicFavoritesController.updatingFavoriteDetail(
            detail,
            listOf(FavoriteEdit(3L, liked = true, dateMs = 1500L, revision = 1)),
            mapOf(3L to t3),
        )
        assertEquals(listOf(2L, 3L, 1L), updated.orderedTrackIds)
        assertEquals(listOf(2L, 3L, 1L), updated.tracks.map { it.id })
    }

    @Test
    fun playlistSubscribeCreateUnconfirmedAndChangeReconcile() = runTest {
        withFileBackedDatabase { _, openDb ->
            val db = openDb()
            try {
                val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                val owned = MusicTestSamples.playlist(id = 10L, title = "Mine", creatorId = 1L, isSubscribed = false, specialType = 0)
                val target = MusicTestSamples.playlist(id = 555L, title = "Sub", creatorId = 99L, isSubscribed = true)
                val t1 = MusicTestSamples.track(1L)
                val t2 = MusicTestSamples.track(2L)
                var serverPlaylists = listOf(owned)
                val catalog = FakeCatalogGateway().apply {
                    playlistsHandler = { _, _ -> serverPlaylists }
                    likedIdsHandler = { _, _ -> emptySet() }
                    detailHandler = { id, _, _, _ ->
                        PlaylistDetail(if (id == 10L) owned else target, listOf(t1), emptyMap(), listOf(1L), 1)
                    }
                    tracksHandler = { ids, _ -> ids.mapNotNull { id -> if (id == 2L) t2 else null } }
                }
                val writes = FakePlaylistWriteGateway().apply {
                    subscribeHandler = { id, sub, _ ->
                        serverPlaylists = if (sub) listOf(owned, target.copy(id = id, isSubscribed = true)) else listOf(owned)
                    }
                    createHandler = { _, _, _ -> throw DomainError.Http(503) }
                    writeHandler = { _, _, _, _, _, prefetched ->
                        assertEquals(listOf(t2), prefetched)
                        throw DomainError.Network(-1, isTransient = true)
                    }
                }
                val store = NeteaseMusicStore(
                    catalogGateway = catalog,
                    playlistWriteGateway = writes,
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = FakeLyricsGateway(),
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                    clock = FakeMusicClock(),
                )
                store.activateMusic(MusicTestSamples.session(1L), refresh = true)

                store.setPlaylistSubscribed(555L, subscribed = true)
                assertTrue(store.currentState.playlists.any { it.id == 555L && it.isSubscribed == true })

                assertFailsWith<PlaylistWriteFailure.CreationUnconfirmed> {
                    store.createAccountPlaylist("New", isPublic = true, creatorName = "Me")
                }

                store.loadPlaylist(10L)
                store.resolveReferencedTracks(setOf(2L))
                val initialDetailCalls = catalog.detailCalls
                assertFailsWith<DomainError.Network> {
                    store.changeAccountPlaylist(10L, PlaylistChange.Tracks(TrackChange.Prepend(listOf(2L))))
                }
                assertEquals(initialDetailCalls + 1, catalog.detailCalls)
                store.waitForCacheWrites()
                store.close()
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun resolveReferencedTracksChunksBy100AndPreservesExistingTracksWhenIncomingEmpty() = runTest {
        withFileBackedDatabase { _, openDb ->
            val db = openDb()
            try {
                val pages = RoomPageCacheStore(db.pageCacheDao(), PageCacheNamespaces.MUSIC, ioDispatcher = StandardTestDispatcher(testScheduler))
                val playlist = MusicTestSamples.playlist(id = 77L, trackCount = 2)
                val t1 = MusicTestSamples.track(1L)
                val catalog = FakeCatalogGateway().apply {
                    detailHandler = { _, _, _, _ -> PlaylistDetail(playlist, listOf(t1), emptyMap(), listOf(1L), 1) }
                    tracksHandler = { ids, _ -> ids.map { MusicTestSamples.track(it) } }
                }
                val store = NeteaseMusicStore(
                    catalogGateway = catalog,
                    playlistWriteGateway = FakePlaylistWriteGateway(),
                    playbackGateway = FakePlaybackGateway(),
                    lyricsGateway = FakeLyricsGateway(),
                    pageCache = pages,
                    preferences = InMemoryKeyValueStore(),
                    scope = backgroundScope,
                    clock = FakeMusicClock(),
                )
                store.activateMusic(MusicTestSamples.session(1L), refresh = false)
                store.loadPlaylist(77L)
                catalog.detailHandler = { _, _, _, _ -> PlaylistDetail(playlist, emptyList(), emptyMap(), listOf(1L), 0) }
                store.loadPlaylist(77L, force = true)
                assertEquals(listOf(1L), store.currentState.playlistTracks[77L])

                val ids = (1L..150L).toSet()
                val resolved = store.resolveReferencedTracks(ids)
                assertEquals(150, resolved.size)
                assertEquals(listOf(100, 49), catalog.trackBatches.map { it.size })
                store.waitForCacheWrites()
                store.close()
            } finally {
                db.close()
            }
        }
    }
}
