package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.feature.persistence.createSymlink
import com.niki914.neomusic.feature.persistence.dto.DownloadSnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseDownloadCommitTest {

    @Test
    fun claimsOnlyNewLyricsAndRemovesOnlyIndexedSidecar() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            for (existing in listOf(false, true)) {
                val subDir = "$dir/case-$existing"
                val fs = platformFileSystem(subDir)
                val musicFs = platformFileSystem("$subDir/Music")
                val job = stageJob(fs)
                writeSnapshot(fs, jobs = listOf(job))
                val lyricRel = "网易云/Album [3]/01-02 Song [12].lrc"
                val original = byteArrayOf(0x7f, 0x00, 0x08)
                if (existing) musicFs.writeBytesAtomically(lyricRel, original)
                val store = makeDownloadStore(
                    subDir, this, dispatcher,
                    lyrics = FakeLyricsGateway(RawLyrics("[00:01]Text", "[00:01]翻译")),
                )
                try {
                    store.activate(sampleSession(1L))
                    store.waitForProcessing()
                    assertNotNull(store.resourcePath(12L))
                    if (existing) {
                        assertNull(store.currentState.records[12L]?.lyricsRelativePath)
                        assertTrue(musicFs.readBytes(lyricRel)!!.contentEquals(original))
                    } else {
                        assertNotNull(store.lyricsPath(12L))
                        assertTrue(musicFs.readText(lyricRel)!!.contains("翻译"))
                    }
                    store.remove(listOf(12L))
                    assertNull(store.resourcePath(12L))
                    assertNull(store.lyricsPath(12L))
                    if (existing) assertTrue(musicFs.readBytes(lyricRel)!!.contentEquals(original))
                    else assertNull(musicFs.stat(lyricRel))
                } finally {
                    store.waitForProcessing()
                    store.close()
                }
            }
        }
    }

    @Test
    fun indexFailureRollsBackOnlyClaimedFilesAndKeepsReplacedSidecar() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            val musicFs = platformFileSystem("$dir/Music")
            val job = stageJob(fs)
            writeSnapshot(fs, jobs = listOf(job))
            val writeStarted = CompletableDeferred<Unit>()
            val releaseWrite = CompletableDeferred<Unit>()
            val store = makeDownloadStore(
                dir, this, dispatcher,
                lyrics = FakeLyricsGateway(RawLyrics("[00:01]Text", "")),
                indexWriter = { json ->
                    val dto = FeatureJson.decodeFromString<DownloadSnapshotDto>(json)
                    if (dto.records.isNotEmpty()) {
                        writeStarted.complete(Unit)
                        releaseWrite.await()
                        throw IllegalStateException("disk full")
                    }
                    fs.writeTextAtomically("index.json", json)
                },
            )
            try {
                store.activate(sampleSession(1L))
                writeStarted.await()
                val audioRel = assertNotNull(store.currentState.records[12L]?.relativePath)
                val lyricRel = assertNotNull(store.currentState.records[12L]?.lyricsRelativePath)
                assertEquals(12L, store.recordedSongId(audioRel))
                val replacement = byteArrayOf(0x00, 0x11, 0x22)
                musicFs.writeBytesAtomically(lyricRel, replacement)
                releaseWrite.complete(Unit)
                store.waitForProcessing()
                assertTrue(store.currentState.states[12L] is DownloadState.Failed)
                assertNull(store.currentState.records[12L])
                assertNull(store.recordedSongId(audioRel))
                assertNull(musicFs.stat(audioRel))
                assertTrue(musicFs.readBytes(lyricRel)!!.contentEquals(replacement))
            } finally {
                releaseWrite.complete(Unit)
                store.waitForProcessing()
                store.close()
            }
        }
    }

    @Test
    fun interruptedCommitRequiresMatchingFileIdentityProof() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            for (claimed in listOf(false, true)) {
                val subDir = "$dir/proof-$claimed"
                val fs = platformFileSystem(subDir)
                val musicFs = platformFileSystem("$subDir/Music")
                val relative = "网易云/Album [3]/01-02 Song [12].flac"
                val job = stageJob(fs).copy(destinationRelativePath = relative)
                writeSnapshot(fs, jobs = listOf(job))
                val bytes = "fLaC-fixture".encodeToByteArray()
                if (claimed) {
                    val prepared = "Processing/${job.id}/99999999-9999-4999-8999-999999999999.flac"
                    fs.writeBytesAtomically(prepared, bytes)
                    assertTrue(DownloadPathAndCommit.claimFile(fs, prepared, musicFs, relative))
                } else {
                    musicFs.writeBytesAtomically(relative, bytes)
                }
                val store = makeDownloadStore(subDir, this, dispatcher)
                try {
                    store.activate(sampleSession(1L))
                    store.waitForProcessing()
                    assertTrue(musicFs.readBytes(relative)!!.contentEquals(bytes))
                    if (claimed) {
                        assertEquals(musicFs.resolvePath(relative), store.resourcePath(12L))
                    } else {
                        assertNull(store.currentState.records[12L])
                        assertTrue(store.currentState.states[12L] is DownloadState.Failed)
                    }
                } finally {
                    store.waitForProcessing()
                    store.close()
                }
            }
        }
    }

    @Test
    fun availabilityAndRemovalRejectSymlinksDirectoriesAndTraversal() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            val musicFs = platformFileSystem("$dir/Music")
            val outsideDir = "$dir/elsewhere"
            platformFileSystem(outsideDir).writeTextAtomically("keep.flac", "outside")
            musicFs.ensureDirectory("网易云/Album")
            createSymlink(outsideDir, musicFs.resolvePath("网易云/Linked"))
            createSymlink("$outsideDir/keep.flac", musicFs.resolvePath("网易云/Album/Linked.flac"))
            createSymlink("$outsideDir/keep.flac", musicFs.resolvePath("网易云/Album/Linked.lrc"))
            musicFs.writeTextAtomically("网易云/Album/Directory.flac/child.txt", "outside")
            musicFs.writeTextAtomically("网易云/Album/Unrelated.lrc", "outside")
            val paths = listOf(
                "网易云/Linked/keep.flac",
                "网易云/Album/Linked.flac",
                "网易云/Album/Directory.flac",
                "网易云/Album/../../elsewhere/keep.flac",
            )
            val records = paths.mapIndexed { index, path ->
                DownloadRecord(
                    metadata = sampleDownloadTrack(12L + index),
                    relativePath = path,
                    lyricsRelativePath = if (index == 1) "网易云/Album/Linked.lrc" else "网易云/Album/Unrelated.lrc",
                    quality = AudioQuality.LOSSLESS,
                    downloadedAtMs = 1_700_000_000_000L,
                    ownerId = 1L,
                )
            }
            writeSnapshot(fs, records = records)
            val store = makeDownloadStore(dir, this, dispatcher)
            try {
                store.restore()
                assertTrue(store.currentState.availableFileIds.isEmpty())
                for (record in records) {
                    assertNull(store.resourcePath(record.trackId))
                    assertNull(store.lyricsPath(record.trackId))
                    assertTrue(store.isMissingDownloadFile(record.relativePath))
                }
                store.remove(records.map { it.trackId })
                assertEquals("outside", platformFileSystem(outsideDir).readText("keep.flac"))
                assertEquals("outside", musicFs.readText("网易云/Album/Directory.flac/child.txt"))
                assertEquals("outside", musicFs.readText("网易云/Album/Unrelated.lrc"))
                assertTrue(musicFs.stat("网易云/Linked")?.isSymlink == true)
                assertTrue(musicFs.stat("网易云/Album/Linked.flac")?.isSymlink == true)
                assertTrue(musicFs.stat("网易云/Album/Linked.lrc")?.isSymlink == true)
            } finally {
                store.waitForProcessing()
                store.close()
            }
        }
    }

    @Test
    fun truncatedTransferFailsAndBackgroundDeliveryFinishesStagedJob() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            val badJob = stageJob(fs, expectedSize = 999L)
            writeSnapshot(fs, jobs = listOf(badJob))
            val store = makeDownloadStore(dir, this, dispatcher)
            try {
                store.restore()
                store.activate(sampleSession(1L))
                store.waitForProcessing()
                assertNull(store.currentState.records[12L])
                assertNull(store.resourcePath(12L))
                assertTrue(store.currentState.states[12L] is DownloadState.Failed)
            } finally {
                store.waitForProcessing()
                store.close()
            }
            val bgDir = "$dir/bg"
            val bgFs = platformFileSystem(bgDir)
            val job = stageJob(bgFs, jobId = "77777777-7777-4777-8777-777777777777")
            val filename = checkNotNull(job.stagedFilename)
            val payload = checkNotNull(bgFs.readBytes("Transfers/$filename"))
            bgFs.deleteFile("Transfers/$filename")
            writeSnapshot(bgFs, jobs = listOf(job.copy(stagedFilename = null)))
            val transport = FakeDownloadTransport()
            val bgStore = makeDownloadStore(bgDir, this, dispatcher, transport = transport)
            try {
                bgStore.restore()
                transport.eventFlow.emit(DownloadTransportEvent.Progress(job.id, 0.75))
                transport.eventFlow.emit(DownloadTransportEvent.Progress(job.id, 1.0))
                advanceUntilIdle()
                assertEquals(DownloadState.Downloading(0.75), bgStore.currentState.states[12L])
                bgFs.writeBytesAtomically("Transfers/$filename", payload)
                transport.eventFlow.emit(DownloadTransportEvent.Staged(job.id, filename))
                advanceUntilIdle()
                assertEquals(DownloadState.Processing, bgStore.currentState.states[12L])
                bgStore.activate(sampleSession(1L))
                bgStore.finishBackgroundDelivery(setOf(job.id))
                bgStore.waitForProcessing()
                assertEquals(DownloadState.Downloaded, bgStore.currentState.states[12L])
                assertNotNull(bgStore.resourcePath(12L))
            } finally {
                bgStore.waitForProcessing()
                bgStore.close()
            }
        }
    }

    @Test
    fun waitingEventSetsStateAndStagedMismatchFailsJob() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            val job = stageJob(fs, jobId = "22222222-2222-4222-8222-222222222222")
                .copy(stagedFilename = null)
            fs.deleteFile("Transfers/${job.id}.transfer")
            writeSnapshot(fs, jobs = listOf(job))
            val transport = FakeDownloadTransport()
            val store = makeDownloadStore(dir, this, dispatcher, transport = transport)
            try {
                store.restore()
                transport.eventFlow.emit(DownloadTransportEvent.Waiting(job.id))
                advanceUntilIdle()
                assertEquals(DownloadState.Waiting, store.currentState.states[12L])
                transport.eventFlow.emit(DownloadTransportEvent.Staged(job.id, "wrong-name.transfer"))
                advanceUntilIdle()
                val state = store.currentState.states[12L]
                assertTrue(state is DownloadState.Failed && state.message.contains("mismatch"))
                assertFalse(job.id in store.transferring)
            } finally {
                store.waitForProcessing()
                store.close()
            }
        }
    }

    @Test
    fun pathSanitizationAndArtworkLruEviction() = runTest {
        assertEquals("a_b_c", DownloadPathAndCommit.sanitizeComponent(" a/b:c ", "fallback"))
        assertEquals("fallback", DownloadPathAndCommit.sanitizeComponent("..", "fallback"))
        assertFalse(DownloadPathAndCommit.validateOwnedRelativePath("Other/song.flac"))
        assertFalse(DownloadPathAndCommit.validateOwnedRelativePath("网易云/../evil.flac"))
        val cache = CoverArtworkLruCache(maxEntries = 2, maxBytes = 10L)
        cache.put("a", byteArrayOf(1, 2, 3, 4))
        cache.put("b", byteArrayOf(5, 6, 7, 8))
        assertNotNull(cache.get("a"))
        cache.put("c", byteArrayOf(9, 10, 11, 12))
        assertNull(cache.get("b"))
        assertNotNull(cache.get("a"))
        assertNotNull(cache.get("c"))
    }
}
