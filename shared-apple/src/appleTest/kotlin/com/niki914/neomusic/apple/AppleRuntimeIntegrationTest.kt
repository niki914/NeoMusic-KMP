package com.niki914.neomusic.apple

import com.niki914.neomusic.domain.gateway.CredentialStore
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.feature.download.AudioPostProcessor
import com.niki914.neomusic.feature.download.DownloadTransport
import com.niki914.neomusic.feature.download.DownloadTransportEvent
import com.niki914.neomusic.feature.download.ProcessedAudioResult
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class AppleRuntimeIntegrationTest {

    private class MemoryCredentialStore : CredentialStore {
        private var saved: SavedSession? = null
        override suspend fun read(): SavedSession? = saved
        override suspend fun save(session: SavedSession) {
            saved = session
        }

        override suspend fun delete() {
            saved = null
        }
    }

    private object NoOpDownloadTransport : DownloadTransport {
        override val events: Flow<DownloadTransportEvent> = emptyFlow()
        override suspend fun activeTransferPolicies(): Map<String, Boolean?> = emptyMap()
        override suspend fun startDownload(jobId: String, url: String, allowsCellular: Boolean) = Unit
        override suspend fun cancel(jobIds: Set<String>) = Unit
    }

    private object NoOpPostProcessor : AudioPostProcessor {
        override suspend fun process(
            jobId: String,
            stagedRelativePath: String,
            declaredType: String,
            metadata: DownloadTrack,
            coverBytes: ByteArray?,
            processingDirRelativePath: String,
        ): ProcessedAudioResult = ProcessedAudioResult(stagedRelativePath, declaredType)
    }

    private fun withTempRoot(block: suspend (String) -> Unit) = runTest {
        val dir = "${NSTemporaryDirectory().trimEnd('/')}/neomusic-apple-test-${NSUUID().UUIDString}"
        NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
        try {
            block(dir)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(dir, null)
        }
    }

    @Test
    fun runtimePersistsAcrossCloseAndReopenAndPropagatesNetworkPath() = withTempRoot { root ->
        val paths = NeoMusicApplePaths.under(root)
        val first = NeoMusicAppleRuntime.create(
            paths = paths,
            credentialStore = MemoryCredentialStore(),
            downloadTransport = NoOpDownloadTransport,
            audioPostProcessor = NoOpPostProcessor,
            deviceId = "TEST-DEVICE-01",
        )
        assertEquals("TEST-DEVICE-01", first.deviceId)
        val payload = "cached-page-bytes".encodeToByteArray()
        first.pageCacheMusic.saveRaw("123", "library", payload)
        first.keyValueStore.putString("k", "v")

        val pathController = assertNotNull(first.networkPathController)
        pathController.updateNetworkPath(isOffline = true, isCellular = true)
        assertTrue(first.networkPathMonitor.state.value.isOffline)
        assertTrue(first.networkPathMonitor.state.value.isCellular)
        assertTrue(first.networkPathMonitor.state.value.isNonCellularUnavailable)

        first.close()
        first.close()

        val second = NeoMusicAppleRuntime.create(
            paths = paths,
            credentialStore = MemoryCredentialStore(),
            downloadTransport = NoOpDownloadTransport,
            audioPostProcessor = NoOpPostProcessor,
        )
        try {
            assertEquals("cached-page-bytes", second.pageCacheMusic.loadRaw("123", "library")?.decodeToString())
            assertEquals("v", second.keyValueStore.getString("k"))
        } finally {
            second.close()
        }
    }

    @Test
    fun standalonePageCacheAndAmllCacheStoreRoundTrip() = withTempRoot { root ->
        val cache = NeoMusicAppleRuntime.createPageCache("$root/page", PageCacheNamespaces.HOME)
        try {
            cache.store.saveRaw("guest", "feed", "hello".encodeToByteArray())
            assertEquals("hello", cache.store.loadRaw("guest", "feed")?.decodeToString())
        } finally {
            cache.close()
            cache.close()
        }

        val amllStore = AppleAmllLyricsCacheStore("$root/amll")
        val ttml = "<tt><body><div><p begin=\"00:00.000\" end=\"00:02.000\"><span begin=\"00:00.000\" end=\"00:01.000\">Hi</span></p></div></body></tt>"
        amllStore.saveHit(77L, ttml.encodeToByteArray())
        assertEquals(ttml, amllStore.loadHit(77L)?.decodeToString())
        assertEquals(ttml, amllStore.loadTtmlText(77L))
        val misses = mapOf(99L to 123456L)
        amllStore.saveMisses(misses)
        assertEquals(misses, amllStore.loadMisses())
    }

    @Test
    fun bridgeHelpersCoverLyricsCookiesErrorsAndImages() {
        val parsed = AppleBridgeHelpers.parseLyrics("[00:01.00]Hello\n[00:02.50]World")
        assertEquals(2, parsed.lines.size)
        assertEquals("Hello", parsed.lines[0].text)

        val stored = AppleBridgeHelpers.storedLyricsText("[00:01.00]Hello", "[00:01.00]你好")
        val decoded = AppleBridgeHelpers.decodeStoredLyrics(stored)
        assertEquals("你好", decoded.lines[0].translation)

        val ttmlResult = AppleBridgeHelpers.parseTtmlLyricsResult(
            "<tt><body><div><p begin=\"00:00.000\" end=\"00:02.000\"><span begin=\"00:00.000\" end=\"00:01.000\">Hi</span></p></div></body></tt>",
        )
        assertTrue(ttmlResult.isValidTtml)
        assertTrue(ttmlResult.document.hasWordTimings)

        val credential = AppleBridgeHelpers.extractAuthCredential(
            listOf(
                AppleHttpCookie("MUSIC_U", "abc123", ".music.163.com"),
                AppleHttpCookie("__csrf", "csrf456", ".music.163.com"),
            ),
        )
        assertEquals(AuthCredential("abc123", "csrf456"), credential)
        assertNull(AppleBridgeHelpers.extractAuthCredential(emptyList()))

        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D)
        assertTrue(AppleBridgeHelpers.isSupportedImageResponse(200, "image/png", pngHeader))
        assertFalse(AppleBridgeHelpers.isSupportedImageResponse(404, "image/png", pngHeader))

        val httpInfo = AppleBridgeHelpers.classifyDomainError(DomainError.Http(503, "down"))
        assertEquals("http", httpInfo.kind)
        assertEquals(503, httpInfo.httpStatus)
        assertTrue(httpInfo.isTransient)

        val partialInfo = AppleBridgeHelpers.classifyDomainError(
            DomainError.PartialTrackWrite(
                originalTrackIds = listOf(1L, 2L),
                intermediateTrackIds = listOf(1L, 3L),
                targetTrackIds = listOf(1L, 3L, 4L),
                cause = DomainError.Http(500),
            ),
        )
        assertEquals("partial_track_write", partialInfo.kind)
        assertEquals(2, partialInfo.succeededCount)
        assertEquals(1, partialInfo.failedCount)
        assertTrue(partialInfo.isTransient)

        val writeMsg = AppleBridgeHelpers.classifyDomainError(PlaylistWriteFailure.Message("denied"))
        assertEquals("playlist_write_message", writeMsg.kind)
        assertEquals("denied", writeMsg.message)

        assertEquals("NeoMusic 热歌榜", AppleBridgeHelpers.formatBrandText("云音乐热歌榜"))
        assertTrue(AppleBridgeHelpers.isValidCatalogSongId(10L))
        assertFalse(AppleBridgeHelpers.isValidCatalogSongId(0L))
        assertTrue(AppleBridgeHelpers.isMissingSongPlaceholder("——"))
        assertNull(AppleBridgeHelpers.realSongText("——"))
    }
}
