package com.niki914.neomusic.feature.persistence

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Serializable
private data class CachedSample(
    val id: Int,
    val label: String,
)

@OptIn(ExperimentalCoroutinesApi::class)
class RoomPersistenceTest {

    @Test
    fun coldRestartPreservesPageCacheAndKeyValueEntries() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val firstDb = openDatabase()
            try {
                val pageStore = RoomPageCacheStore(
                    dao = firstDb.pageCacheDao(),
                    namespace = PageCacheNamespaces.MUSIC,
                    clockMillis = { 10_000L },
                )
                val kvStore = RoomKeyValueStore(
                    dao = firstDb.keyValueDao(),
                    clockMillis = { 10_000L },
                )
                pageStore.saveJson("user-1", "library", CachedSample(1, "Library"))
                pageStore.saveRaw("user-1", "raw-bytes", byteArrayOf(1, 2, 3, 4))
                kvStore.putString(FeaturePreferenceKeys.QUALITY_WIFI, "hires")
                kvStore.putInt(FeaturePreferenceKeys.ONLINE_CACHE_LIMIT_MB, 512)
                kvStore.putBoolean(FeaturePreferenceKeys.DOWNLOAD_CELLULAR, true)
                kvStore.putStringList(
                    FeaturePreferenceKeys.searchHistory("user-1"),
                    listOf("jay", "eason"),
                )
            } finally {
                firstDb.close()
            }

