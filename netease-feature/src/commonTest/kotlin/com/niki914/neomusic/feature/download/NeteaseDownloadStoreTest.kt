package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadCollectionKind
import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseDownloadStoreTest {

    @Test
    fun corruptIndexReportsErrorWithoutOverwritingAndRecoversAfterRepair() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            fs.writeTextAtomically("index.json", "incomplete")
            val store = makeDownloadStore(dir, this, dispatcher)
            try {
                store.restore()
                assertFalse(store.currentState.isRestored)
                assertNotNull(store.currentState.storageRestoreError)
                assertEquals("incomplete", fs.readText("index.json"))
                store.activate(sampleSession(1L))
                assertNull(store.currentState.userId)
                assertFalse(store.currentState.isRestored)
                writeSnapshot(fs)
                store.restore()
                assertTrue(store.currentState.isRestored)
                assertNull(store.currentState.storageRestoreError)
                store.activate(sampleSession(1L))
                assertEquals(1L, store.currentState.userId)
            } finally {
                store.waitForProcessing()
                store.close()
            }
        }
    }

    @Test
    fun restorePrunesOnlyOrphanStagingArtifacts() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            val liveId = "11111111-1111-4111-8111-111111111111"
            val orphanId = "22222222-2222-4222-8222-222222222222"
            val otherId = "33333333-3333-4333-8333-333333333333"
            val job = stageJob(fs, jobId = liveId)
            val leaf = "44444444-4444-4444-8444-444444444444.partial"
            fs.writeTextAtomically("Transfers/$orphanId.transfer", "orphan")
            fs.writeTextAtomically("Transfers/keep.transfer", "keep")
            fs.writeTextAtomically("Processing/$orphanId/$leaf", "orphan")
            fs.writeTextAtomically("Processing/$liveId/$leaf", "live")
            fs.writeTextAtomically("Processing/$otherId/notes.txt", "notes")
            writeSnapshot(fs, jobs = listOf(job))
            val store = makeDownloadStore(dir, this, dispatcher)
            try {
                store.restore()
                assertNull(fs.stat("Transfers/$orphanId.transfer"))
                assertNull(fs.stat("Processing/$orphanId"))
                assertNotNull(fs.stat("Transfers/$liveId.transfer"))
                assertNotNull(fs.stat("Transfers/keep.transfer"))
                assertNotNull(fs.stat("Processing/$liveId/$leaf"))
                assertNotNull(fs.stat("Processing/$otherId/notes.txt"))
            } finally {
                store.waitForProcessing()
                store.close()
            }
        }
    }

    @Test
    fun cellularRestrictionAndSettingsPersistAcrossColdRestart() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val kv = InMemoryKeyValueStore()
            val first = makeDownloadStore(dir, this, dispatcher, kv = kv)
            try {
                first.restore()
                assertEquals(AudioQuality.LOSSLESS, first.currentState.quality)
                assertTrue(first.currentState.allowsCellular)
                first.setQuality(AudioQuality.HI_RES)
                first.setAllowsCellular(false)
                first.updateNonCellularPath(unavailable = true)
                assertEquals(DownloadState.Waiting, first.currentState.presentationState(DownloadState.Queued))
                assertEquals(DownloadState.Waiting, first.currentState.presentationState(DownloadState.Downloading(0.4)))
                assertEquals(DownloadState.Processing, first.currentState.presentationState(DownloadState.Processing))
                assertEquals(DownloadState.Downloaded, first.currentState.presentationState(DownloadState.Downloaded))
                assertEquals(DownloadState.Failed("x"), first.currentState.presentationState(DownloadState.Failed("x")))
                first.updateNonCellularPath(unavailable = false)
                assertEquals(DownloadState.Downloading(0.4), first.currentState.presentationState(DownloadState.Downloading(0.4)))
            } finally {
                first.waitForProcessing()
                first.close()
            }
            val second = makeDownloadStore(dir, this, dispatcher, kv = kv)
            try {
                second.restore()
                assertEquals(AudioQuality.HI_RES, second.currentState.quality)
                assertFalse(second.currentState.allowsCellular)
            } finally {
                second.waitForProcessing()
                second.close()
            }
        }
    }

    @Test
    fun ownershipProvenanceSharesJobAndOnlyLastSourceStopsIt() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val releasePlanning = CompletableDeferred<Unit>()
            val planningStarted = CompletableDeferred<Unit>()
            val store = makeDownloadStore(
                dir, this, dispatcher,
                playback = FakePlaybackGateway(tracksHandler = { ids ->
                    if (ids == listOf(99L)) {
                        planningStarted.complete(Unit)
                        releasePlanning.await()
                    }
                    ids.map(::sampleDownloadTrack)
                }),
            )
            try {
                store.restore()
                store.activate(sampleSession(1L))
                store.changingNetwork = true
                store.enqueueTracks(listOf(13L))
                store.enqueueTracks(listOf(12L, 13L, 14L), localPlaylistId = "a")
                store.enqueueTracks(listOf(12L), localPlaylistId = "b")
                assertFalse(store.isSongSelection(12L))
                assertFalse(store.isSongSelection(13L))
                assertEquals(setOf("local:a", "local:b"), store.ownedSources(12L))
                assertEquals(setOf("selection", "local:a"), store.ownedSources(13L))
                store.playlistTracksRemoved("local:a", setOf(12L, 13L, 14L))
                advanceUntilIdle()
                assertNull(store.currentState.states[14L])
                assertEquals(DownloadState.Queued, store.currentState.states[12L])
                assertEquals(DownloadState.Queued, store.currentState.states[13L])
                assertTrue(store.isSongSelection(13L))
                store.stopTrackSelection(listOf(12L), localPlaylistId = "b")
                assertNull(store.currentState.states[12L])
                assertEquals(DownloadState.Queued, store.currentState.states[13L])
                val activePlan = async { store.enqueueTracks(listOf(99L), localPlaylistId = "p") }
                planningStarted.await()
                store.playlistTracksRemoved("local:p", setOf(99L))
                releasePlanning.complete(Unit)
                activePlan.await()
                advanceUntilIdle()
                assertNull(store.currentState.states[99L])
            } finally {
                store.waitForProcessing()
                store.close()
            }
        }
    }

    @Test
    fun sessionSwitchAndProfileRefreshRespectActiveProcessing() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            val job = stageJob(fs)
            writeSnapshot(fs, jobs = listOf(job))
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val store = makeDownloadStore(
                dir, this, dispatcher,
                postProcessor = FakeAudioPostProcessor(fs) { _, src, _, _, procDir ->
                    started.complete(Unit)
                    gate.await()
                    val out = "$procDir/processed.flac"
                    fs.writeBytesAtomically(out, checkNotNull(fs.readBytes(src)))
                    ProcessedAudioResult(out, "flac")
                },
            )
            try {
                store.restore()
                val original = sampleSession(1L)
                store.activate(original)
                started.await()
                val rev = store.currentState.sessionRevision
                store.activate(SavedSession(UserProfile(1L, "Renamed", "https://ex/a.jpg"), original.credential))
                assertEquals(rev, store.currentState.sessionRevision)
                assertEquals(DownloadState.Processing, store.currentState.states[12L])
                gate.complete(Unit)
                store.waitForProcessing()
                assertEquals(DownloadState.Downloaded, store.currentState.states[12L])
                val filePath = assertNotNull(store.resourcePath(12L))
                store.activate(null)
                assertEquals(filePath, store.resourcePath(12L))
                assertEquals(DownloadState.Downloaded, store.currentState.states[12L])
            } finally {
                gate.complete(Unit)
                store.waitForProcessing()
                store.close()
            }
        }
    }

    @Test
    fun differentAccountCancelsRestoredTransferAndRemoveCollectionKeepsFile() = withTempDirectory { dir ->
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val fs = platformFileSystem(dir)
            val job = stageJob(fs)
            writeSnapshot(fs, jobs = listOf(job))
            val otherAccountStore = makeDownloadStore(dir, this, dispatcher)
            try {
                otherAccountStore.restore()
                otherAccountStore.activate(sampleSession(2L))
                otherAccountStore.waitForProcessing()
                assertTrue(otherAccountStore.currentState.records.isEmpty())
                assertNull(fs.stat("Transfers/${job.stagedFilename}"))
            } finally {
                otherAccountStore.waitForProcessing()
                otherAccountStore.close()
            }
            val job2 = stageJob(fs, jobId = "55555555-5555-4555-8555-555555555555")
            val collection = DownloadCollection(DownloadCollectionKind.PLAYLIST, 55L, 1L, "List", "User", listOf(12L))
            writeSnapshot(fs, collections = listOf(collection), jobs = listOf(job2))
            val store = makeDownloadStore(dir, this, dispatcher)
            try {
                store.restore()
                store.activate(sampleSession(1L))
                store.waitForProcessing()
                assertNotNull(store.resourcePath(12L))
                store.removeCollection(collection.key)
                assertNull(store.currentState.collections[collection.key])
                assertNotNull(store.resourcePath(12L))
            } finally {
                store.waitForProcessing()
                store.close()
            }
            val reopened = makeDownloadStore(dir, this, dispatcher)
            try {
                reopened.restore()
                assertNull(reopened.currentState.collections[collection.key])
                assertNotNull(reopened.resourcePath(12L))
            } finally {
                reopened.waitForProcessing()
                reopened.close()
            }
        }
    }
}
