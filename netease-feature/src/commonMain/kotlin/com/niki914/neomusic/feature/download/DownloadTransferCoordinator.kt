package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.domain.model.DownloadJob
import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.SavedSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor

internal class DownloadTransferCoordinator(
    private val store: NeteaseDownloadStore,
) {
    private val committer = DownloadCommitter(store, ::checkActive)
    private val progressReported = mutableSetOf<String>()

    fun pump(backgroundIds: Set<String>? = null) {
        val saved = store.currentSession ?: run {
            store.featureLogger.info("Download", "download.pump.skip reason=noSession")
            return
        }
        if (!store.isRestored || store.changingSession) {
            store.featureLogger.info(
                "Download",
                "download.pump.skip reason=lifecycle isRestored=${store.isRestored} changingSession=${store.changingSession}",
            )
            return
        }
        if (store.changingNetwork && backgroundIds == null) {
            store.featureLogger.info("Download", "download.pump.skip reason=changingNetwork")
            return
        }
        val candidates = if (backgroundIds != null) {
            backgroundIds.mapNotNull { store.jobs[it] }.filter { it.stagedFilename != null }
        } else {
            store.jobs.values.toList()
        }
        val orderedJobs = candidates.sortedWith(
            compareBy<DownloadJob>({ it.stagedFilename == null }, { it.id }),
        )
        for (job in orderedJobs) {
            val occupied = store.workers.size + if (job.stagedFilename == null) store.transferring.size else 0
            if (backgroundIds == null && occupied >= MAX_CONCURRENT_JOBS) break
            if (job.cancelled || job.error != null || job.ownerId != saved.profile.userId) continue
            if (job.id in store.unpersistedJobIds) continue
            if (job.id in store.workers || job.id in store.transferring) continue
            val revision = store.sessionScope.revision
            lateinit var worker: Job
            // WHY: LAZY launch prevents finally from removing a different or not-yet-stored worker entry.
            worker = store.storeScope.launch(start = CoroutineStart.LAZY) {
                try {
                    if (job.stagedFilename != null) {
                        committer.finish(job, saved, revision)
                    } else {
                        startTransfer(job, saved, revision)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) { // githooks:ignore bare-catch worker failures transition job to Failed state
                    if (store.sessionScope.isCurrent(revision) && store.jobs[job.id]?.cancelled == false) {
                        store.sessionScope.reportAuthError(error, revision, signedIn = true)
                        fail(job.id, error.message ?: "Download failed")
                    }
                } finally {
                    if (store.workers[job.id] === worker) {
                        store.workers.remove(job.id)
                    }
                    pump()
                }
            }
            store.workers[job.id] = worker
            worker.start()
        }
    }

    private suspend fun startTransfer(job: DownloadJob, saved: SavedSession, revision: Long) {
        val source = store.playbackGateway.downloadSource(
            id = job.metadata.track.id,
            quality = job.requestedQuality,
            credential = saved.credential,
        )
        checkActive(job.id, revision)
        val current = store.jobs[job.id] ?: return
        if (current.stagedFilename != null) return
        store.updateJob(
            job.id,
            current.copy(
                actualQuality = source.quality,
                type = source.type,
                expectedSize = source.size,
            ),
        )
        store.persist()
        checkActive(job.id, revision)
        if (store.jobs[job.id]?.stagedFilename != null) return
        if (store.changingNetwork) {
            store.setTrackState(DownloadState.Queued, job.metadata.track.id)
            return
        }
        store.featureLogger.info(
            "Download",
            "download.source.resolved job=${job.id} track=${job.metadata.track.id} " +
                "type=${source.type} quality=${source.quality} size=${source.size} " +
                "cellular=${store.allowsCellular}",
        )
        val allowsCellular = store.allowsCellular
        store.transferring[job.id] = allowsCellular
        store.transport.startDownload(job.id, source.url, allowsCellular)
        store.featureLogger.info("Download", "download.transport.started job=${job.id}")
        if (job.id in store.transferring &&
            store.jobs[job.id]?.stagedFilename == null &&
            store.jobs[job.id]?.cancelled == false
        ) {
            store.setTrackState(DownloadState.Downloading(0.0), job.metadata.track.id)
        }
    }

    fun receive(event: DownloadTransportEvent) {
        if (!store.isRestored) {
            store.eventsBeforeRestore.add(event)
            return
        }
        when (event) {
            is DownloadTransportEvent.Progress -> {
                if (event.fraction >= 1.0) return
                val job = store.jobs[event.jobId] ?: return
                if (job.cancelled || job.stagedFilename != null) return
                val rounded = floor(event.fraction.coerceAtLeast(0.0) * 100.0) / 100.0
                if (progressReported.add(event.jobId)) {
                    store.featureLogger.info(
                        "Download",
                        "download.progress.first job=${event.jobId} fraction=$rounded",
                    )
                }
                store.setTrackState(DownloadState.Downloading(rounded), job.metadata.track.id)
            }

            is DownloadTransportEvent.Waiting -> {
                val job = store.jobs[event.jobId] ?: return
                if (job.cancelled || job.stagedFilename != null) return
                store.setTrackState(DownloadState.Waiting, job.metadata.track.id)
            }

            is DownloadTransportEvent.Staged -> {
                if (event.stagedFilename != DownloadPathAndCommit.transferFilename(event.jobId)) {
                    store.featureLogger.error(
                        "Download",
                        "download.staged.filename_mismatch job=${event.jobId} " +
                            "expected=${DownloadPathAndCommit.transferFilename(event.jobId)} " +
                            "actual=${event.stagedFilename}",
                    )
                    progressReported.remove(event.jobId)
                    store.transferring.remove(event.jobId)
                    val job = store.jobs[event.jobId]
                    if (job != null && !job.cancelled) {
                        fail(event.jobId, "Staged filename mismatch for job ${event.jobId}")
                        pump()
                    }
                    return
                }
                progressReported.remove(event.jobId)
                store.transferring.remove(event.jobId)
                val job = store.jobs[event.jobId]
                val stagedPath = DownloadPathAndCommit.transferRelativePath(event.jobId)
                if (job == null || job.cancelled) {
                    if (DownloadPathAndCommit.isRegularFile(store.downloadFs, stagedPath)) {
                        store.downloadFs.deleteFile(stagedPath)
                    }
                    return
                }
                val previousWorker = store.workers[event.jobId]
                store.updateJob(event.jobId, job.copy(stagedFilename = event.stagedFilename))
                store.featureLogger.info(
                    "Download",
                    "download.staged job=${event.jobId} file=${event.stagedFilename}",
                )
                store.setTrackState(DownloadState.Processing, job.metadata.track.id)
                val revision = store.sessionScope.revision
                val write = store.enqueuePersistence()
                lateinit var worker: Job
                // WHY: LAZY launch stores the new worker before finally runs and drains any in-flight transfer worker.
                worker = store.storeScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        previousWorker?.join()
                        write.await()
                    } catch (error: CancellationException) {
                        previousWorker?.cancel()
                        withContext(NonCancellable) { previousWorker?.join() }
                        throw error
                    } catch (error: Throwable) { // githooks:ignore bare-catch persist failure transitions job to Failed
                        if (store.sessionScope.isCurrent(revision) && store.jobs[event.jobId]?.cancelled == false) {
                            fail(event.jobId, error.message ?: "Failed to persist staged download")
                        }
                    } finally {
                        if (store.workers[event.jobId] === worker) {
                            store.workers.remove(event.jobId)
                        }
                        pump()
                    }
                }
                store.workers[event.jobId] = worker
                worker.start()
            }

            is DownloadTransportEvent.Failed -> {
                progressReported.remove(event.jobId)
                store.transferring.remove(event.jobId)
                val job = store.jobs[event.jobId] ?: return
                if (job.cancelled || store.changingSession) return
                if (event.isCancelled) {
                    store.setTrackState(DownloadState.Queued, job.metadata.track.id)
                    pump()
                    return
                }
                fail(event.jobId, event.message)
                pump()
            }
        }
    }

    suspend fun restartTransfersForNetworkPolicy() {
        if (!store.hasActivated || store.changingNetwork || store.changingSession) return
        store.changingNetwork = true
        try {
            while (!store.changingSession) {
                val ids = store.transferring
                    .filterValues { policy -> policy != store.allowsCellular }
                    .keys
                    .toSet()
                if (ids.isEmpty()) break
                store.transport.cancel(ids)
                for (id in ids) {
                    store.transferring.remove(id)
                }
            }
        } finally {
            store.changingNetwork = false
        }
        pump()
    }

    suspend fun finishBackgroundDelivery(deliveredIds: Set<String>) {
        store.restore()
        if (!store.isRestored) return
        val ids = deliveredIds + store.restoredStagedIds
        store.restoredStagedIds.removeAll(ids)
        if (ids.any { store.jobs[it]?.stagedFilename != null } && !store.hasActivated) {
            store.invokeResumeBackgroundSession()
        }
        while (true) {
            pump(backgroundIds = ids)
            val active = ids.mapNotNull { store.workers[it] }
            if (active.isEmpty()) break
            active.forEach { it.join() }
        }
        store.awaitPersistenceQuietly()
    }

    private fun checkActive(jobId: String, revision: Long) {
        if (!store.sessionScope.isCurrent(revision) ||
            store.jobs[jobId]?.cancelled != false ||
            store.jobs[jobId]?.ownerId != store.userId
        ) {
            throw DomainError.DownloadFailure(DownloadFailureReason.ACCOUNT_CHANGED)
        }
    }

    private fun fail(jobId: String, message: String) {
        val job = store.jobs[jobId] ?: return
        store.featureLogger.error("Download", "download.failed job=$jobId reason=$message")
        store.updateJob(jobId, job.copy(error = message))
        store.setTrackState(DownloadState.Failed(message), job.metadata.track.id)
        val revision = store.sessionScope.revision
        val write = store.enqueuePersistence()
        store.sessionScope.launchTracked {
            try {
                write.await()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch surface persistence error without crashing
                if (store.sessionScope.isCurrent(revision)) {
                    store.publishError(error.message ?: "Failed to save download state")
                }
            }
        }
    }

    companion object {
        private const val MAX_CONCURRENT_JOBS = 3
    }
}
