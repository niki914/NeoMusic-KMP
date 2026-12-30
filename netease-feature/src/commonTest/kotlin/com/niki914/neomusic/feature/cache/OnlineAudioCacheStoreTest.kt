package com.niki914.neomusic.feature.cache

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.HashDigest
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.RoomKeyValueStore
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class OnlineAudioCacheStoreTest {

    private class MutableClock(var nowMs: Long = 1_700_000_000_000L) : FeatureClock {
        override fun nowEpochMillis(): Long = nowMs
    }

    private fun makeStream(
        id: Long = 1001L,
        quality: AudioQuality = AudioQuality.LOSSLESS,
        ext: String? = "flac",
        size: Long? = null,
        checksum: String? = null,
        url: String = "https://example.com/song/$id.${ext ?: "flac"}",
    ): PlaybackStream = PlaybackStream(
        url = url,
        expiresAtMs = 1_700_000_300_000L,
        quality = quality,
        fileExtension = ext,
        byteCount = size,
        checksum = checksum,
    )

    @Test
    fun disableMeasuresExistingDiskCacheBeforeDeciding() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val dispatcher = StandardTestDispatcher(testScheduler)
            fs.writeBytesAtomically("song.flac", byteArrayOf(1, 2, 3))
            fs.writeBytesAtomically("99/Partial/in-flight.part", byteArrayOf(4, 5, 6, 7))
            val store = OnlineAudioCacheStore(
                fs = fs,
                preferences = InMemoryKeyValueStore(),
                scope = backgroundScope,
                ioDispatcher = dispatcher,
            )
            assertEquals(0L, store.currentState.cachedBytes)
            assertTrue(store.needsDisableConfirmation())
            assertEquals(3L, store.currentState.cachedBytes)
            assertTrue(store.currentState.limit.isEnabled)

            fs.deleteFile("song.flac")
            assertFalse(store.needsDisableConfirmation())
            assertEquals(0L, store.currentState.cachedBytes)
            store.close()
        }
    }

    @Test
    fun preferencesPersistLimitAndCellularPolicy() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val dispatcher = StandardTestDispatcher(testScheduler)
            withFileBackedDatabase { _, openDatabase ->
                val firstDb = openDatabase()
                try {
                    val store = OnlineAudioCacheStore(
                        fs = fs,
                        preferences = RoomKeyValueStore(firstDb.keyValueDao(), ioDispatcher = dispatcher),
                        scope = this,
                        ioDispatcher = dispatcher,
                    )
                    try {
                        assertEquals(OnlineAudioCacheLimit.MB512, store.currentState.limit)
                        assertFalse(store.currentState.allowsCellular)

                        store.setLimit(OnlineAudioCacheLimit.GB1)
                        store.setAllowsCellular(true)
                    } finally {
                        advanceUntilIdle()
                        store.close()
                    }
                } finally {
                    firstDb.close()
                }

                val secondDb = openDatabase()
                try {
                    val reloaded = OnlineAudioCacheStore(
                        fs = fs,
                        preferences = RoomKeyValueStore(secondDb.keyValueDao(), ioDispatcher = dispatcher),
                        scope = this,
                        ioDispatcher = dispatcher,
                    )
                    try {
                        reloaded.loadPreferences()
                        assertEquals(OnlineAudioCacheLimit.GB1, reloaded.currentState.limit)
                        assertTrue(reloaded.currentState.allowsCellular)
                    } finally {
                        advanceUntilIdle()
                        reloaded.close()
                    }
                } finally {
                    secondDb.close()
                }
            }
        }
    }

    @Test
    fun cachedFileLookupRespectsQualityVersionAndDisabledLimit() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = MutableClock(1_700_000_010_000L)
            val store = OnlineAudioCacheStore(
                fs = fs,
                preferences = InMemoryKeyValueStore(),
                scope = backgroundScope,
                clock = clock,
                ioDispatcher = dispatcher,
            )
            val owner = 42L
            val payload = ByteArray(4096) { 0xAB.toByte() }
            val stream = makeStream(id = 7L, quality = AudioQuality.LOSSLESS, ext = "flac", size = payload.size.toLong())
            val key = OnlineAudioCacheStore.cacheKey(7L, stream.quality, stream.contentVersion)
            assertEquals(16, key.length)
            val relativePath = "$owner/Audio/$key.flac"
            fs.writeBytesAtomically(relativePath, payload)
            fs.touchModifiedTime(relativePath, 1_700_000_000_000L)

            store.open(owner)
            store.refreshUsage()
            assertEquals(payload.size.toLong(), store.currentState.cachedBytes)

            val hit = store.cachedFilePath(owner, 7L, stream)
            assertEquals(fs.resolvePath(relativePath), hit)
            val touchedStat = fs.stat(relativePath)
            assertNotNull(touchedStat)
            assertTrue(touchedStat.modifiedAtMs >= 1_700_000_010_000L)

            val highStream = makeStream(id = 7L, quality = AudioQuality.HIGH, ext = "mp3", size = payload.size.toLong())
            assertNull(store.cachedFilePath(owner, 7L, highStream))

            val versionedStream = makeStream(
                id = 7L,
                quality = AudioQuality.LOSSLESS,
                ext = "flac",
                size = payload.size.toLong(),
                checksum = "deadbeef",
            )
            assertNull(store.cachedFilePath(owner, 7L, versionedStream))

            val mp4Stream = makeStream(id = 8L, quality = AudioQuality.HIGH, ext = "mp4", size = 10L)
            assertEquals("m4a", OnlineAudioCacheStore.fileExtension(mp4Stream))
            val unsupportedStream = makeStream(id = 9L, quality = AudioQuality.HIGH, ext = "ogg", size = 10L)
            assertNull(OnlineAudioCacheStore.fileExtension(unsupportedStream))

            store.setLimit(OnlineAudioCacheLimit.DISABLED)
            assertNull(store.cachedFilePath(owner, 7L, stream))
            assertNull(fs.stat(relativePath))
            assertEquals(0L, store.currentState.cachedBytes)
            store.close()
        }
    }

    @Test
    fun manualClearCacheRemovesAllFilesAndResetsUsage() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = OnlineAudioCacheStore(
                fs = fs,
                preferences = InMemoryKeyValueStore(),
                scope = backgroundScope,
                ioDispatcher = dispatcher,
            )
            val owner = 88L
            val relativePath = "$owner/Audio/sample.flac"
            fs.writeBytesAtomically(relativePath, ByteArray(8192) { 0x11 })

            store.open(owner)
            store.refreshUsage()
            assertEquals(8192L, store.currentState.cachedBytes)

            store.clearCache()
            assertEquals(0L, store.currentState.cachedBytes)
            assertFalse(store.currentState.isClearing)
            assertNull(fs.stat(relativePath))
            store.close()
        }
    }

    @Test
    fun accountSwitchRemovesPreviousOwnerCache() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = OnlineAudioCacheStore(
                fs = fs,
                preferences = InMemoryKeyValueStore(),
                scope = backgroundScope,
                ioDispatcher = dispatcher,
            )
            val firstFile = "10/Audio/a.flac"
            val legacyPending = "20/Pending/old.part"
            val stalePartial = "20/Partial/stale.part"
            fs.writeBytesAtomically(firstFile, ByteArray(2048) { 0x22 })
            fs.writeBytesAtomically(legacyPending, byteArrayOf(1))
            fs.writeBytesAtomically(stalePartial, byteArrayOf(2))
            fs.touchModifiedTime(stalePartial, 1_699_999_000_000L)

            val effectDeferred = async(start = CoroutineStart.UNDISPATCHED) { store.effects.first() }
            store.open(20L)
            val effect = effectDeferred.await() as OnlineAudioCacheEffect.FilesInvalidated
            assertTrue(effect.paths.contains(fs.resolvePath(firstFile)))
            assertNull(fs.stat(firstFile))
            assertNull(fs.stat(legacyPending))
            assertNull(fs.stat(stalePartial))
            store.refreshUsage()
            assertEquals(0L, store.currentState.cachedBytes)
            store.close()
        }
    }

    @Test
    fun singleChannelStreamCacheConfigurationCommitsCompletedFileAndVerifiesMd5() =
        withTempDirectory { dir ->
            runTest {
                val fs = platformFileSystem(dir)
                val dispatcher = StandardTestDispatcher(testScheduler)
                val kv = InMemoryKeyValueStore()
                val store = OnlineAudioCacheStore(
                    fs = fs,
                    preferences = kv,
                    scope = backgroundScope,
                    ioDispatcher = dispatcher,
                )
                val owner = 77L
                store.open(owner)

                val payload = ByteArray(16_384) { 0x5A }
                val md5 = HashDigest.md5Hex(payload)
                val stream = makeStream(
                    id = 99L,
                    quality = AudioQuality.LOSSLESS,
                    ext = "flac",
                    size = payload.size.toLong(),
                    checksum = md5,
                )

                val cellularConfig = store.makeStreamCacheConfiguration(owner, 99L, stream, isCellular = true)
                assertTrue(cellularConfig.enabled)
                assertFalse(cellularConfig.prefetchFullTrack)
                assertNotNull(cellularConfig.partialRelativePath)

                val oversized = makeStream(
                    id = 100L,
                    quality = AudioQuality.HI_RES,
                    ext = "flac",
                    size = OnlineAudioCacheStore.MAX_SINGLE_FILE_BYTES + 1L,
                )
                val oversizedPlan = store.makeStreamCacheConfiguration(owner, 100L, oversized, isCellular = false)
                assertFalse(oversizedPlan.enabled)
                assertNull(oversizedPlan.partialRelativePath)

                val wifiConfig = store.makeStreamCacheConfiguration(owner, 99L, stream, isCellular = false)
                assertTrue(wifiConfig.enabled)
                assertTrue(wifiConfig.prefetchFullTrack)
                val badPartial = assertNotNull(wifiConfig.partialRelativePath)
                fs.writeBytesAtomically(badPartial, ByteArray(payload.size) { 0x33 })
                assertNull(wifiConfig.onComplete?.invoke(badPartial, payload.size.toLong()))
                assertNull(fs.stat(badPartial))
                assertNull(store.cachedFilePath(owner, 99L, stream))

                val goodConfig = store.makeStreamCacheConfiguration(owner, 99L, stream, isCellular = false)
                val partialPath = assertNotNull(goodConfig.partialRelativePath)
                fs.writeBytesAtomically(partialPath, payload)
                val committed = goodConfig.onComplete?.invoke(partialPath, payload.size.toLong())
                assertNotNull(committed)
                assertEquals(payload.size.toLong(), store.currentState.cachedBytes)
                assertNull(fs.stat(partialPath))
                store.close()

                val restarted = OnlineAudioCacheStore(
                    fs = fs,
                    preferences = kv,
                    scope = backgroundScope,
                    ioDispatcher = dispatcher,
                )
                restarted.loadPreferences()
                restarted.open(owner)
                assertEquals(committed, restarted.cachedFilePath(owner, 99L, stream))
                assertEquals(payload.size.toLong(), restarted.currentState.cachedBytes)
                restarted.close()
            }
        }

    @Test
    fun removeFollowedImmediatelyByOpenForSameOwnerPreservesNewCache() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
            val store = OnlineAudioCacheStore(
                fs = fs,
                preferences = InMemoryKeyValueStore(),
                scope = this,
                ioDispatcher = dispatcher,
            )
            try {
                val owner = 77L
                val staleFile = "$owner/Audio/stale.flac"
                fs.writeBytesAtomically(staleFile, ByteArray(1024) { 0x01 })

                store.open(owner)
                store.refreshUsage()
                assertEquals(1024L, store.currentState.cachedBytes)

                val invalidated = async(start = CoroutineStart.UNDISPATCHED) { store.effects.first() }
                store.dispatch(OnlineAudioCacheIntent.RemoveOwner(owner))
                store.dispatch(OnlineAudioCacheIntent.OpenOwner(owner))
                advanceUntilIdle()
                assertTrue(invalidated.isCompleted)
                val effect = invalidated.await() as OnlineAudioCacheEffect.FilesInvalidated
                assertTrue(effect.paths.contains(fs.resolvePath(staleFile)))
                store.refreshUsage()

                assertNull(fs.stat(staleFile))
                assertEquals(0L, store.currentState.cachedBytes)
                assertEquals(owner, store.currentState.currentOwnerId)

                val payload = ByteArray(4096) { 0x7E }
                val stream = makeStream(id = 505L, quality = AudioQuality.LOSSLESS, ext = "flac", size = payload.size.toLong())
                val config = store.makeStreamCacheConfiguration(owner, 505L, stream, isCellular = false)
                val partialPath = assertNotNull(config.partialRelativePath)
                fs.writeBytesAtomically(partialPath, payload)
                assertNotNull(config.onComplete?.invoke(partialPath, payload.size.toLong()))
                store.refreshUsage()

                assertNotNull(store.cachedFilePath(owner, 505L, stream))
                assertEquals(payload.size.toLong(), store.currentState.cachedBytes)
            } finally {
                advanceUntilIdle()
                store.close()
            }
        }
    }

    @Test
    fun revokeClearsActiveOwnerWithoutDeletingDiskFiles() = withTempDirectory { dir ->
        runTest {
            val fs = platformFileSystem(dir)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = OnlineAudioCacheStore(
                fs = fs,
                preferences = InMemoryKeyValueStore(),
                scope = backgroundScope,
                ioDispatcher = dispatcher,
            )
            val owner = 33L
            val cached = "$owner/Audio/keep.flac"
            fs.writeBytesAtomically(cached, ByteArray(512) { 0x0F })

            store.open(owner)
            assertEquals(owner, store.currentState.currentOwnerId)

            store.revoke()
            assertNull(store.currentState.currentOwnerId)
            assertNotNull(fs.stat(cached))
            store.close()
        }
    }

    @Test
    fun cacheLimitsMatchDecimalFileDisplayUnits() {
        assertEquals(0L, OnlineAudioCacheLimit.DISABLED.byteLimit)
        assertEquals("关闭缓存", OnlineAudioCacheLimit.DISABLED.title)
        assertEquals(256_000_000L, OnlineAudioCacheLimit.MB256.byteLimit)
        assertEquals("256 MB", OnlineAudioCacheLimit.MB256.title)
        assertEquals(512_000_000L, OnlineAudioCacheLimit.MB512.byteLimit)
        assertEquals("512 MB", OnlineAudioCacheLimit.MB512.title)
        assertEquals(1_000_000_000L, OnlineAudioCacheLimit.GB1.byteLimit)
        assertEquals("1 GB", OnlineAudioCacheLimit.GB1.title)
        assertEquals(2_000_000_000L, OnlineAudioCacheLimit.GB2.byteLimit)
        assertEquals("2 GB", OnlineAudioCacheLimit.GB2.title)
        assertEquals(OnlineAudioCacheLimit.MB512, OnlineAudioCacheLimit.fromLimitMb(999))
        assertEquals(OnlineAudioCacheLimit.GB1, OnlineAudioCacheLimit.fromLimitMb(1024))
    }
}
