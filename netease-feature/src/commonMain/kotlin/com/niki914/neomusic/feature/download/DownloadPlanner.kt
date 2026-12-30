package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadCollectionKind
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.domain.model.DownloadJob
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.domain.model.SavedSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class DownloadPlanner(
    private val store: NeteaseDownloadStore,
    private val onPump: () -> Unit,
    private val onApplyRemovals: (key: String, trackIds: Set<Long>) -> Unit,
) {
    private data class PlanningTask(
        val id: String,
        val deferred: Deferred<Unit>,
        val removedTrackIds: MutableSet<Long> = mutableSetOf(),
    )

    private val plans = mutableMapOf<String, PlanningTask>()

    fun clearPlans() {
        plans.values.forEach { it.deferred.cancel() }
        plans.clear()
    }

    fun cancelPlanDeferred(key: String) {
        plans[key]?.deferred?.cancel()
    }

    fun recordRemovedTracksIfPlanning(key: String, trackIds: Set<Long>): Boolean {
        val activePlan = plans[key] ?: return false
        activePlan.removedTrackIds.addAll(trackIds)
        return true
    }

    suspend fun cancelPlan(key: String) {
        val plan = plans[key] ?: return
        plan.deferred.cancel()
        try {
            plan.deferred.await()
        } catch (_: CancellationException) {
        } catch (_: Throwable) { // githooks:ignore bare-catch cancellation discards plan failure
        }
        if (plans[key]?.id == plan.id) plans.remove(key)
    }

    suspend fun enqueueTracks(trackIds: List<Long>, localPlaylistId: String?) {
        val ids = trackIds.toSet().sorted()
        val key = DownloadPathAndCommit.songPlanKey(ids, localPlaylistId)
        plan(key = key, isSongSelection = localPlaylistId == null) { saved ->
            store.playbackGateway.downloadTracks(ids, saved.credential) to null
        }
    }

    suspend fun enqueueAlbum(albumId: Long) {
        plan(key = "album:$albumId") { saved ->
            val detail = store.catalogGateway.albumDetail(albumId, saved.credential)
            val ids = detail.tracks.map { it.id }
            val values = store.playbackGateway.downloadTracks(ids, saved.credential).mapIndexed { index, item ->
                item.copy(
                    albumArtist = detail.album.artist,
                    trackNumber = if (item.trackNumber == 0) index + 1 else item.trackNumber,
                )
            }
            val collection = DownloadCollection(
                kind = DownloadCollectionKind.ALBUM,
                id = albumId,
                ownerId = saved.profile.userId,
                title = detail.album.title,
                artist = detail.album.artist,
                orderedTrackIds = ids,
            )
            values to collection
        }
    }

    suspend fun enqueuePlaylist(playlistId: Long) {
        plan(key = "playlist:$playlistId") { saved ->
            val detail = store.catalogGateway.playlistDetail(playlistId, saved.credential, trackLimit = 0)
            val values = store.playbackGateway.downloadTracks(detail.orderedTrackIds, saved.credential)
            val collection = DownloadCollection(
                kind = DownloadCollectionKind.PLAYLIST,
                id = playlistId,
                ownerId = saved.profile.userId,
                title = detail.playlist.title,
                artist = detail.playlist.creator,
                orderedTrackIds = detail.orderedTrackIds,
            )
            values to collection
        }
    }

    private suspend fun plan(
        key: String,
        isSongSelection: Boolean = false,
        build: suspend (SavedSession) -> Pair<List<DownloadTrack>, DownloadCollection?>,
    ) {
        currentCoroutineContext().ensureActive()
        store.featureLogger.info("Download", "action.download.enqueue key=$key")
        plans[key]?.let {
            it.deferred.await()
            return
        }
        val saved = store.currentSession
        if (saved == null || store.changingSession) throw DomainError.AuthenticationRequired
        val revision = store.sessionScope.revision
        val selectedQuality = store.quality
        val planId = store.uuidGenerator.nextUuid()
        val deferred = store.sessionScope.asyncTracked {
            val (tracks, collection) = try {
                build(saved)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch report auth errors then rethrow
                store.sessionScope.reportAuthError(error, revision, signedIn = true)
                throw error
            }
            currentCoroutineContext().ensureActive()
            if (!store.sessionScope.isCurrent(revision)) {
                throw DomainError.DownloadFailure(DownloadFailureReason.ACCOUNT_CHANGED)
            }
            if (tracks.isEmpty()) {
                throw DomainError.DownloadFailure(DownloadFailureReason.UNAVAILABLE)
            }
            val existingRecords = tracks.associate { it.track.id to store.records[it.track.id] }
            val checkedFiles = withContext(store.ioDispatcher) {
                val present = existingRecords.values.filterNotNull().associateBy { it.trackId }
                if (present.isEmpty()) emptySet() else DownloadPathAndCommit.availableTrackIds(store.musicFs, present)
            }
            currentCoroutineContext().ensureActive()
            if (!store.sessionScope.isCurrent(revision)) {
                throw DomainError.DownloadFailure(DownloadFailureReason.ACCOUNT_CHANGED)
            }
            applyPlanAndPersist(
                key, planId, saved, revision, selectedQuality, isSongSelection,
                tracks, collection, existingRecords, checkedFiles,
            )
        }
        plans[key] = PlanningTask(id = planId, deferred = deferred)
        try {
            deferred.await()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch map cancelled session to cancellation then rethrow
            if (!store.sessionScope.isCurrent(revision)) {
                throw CancellationException("Session changed during download planning")
            }
            store.publishError(error.message ?: "Download planning failed")
            store.featureLogger.error(
                "Download",
                "download.plan.failed key=$key error=${error.message ?: "Download planning failed"}",
            )
            throw error
        } finally {
            if (plans[key]?.id == planId) plans.remove(key)
        }
    }

    private suspend fun applyPlanAndPersist(
        key: String,
        planId: String,
        saved: SavedSession,
        revision: Long,
        selectedQuality: AudioQuality,
        isSongSelection: Boolean,
        tracks: List<DownloadTrack>,
        collection: DownloadCollection?,
        existingRecords: Map<Long, DownloadRecord?>,
        checkedFiles: Set<Long>,
    ) {
        val oldCollection = collection?.let { store.collections[it.key] }
        val source = if (isSongSelection) DownloadPathAndCommit.SELECTION_SOURCE_KEY else key
        val sharedJobs = mutableListOf<Pair<String, Set<String>?>>()
        val adoptedJobs = mutableListOf<String>()
        val replacedJobs = mutableListOf<Pair<DownloadJob, Set<String>?>>()
        val addedJobs = mutableMapOf<Long, DownloadJob>()
        val tracksWithStoppingJobs = mutableSetOf<Long>()
        val oldStates = mutableMapOf<Long, DownloadState?>()
        val submittedStates = mutableMapOf<Long, DownloadState>()

        if (collection != null) store.collections[collection.key] = collection
        for (metadata in tracks) {
            val trackId = metadata.track.id
            val hasFile = if (store.records[trackId] == existingRecords[trackId]) {
                trackId in checkedFiles
            } else {
                trackId in store.availableFileIds
            }
            val nextState = if (hasFile) {
                DownloadState.Downloaded
            } else {
                val previousJobs = store.jobIdsByTrack[trackId]?.mapNotNull { store.jobs[it] }.orEmpty()
                val active = previousJobs.firstOrNull { !it.cancelled && it.error == null }
                if (active != null) {
                    val previousSources = store.jobSources[active.id]?.toSet()
                    val currentSources = store.jobSources.getOrPut(active.id) { mutableSetOf() }
                    var updated = active
                    if (currentSources.add(source)) {
                        sharedJobs.add(active.id to previousSources)
                        updated = updated.copy(sources = currentSources.toSet())
                    }
                    if (!isSongSelection && active.isSongSelection == true) {
                        adoptedJobs.add(active.id)
                        updated = updated.copy(isSongSelection = false)
                    }
                    if (updated != active) store.updateJob(active.id, updated)
                    continue
                }
                if (previousJobs.any { it.cancelled }) tracksWithStoppingJobs.add(trackId)
                val initialSources = mutableSetOf(source)
                for (previous in previousJobs) {
                    if (previous.cancelled) continue
                    val prevSources = store.jobSources[previous.id]?.toSet()
                    if (prevSources != null) initialSources.addAll(prevSources)
                    replacedJobs.add(previous to prevSources)
                    store.updateJob(previous.id, null)
                }
                val job = DownloadJob(
                    id = store.uuidGenerator.nextUuid(),
                    ownerId = saved.profile.userId,
                    metadata = metadata,
                    requestedQuality = selectedQuality,
                    isSongSelection = initialSources == setOf(DownloadPathAndCommit.SELECTION_SOURCE_KEY),
                    sources = initialSources.toSet(),
                )
                addedJobs[trackId] = job
                store.updateJob(job.id, job)
                store.jobSources[job.id] = initialSources
                DownloadState.Queued
            }
            if (trackId !in submittedStates) oldStates[trackId] = store.states[trackId]
            submittedStates[trackId] = nextState
            store.states[trackId] = nextState
        }
        val newJobIds = addedJobs.values.map { it.id }.toSet()
        store.unpersistedJobIds.addAll(newJobIds)
        val write = store.enqueuePersistence()
        try {
            write.await()
        } catch (error: CancellationException) {
            rollbackPlan(collection, oldCollection, sharedJobs, adoptedJobs, addedJobs, replacedJobs, submittedStates, oldStates, tracksWithStoppingJobs, write)
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch roll back only this plan's mutations on write failure
            rollbackPlan(collection, oldCollection, sharedJobs, adoptedJobs, addedJobs, replacedJobs, submittedStates, oldStates, tracksWithStoppingJobs, write)
            throw error
        } finally {
            store.unpersistedJobIds.removeAll(newJobIds)
        }
        for ((replaced, _) in replacedJobs) {
            if (store.jobs[replaced.id] == null) store.cleanupTransfer(replaced)
        }
        currentCoroutineContext().ensureActive()
        if (!store.sessionScope.isCurrent(revision)) {
            throw DomainError.DownloadFailure(DownloadFailureReason.ACCOUNT_CHANGED)
        }
        for ((id, record) in existingRecords) {
            if (store.records[id] == record) {
                if (id in checkedFiles) store.availableFileIds.add(id) else store.availableFileIds.remove(id)
            }
        }
        store.publishError(null)
        val activePlan = plans[key]
        if (activePlan != null && activePlan.id == planId) {
            plans.remove(key)
            if (activePlan.removedTrackIds.isNotEmpty()) {
                onApplyRemovals(key, activePlan.removedTrackIds.toSet())
            }
        }
        store.syncState()
        store.emitRecordsChanged()
        onPump()
    }

    private suspend fun rollbackPlan(
        collection: DownloadCollection?,
        oldCollection: DownloadCollection?,
        sharedJobs: List<Pair<String, Set<String>?>>,
        adoptedJobs: List<String>,
        addedJobs: Map<Long, DownloadJob>,
        replacedJobs: List<Pair<DownloadJob, Set<String>?>>,
        submittedStates: Map<Long, DownloadState>,
        oldStates: Map<Long, DownloadState?>,
        tracksWithStoppingJobs: Set<Long>,
        failedWrite: Deferred<Unit>,
    ) {
        for ((id, previousSources) in sharedJobs) {
            if (previousSources != null) store.jobSources[id] = previousSources.toMutableSet()
            else store.jobSources.remove(id)
            store.jobs[id]?.let { store.updateJob(id, it.copy(sources = previousSources)) }
        }
        for (id in adoptedJobs) {
            store.jobs[id]?.let { store.updateJob(id, it.copy(isSongSelection = true)) }
        }
        var restoredCollection = false
        if (collection != null && store.collections[collection.key] == collection) {
            if (oldCollection != null) store.collections[collection.key] = oldCollection
            else store.collections.remove(collection.key)
            restoredCollection = oldCollection != collection
        }
        val rolledBackTracks = mutableSetOf<Long>()
        for ((trackId, job) in addedJobs) {
            if (store.jobs[job.id] == job) {
                store.updateJob(job.id, null)
                rolledBackTracks.add(trackId)
            }
        }
        for ((replaced, prevSources) in replacedJobs) {
            if (replaced.metadata.track.id in rolledBackTracks && store.jobs[replaced.id] == null) {
                store.updateJob(replaced.id, replaced)
                if (prevSources != null) store.jobSources[replaced.id] = prevSources.toMutableSet()
            }
        }
        for ((id, state) in submittedStates) {
            if (store.states[id] != state) continue
            if (id in addedJobs && id !in rolledBackTracks) continue
            if (id in tracksWithStoppingJobs && store.jobIdsByTrack[id].isNullOrEmpty()) {
                store.states.remove(id)
            } else {
                val previous = oldStates[id]
                if (previous != null) store.states[id] = previous else store.states.remove(id)
            }
        }
        store.syncState()
        if (store.persistenceJob !== failedWrite &&
            (restoredCollection || rolledBackTracks.isNotEmpty() || adoptedJobs.isNotEmpty() || sharedJobs.isNotEmpty())
        ) {
            store.runPersistQuietly()
        }
    }
}
