package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DownloadRemover(
    private val store: NeteaseDownloadStore,
    private val planner: DownloadPlanner,
    private val onPump: () -> Unit,
) {
    suspend fun stopCollection(key: String) {
        val revision = store.sessionScope.revision
        planner.cancelPlan(key)
        if (!store.sessionScope.isCurrent(revision)) return
        stopOwnedJobs(key)
    }

    suspend fun removeCollection(key: String) {
        planner.cancelPlanDeferred(key)
        val removed = store.collections.remove(key) ?: return
        store.syncState()
        store.emitRecordsChanged()
        try {
            store.persist()
        } catch (error: CancellationException) {
            restoreCollectionIfMissing(key, removed)
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch restore collection on persist failure
            restoreCollectionIfMissing(key, removed)
            throw error
        }
        if (key !in store.collections && removed.ownerId == store.userId) {
            applyPlaylistRemovals(key, removed.orderedTrackIds.toSet())?.join()
        }
    }

    private fun restoreCollectionIfMissing(key: String, removed: DownloadCollection) {
        if (key !in store.collections) {
            store.collections[key] = removed
            store.syncState()
            store.emitRecordsChanged()
        }
    }

    fun playlistTracksRemoved(key: String, trackIds: Set<Long>) {
        if (store.changingSession || trackIds.isEmpty()) return
        if (planner.recordRemovedTracksIfPlanning(key, trackIds)) return
        applyPlaylistRemovals(key, trackIds)
    }

    internal fun applyPlaylistRemovals(key: String, trackIds: Set<Long>): Job? {
        val active = store.jobSources.entries.mapNotNull { (id, sources) ->
            if (key !in sources) return@mapNotNull null
            val job = store.jobs[id] ?: return@mapNotNull null
            if (job.ownerId != store.userId || job.cancelled || job.error != null || id in store.committingJobs) return@mapNotNull null
            job
        }
        if (active.isEmpty()) return null
        var changed = false
        var collectionChanged = false
        val stopping = mutableSetOf<String>()
        for (job in active) {
            if (job.metadata.track.id !in trackIds) continue
            val sources = store.jobSources[job.id] ?: continue
            sources.remove(key)
            var updated = job.copy(sources = sources.toSet())
            changed = true
            if (sources == setOf(DownloadPathAndCommit.SELECTION_SOURCE_KEY)) {
                updated = updated.copy(isSongSelection = true)
            }
            store.updateJob(job.id, updated)
            if (sources.isEmpty() && updated.isSongSelection != true && job.metadata.track.id !in store.availableFileIds) {
                stopping.add(job.id)
            }
        }
        val collection = store.collections[key]
        if (collection != null && collection.ownerId == store.userId) {
            val remaining = collection.orderedTrackIds.filter { it !in trackIds }
            if (remaining.size != collection.orderedTrackIds.size) {
                if (remaining.isEmpty()) store.collections.remove(key)
                else store.collections[key] = collection.copy(orderedTrackIds = remaining)
                changed = true
                collectionChanged = true
            }
        }
        if (!changed) return null
        val affectedTracks = stopping.mapNotNull { store.jobs[it]?.metadata?.track?.id }.toSet()
        cancelJobs(stopping)
        store.syncState()
        if (collectionChanged) store.emitRecordsChanged()
        return store.storeScope.launch { finishStopping(stopping, affectedTracks) }
    }

    suspend fun stopTrackSelection(trackIds: List<Long>, localPlaylistId: String?) {
        val revision = store.sessionScope.revision
        val key = DownloadPathAndCommit.songPlanKey(trackIds.toSet().sorted(), localPlaylistId)
        planner.cancelPlan(key)
        if (!store.sessionScope.isCurrent(revision)) return
        if (localPlaylistId != null) stopOwnedJobs(key) else stop(trackIds)
    }

    private suspend fun stopOwnedJobs(key: String) {
        val owned = store.jobSources.entries.mapNotNull { (id, sources) ->
            if (key !in sources) return@mapNotNull null
            val job = store.jobs[id] ?: return@mapNotNull null
            if (job.cancelled) return@mapNotNull null
            job
        }
        var changed = false
        val stopping = mutableSetOf<String>()
        for (job in owned) {
            val sources = store.jobSources[job.id] ?: continue
            sources.remove(key)
            var updated = job.copy(sources = sources.toSet())
            changed = true
            if (sources == setOf(DownloadPathAndCommit.SELECTION_SOURCE_KEY)) {
                updated = updated.copy(isSongSelection = true)
            }
            store.updateJob(job.id, updated)
            if (sources.isEmpty() && job.id !in store.committingJobs) stopping.add(job.id)
        }
        var removedEmptyCollection = false
        val collection = store.collections[key]
        if (collection != null &&
            collection.orderedTrackIds.none { it in store.availableFileIds || store.resourcePath(it) != null }
        ) {
            store.collections.remove(key)
            removedEmptyCollection = true
        }
        if (stopping.isNotEmpty()) {
            val affectedTracks = stopping.mapNotNull { store.jobs[it]?.metadata?.track?.id }.toSet()
            cancelJobs(stopping)
            store.syncState()
            if (removedEmptyCollection) store.emitRecordsChanged()
            finishStopping(stopping, affectedTracks)
            return
        }
        if (!changed && !removedEmptyCollection) return
        try {
            store.persist()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch expose persist error
            store.publishError(error.message ?: "Failed to save download state")
        }
        store.syncState()
        if (removedEmptyCollection) store.emitRecordsChanged()
    }

    suspend fun stop(trackIds: List<Long>) {
        val tracks = trackIds.toSet()
        val ids = tracks.flatMap { store.jobIdsByTrack[it].orEmpty() }.toSet()
        cancelJobs(ids)
        finishStopping(ids, tracks)
    }

    private fun cancelJobs(ids: Set<String>) {
        for (id in ids) {
            store.jobs[id]?.let { store.updateJob(id, it.copy(cancelled = true)) }
            store.workers[id]?.cancel()
        }
    }

    private suspend fun finishStopping(ids: Set<String>, tracks: Set<Long>) {
        store.transport.cancel(ids)
        for (id in ids) {
            store.workers[id]?.join()
            store.jobs[id]?.let { store.cleanupTransfer(it) }
            store.updateJob(id, null)
        }
        for (id in ids) store.transferring.remove(id)
        for (trackId in tracks) {
            if (trackId in store.availableFileIds) continue
            val hasCurrentJob = store.jobIdsByTrack[trackId]?.any { store.jobs[it]?.cancelled == false } == true
            if (!hasCurrentJob) store.states.remove(trackId)
        }
        try {
            store.persist()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch surface persist failure without blocking pump
            store.publishError(error.message ?: "Failed to save download state")
        }
        store.syncState()
        onPump()
    }

    suspend fun remove(trackIds: List<Long>) {
        val distinctIds = trackIds.toSet()
        store.featureLogger.info("Download", "action.download.remove count=${distinctIds.size}")
        stop(distinctIds.toList())
        val removedFiles = mutableListOf<String>()
        val removedRecords = mutableListOf<DownloadRecord>()
        var finalized = false
        fun finalizeRemovals() {
            if (finalized) return
            finalized = true
            val missing = distinctIds.filter { store.resourcePath(it) == null }.toSet()
            for (id in missing) store.states.remove(id)
            store.availableFileIds.removeAll(missing)
            store.syncState()
            store.emitRemovals(removedRecords.toList(), removedFiles.toList())
        }
        try {
            for (id in distinctIds) {
                val record = store.records[id] ?: continue
                val paths = listOfNotNull(record.relativePath, DownloadPathAndCommit.indexedLyricsPath(record))
                withContext(store.ioDispatcher) {
                    for (path in paths) {
                        if (!DownloadPathAndCommit.isOwnedRegularFile(store.musicFs, path)) continue
                        store.musicFs.deleteFile(path)
                        removedFiles.add(store.musicFs.resolvePath(path))
                    }
                }
                removedRecords.add(record)
                store.putRecord(id, null)
                store.states.remove(id)
            }
            finalizeRemovals()
            store.persist()
        } finally {
            finalizeRemovals()
        }
    }
}
