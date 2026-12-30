package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.feature.persistence.dto.DownloadSnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

internal class DownloadLifecycle(
    private val store: NeteaseDownloadStore,
    private val coordinator: DownloadTransferCoordinator,
    private val clearPlans: () -> Unit,
) {
    private var restoreJob: Job? = null

    suspend fun restore() {
        restoreJob?.let {
            it.join()
            return
        }
        if (store.isRestored) return
        val job = store.storeScope.launch { performRestore() }
        restoreJob = job
        try {
            job.join()
        } finally {
            if (restoreJob === job) restoreJob = null
        }
    }

    private suspend fun performRestore() {
        store.loadPreferencesIfUnmodified()
        try {
            val raw = withContext(store.ioDispatcher) { store.indexStore.readTextStrict() }
            val snapshot = raw?.let { FeatureJson.decodeFromString<DownloadSnapshotDto>(it) }
            if (snapshot != null) applyRestoredSnapshot(snapshot)
            store.transferring = store.transport.activeTransferPolicies().toMutableMap()
            restoreJobStatesAndSources()
            val available = withContext(store.ioDispatcher) {
                DownloadPathAndCommit.availableTrackIds(store.musicFs, store.records)
            }
            store.availableFileIds = available.toMutableSet()
            for (id in available) store.states[id] = DownloadState.Downloaded
            attachRestoredStagedFiles()
            if (snapshot != null) {
                val keep = store.jobs.keys + store.transferring.keys
                withContext(store.ioDispatcher) { DownloadPathAndCommit.recoverStaging(store.downloadFs, keep) }
            }
            if (store.error == store.storageRestoreError) store.error = null
            store.storageRestoreError = null
            store.isRestored = true
            val buffered = store.eventsBeforeRestore.toList()
            store.eventsBeforeRestore.clear()
            for (event in buffered) coordinator.receive(event)
            store.syncState()
            store.emitRecordsChanged()
        } catch (error: CancellationException) {
            throw error
        } catch (error: SerializationException) {
            handleRestoreFailure(error)
        } catch (error: IllegalArgumentException) {
            handleRestoreFailure(error)
        } catch (error: IllegalStateException) {
            handleRestoreFailure(error)
        }
    }

    private fun applyRestoredSnapshot(snapshot: DownloadSnapshotDto) {
        store.records.clear()
        for (dto in snapshot.records) {
            val record = dto.toDomain()
            store.records[record.trackId] = record
        }
        store.invalidateRecordPathIndex()
        store.collections.clear()
        for (dto in snapshot.collections) {
            val collection = dto.toDomain()
            store.collections[collection.key] = collection
        }
        store.jobs.clear()
        store.jobIdsByTrack.clear()
        store.jobSources.clear()
        for (dto in snapshot.jobs) {
            val job = dto.toDomain()
            store.updateJob(job.id, job)
        }
    }

    private fun restoreJobStatesAndSources() {
        for (job in store.jobs.values) {
            if (job.cancelled) continue
            store.states[job.metadata.track.id] =
                job.error?.let { DownloadState.Failed(it) } ?: DownloadState.Queued
            val persistedSources = job.sources
            when {
                persistedSources != null -> store.jobSources[job.id] = persistedSources.toMutableSet()
                job.isSongSelection == true ->
                    store.jobSources[job.id] = mutableSetOf(DownloadPathAndCommit.SELECTION_SOURCE_KEY)
                else -> {
                    val inferred = store.collections.values
                        .filter { it.ownerId == job.ownerId && job.metadata.track.id in it.orderedTrackIds }
                        .map { it.key }
                        .toMutableSet()
                    if (inferred.isNotEmpty()) store.jobSources[job.id] = inferred
                }
            }
        }
    }

    private suspend fun attachRestoredStagedFiles() {
        for (id in store.jobs.keys.toList()) {
            if (id in store.transferring) continue
            val current = store.jobs[id] ?: continue
            val filename = DownloadPathAndCommit.transferFilename(id)
            val stagedPath = DownloadPathAndCommit.transferRelativePath(id)
            val hasFile = withContext(store.ioDispatcher) {
                DownloadPathAndCommit.isDirectory(store.downloadFs, DownloadPathAndCommit.TRANSFERS_DIR) &&
                    DownloadPathAndCommit.isRegularFile(store.downloadFs, stagedPath)
            }
            if (hasFile) store.updateJob(id, current.copy(stagedFilename = filename))
            if (store.jobs[id]?.stagedFilename != null) store.restoredStagedIds.add(id)
        }
    }

    private suspend fun handleRestoreFailure(failure: Throwable) {
        store.transport.activeTransferPolicies()
        val message = "读取下载记录失败：${failure.message ?: "索引文件损坏"}"
        store.storageRestoreError = message
        store.error = message
        store.syncState()
        store.emitError(message)
    }

    suspend fun activate(session: SavedSession?) {
        restore()
        currentCoroutineContext().ensureActive()
        if (!store.isRestored) return
        val sameIdentity = store.userId == session?.profile?.userId &&
            store.currentSession?.credential == session?.credential
        if (store.hasActivated && !store.changingSession && sameIdentity) {
            store.currentSession = session
            coordinator.restartTransfersForNetworkPolicy()
            return
        }
        store.changingSession = true
        val revision = store.sessionScope.advance()
        store.currentSession = session
        store.userId = session?.profile?.userId
        val obsolete = store.jobs.values
            .filter { it.cancelled || it.ownerId != session?.profile?.userId || (store.hasActivated && !sameIdentity) }
            .map { it.id }
            .toSet()
        for (id in obsolete) store.jobs[id]?.let { store.updateJob(id, it.copy(cancelled = true)) }
        val transfers = obsolete + store.transferring.keys.filter { it !in store.jobs }
        clearPlans()
        val activeWorkers = store.workers.values.toList()
        activeWorkers.forEach { it.cancel() }
        store.transport.cancel(transfers)
        store.sessionScope.cancelAndDrain()
        activeWorkers.forEach { it.join() }
        if (!store.sessionScope.isCurrent(revision)) return
        store.workers.clear()
        for (id in transfers) store.transferring.remove(id)
        for (id in obsolete) {
            val job = store.jobs[id] ?: continue
            store.cleanupTransfer(job)
            if (job.metadata.track.id !in store.availableFileIds) {
                store.states.remove(job.metadata.track.id)
            }
            store.updateJob(id, null)
        }
        store.jobSources.keys.retainAll(store.jobs.keys)
        store.hasActivated = true
        store.changingSession = false
        try {
            store.persist()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch expose persist failure without breaking logout
            if (store.sessionScope.isCurrent(revision)) {
                store.error = error.message ?: "Failed to save download state"
            }
        }
        if (!store.sessionScope.isCurrent(revision)) return
        store.syncState()
        coordinator.restartTransfersForNetworkPolicy()
    }
}