            val secondDb = openDatabase()
            try {
                val pageStore = RoomPageCacheStore(
                    dao = secondDb.pageCacheDao(),
                    namespace = PageCacheNamespaces.MUSIC,
                    clockMillis = { 20_000L },
                )
                val kvStore = RoomKeyValueStore(
                    dao = secondDb.keyValueDao(),
                    clockMillis = { 20_000L },
                )
                assertEquals(
                    CachedSample(1, "Library"),
                    pageStore.loadJson<CachedSample>("user-1", "library"),
                )
                assertContentEquals(
                    byteArrayOf(1, 2, 3, 4),
                    pageStore.loadRaw("user-1", "raw-bytes"),
                )
                assertEquals("hires", kvStore.getString(FeaturePreferenceKeys.QUALITY_WIFI))
                assertEquals(512, kvStore.getInt(FeaturePreferenceKeys.ONLINE_CACHE_LIMIT_MB))
                assertEquals(true, kvStore.getBoolean(FeaturePreferenceKeys.DOWNLOAD_CELLULAR))
                assertEquals(
                    listOf("jay", "eason"),
                    kvStore.getStringList(FeaturePreferenceKeys.searchHistory("user-1")),
                )
            } finally {
                secondDb.close()
            }
        }
    }

    @Test
    fun touchThrottleAndProtectedKeysBehavior() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            var now = 1_000L
            val dao = db.pageCacheDao()
            val store = RoomPageCacheStore(
                dao = dao,
                namespace = PageCacheNamespaces.HOME,
                clockMillis = { now },
            )
            store.saveRaw("u1", "detail:1", byteArrayOf(1))
            store.saveRaw("u1", "library", byteArrayOf(2))
            store.saveRaw("u1", "daily:2026-12-29", byteArrayOf(3))
            store.saveRaw("u1", "style-daily:pop", byteArrayOf(4))

            now = 60_999L
            assertNotNull(store.loadRaw("u1", "detail:1"))
            assertEquals(1_000L, dao.get(PageCacheNamespaces.HOME, "u1", "detail:1")?.updatedAtMs)

            now = 61_000L
            assertNotNull(store.loadRaw("u1", "detail:1"))
            assertEquals(61_000L, dao.get(PageCacheNamespaces.HOME, "u1", "detail:1")?.updatedAtMs)

            now = 1_000_000L
            assertNotNull(store.loadRaw("u1", "library"))
            assertNotNull(store.loadRaw("u1", "daily:2026-12-29"))
            assertNotNull(store.loadRaw("u1", "style-daily:pop"))
            assertEquals(1_000L, dao.get(PageCacheNamespaces.HOME, "u1", "library")?.updatedAtMs)
            assertEquals(1_000L, dao.get(PageCacheNamespaces.HOME, "u1", "daily:2026-12-29")?.updatedAtMs)
            assertEquals(1_000L, dao.get(PageCacheNamespaces.HOME, "u1", "style-daily:pop")?.updatedAtMs)
        } finally {
            db.close()
        }
    }

    @Test
    fun capacityTrimEvictsOldestNonProtectedRowsOnly() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            var now = 100L
            val store = RoomPageCacheStore(
                dao = db.pageCacheDao(),
                namespace = PageCacheNamespaces.ARTISTS_PAGES,
                capacity = 3,
                maxCapacity = 3,
                clockMillis = { now },
            )
            store.saveRaw("u1", "library", byteArrayOf(1))
            now = 200L
            store.saveRaw("u1", "daily:2026-01-01", byteArrayOf(2))
            now = 300L
            store.saveRaw("u1", "normal-1", byteArrayOf(3))
            now = 400L
            store.saveRaw("u1", "normal-2", byteArrayOf(4))
            now = 500L
            store.saveRaw("u1", "normal-3", byteArrayOf(5))
            now = 600L
            store.saveRaw("u1", "normal-4", byteArrayOf(6))

            assertNull(store.loadRaw("u1", "normal-1"))
            assertNotNull(store.loadRaw("u1", "normal-2"))
            assertNotNull(store.loadRaw("u1", "normal-3"))
            assertNotNull(store.loadRaw("u1", "normal-4"))
            assertNotNull(store.loadRaw("u1", "library"))
            assertNotNull(store.loadRaw("u1", "daily:2026-01-01"))
        } finally {
            db.close()
        }
    }

    @Test
    fun prefixScanBatchLoadAndCorruptJsonDeletion() = runTest {
        val db = createInMemoryTestDatabase()
        try {
            val store = RoomPageCacheStore(
                dao = db.pageCacheDao(),
                namespace = PageCacheNamespaces.MUSIC,
            )
            store.saveJson("u1", "playlist:1", CachedSample(1, "One"))
            store.saveJson("u1", "playlist:2", CachedSample(2, "Two"))
            store.saveRaw("u1", "playlist:bad", "{broken-json".encodeToByteArray())
            store.saveJson("u1", "album:1", CachedSample(9, "Album"))
            store.saveRaw("u1", "single:corrupt", "not-json".encodeToByteArray())

            val batch = store.loadRawBatch("u1", listOf("playlist:1", "album:1", "missing"))
            assertEquals(setOf("playlist:1", "album:1"), batch.keys)

            val scanned = store.forEachPrefixJson<CachedSample, MutableMap<String, CachedSample>>(
                scope = "u1",
                prefix = "playlist:",
                initial = mutableMapOf(),
            ) { acc, key, value ->
                acc[key] = value
                true
            }
            assertEquals(
                mapOf(
                    "playlist:1" to CachedSample(1, "One"),
                    "playlist:2" to CachedSample(2, "Two"),
                ),
                scanned,
            )
            assertNull(store.loadRaw("u1", "playlist:bad"))

            assertNull(store.loadJson<CachedSample>("u1", "single:corrupt"))
            assertNull(store.loadRaw("u1", "single:corrupt"))
        } finally {
            db.close()
        }
    }

    @Test
    fun corruptDatabaseFileIsDeletedAndRebuilt() = runTest {
        withFileBackedDatabase { path, openDatabase ->
            openDatabase().close()
            val dir = path.substringBeforeLast('/')
            val name = path.substringAfterLast('/')
            platformFileSystem(dir).writeBytesAtomically(name, "not-a-database".encodeToByteArray())
            val db = openDatabase()
            try {
                val pageStore = RoomPageCacheStore(
                    dao = db.pageCacheDao(),
                    namespace = PageCacheNamespaces.MUSIC,
                    clockMillis = { 30_000L },
                )
                pageStore.saveRaw("user-1", "after-corruption", byteArrayOf(4, 2))
                assertContentEquals(byteArrayOf(4, 2), pageStore.loadRaw("user-1", "after-corruption"))
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun prefixUpperBoundHandlesUnicodeAndMaxScalar() {
        assertEquals("daily;", RoomPageCacheStore.prefixUpperBound("daily:"))
        assertEquals("音乐;", RoomPageCacheStore.prefixUpperBound("音乐:"))
        assertEquals("\uD83C\uDFB6", RoomPageCacheStore.prefixUpperBound("\uD83C\uDFB5"))
        assertNull(RoomPageCacheStore.prefixUpperBound("\uDBFF\uDFFF"))
        assertNull(RoomPageCacheStore.prefixUpperBound(""))
    }

    @Test
    fun keyedCacheWriterSerializesLatestWriteAndExposesPending() = runTest {
        val db = createInMemoryTestDatabase()
        val dispatcher = StandardTestDispatcher(testScheduler)
        try {
            val gate = CompletableDeferred<Unit>()
            val inner = RoomPageCacheStore(
                dao = db.pageCacheDao(),
                namespace = PageCacheNamespaces.MUSIC,
                ioDispatcher = dispatcher,
            )
            val gatedStore = object : PageCacheStore by inner {
                private var first = true
                override suspend fun saveRaw(scope: String, key: String, payload: ByteArray) {
                    if (first) {
                        first = false
                        gate.await()
                    }
                    inner.saveRaw(scope, key, payload)
                }
            }
            val writer = KeyedCacheWriter(gatedStore, backgroundScope)
            writer.enqueue("u1", "k1", byteArrayOf(1)) { true }
            writer.enqueue("u1", "k1", byteArrayOf(2)) { true }
            writer.enqueue("u1", "k2", byteArrayOf(9)) { false }
            val pending = writer.takePending()
            assertTrue(pending.isNotEmpty())
            gate.complete(Unit)
            for (job in pending) {
                job.join()
            }
            assertContentEquals(byteArrayOf(2), inner.loadRaw("u1", "k1"))
            assertNull(inner.loadRaw("u1", "k2"))

            writer.enqueue("u1", "k3", byteArrayOf(7)) { true }
            writer.flush()
            assertContentEquals(byteArrayOf(7), inner.loadRaw("u1", "k3"))
        } finally {
            db.close()
        }
    }

    @Test
    fun inMemoryKeyValueStoreSupportsTypedHelpers() = runTest {
        val kv = InMemoryKeyValueStore()
        assertNull(kv.getString("missing"))
        kv.putInt("limit", 256)
        kv.putBoolean("cellular", false)
        kv.putStringList("hist", listOf("a", "b"))
        assertEquals(256, kv.getInt("limit"))
        assertEquals(false, kv.getBoolean("cellular", defaultValue = true))
        assertEquals(listOf("a", "b"), kv.getStringList("hist"))
        kv.remove("limit")
        assertEquals(99, kv.getInt("limit", defaultValue = 99))
    }
}
