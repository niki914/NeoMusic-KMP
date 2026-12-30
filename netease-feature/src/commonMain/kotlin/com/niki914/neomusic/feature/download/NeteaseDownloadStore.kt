package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.gateway.PlaybackGateway
import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadJob
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.feature.account.DownloadSessionPort
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.FeatureLogger
import com.niki914.neomusic.feature.infra.NoopFeatureLogger
import com.niki914.neomusic.feature.infra.RandomUuidGenerator
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.SystemFeatureClock
import com.niki914.neomusic.feature.infra.UuidGenerator
import com.niki914.neomusic.feature.mvi.MviStore
import com.niki914.neomusic.feature.persistence.AtomicJsonStore
import com.niki914.neomusic.feature.persistence.FeaturePreferenceKeys
import com.niki914.neomusic.feature.persistence.KeyValueStore
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.dto.DownloadSnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.featureIoDispatcher
import com.niki914.neomusic.feature.persistence.getBoolean
import com.niki914.neomusic.feature.persistence.putBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class NeteaseDownloadStore(
    internal val playbackGateway: PlaybackGateway,
    internal val catalogGateway: CatalogGateway,
    internal val lyricsGateway: LyricsGateway,
    internal val downloadFs: PlatformFileSystem,
    internal val musicFs: PlatformFileSystem,
    internal val preferences: KeyValueStore,
    internal val transport: DownloadTransport,
    internal val postProcessor: AudioPostProcessor,
    internal val artworkFetcher: BoundedArtworkFetcher? = null,
    internal val artworkCache: CoverArtworkLruCache = CoverArtworkLruCache(),
    scope: CoroutineScope,
    internal val clock: FeatureClock = SystemFeatureClock,
    internal val featureLogger: FeatureLogger = NoopFeatureLogger,
    internal val uuidGenerator: UuidGenerator = RandomUuidGenerator,
    internal val ioDispatcher: CoroutineDispatcher = featureIoDispatcher,
    private val indexWriter: (suspend (String) -> Unit)? = null,
    private val resumeBackgroundSession: (suspend () -> Unit)? = null,
    ownsScope: Boolean = false,
) : MviStore<DownloadIntent, DownloadStoreState, DownloadEffect>(
    initialState = DownloadStoreState(),
    scope = scope,
    ownsScope = ownsScope,
), DownloadSessionPort {

    private val supervisorJob = SupervisorJob(scope.coroutineContext[Job])
    internal val storeScope: CoroutineScope = CoroutineScope(scope.coroutineContext + supervisorJob)
    internal val sessionScope: SessionScope = SessionScope(storeScope)
    internal val indexStore: AtomicJsonStore =
        AtomicJsonStore(downloadFs, DownloadPathAndCommit.INDEX_FILENAME)
    private val coordinator = DownloadTransferCoordinator(this)
    private lateinit var remover: DownloadRemover
    private val planner = DownloadPlanner(
        store = this,
        onPump = coordinator::pump,
        onApplyRemovals = { key, ids -> remover.applyPlaylistRemovals(key, ids) },
    )
    private val lifecycle = DownloadLifecycle(this, coordinator, planner::clearPlans)

    internal var states = mutableMapOf<Long, DownloadState>()
    internal var records = mutableMapOf<Long, DownloadRecord>()
    private var recordTrackIdsByPath: Map<String, Long>? = null
    internal var availableFileIds = mutableSetOf<Long>()
    private var downloadedStorage = DownloadedStorageSummary()
    internal var collections = mutableMapOf<String, DownloadCollection>()
    internal var isRestored = false
    internal var storageRestoreError: String? = null
    internal var error: String? = null
    internal var userId: Long? = null
    internal var currentSession: SavedSession? = null
    internal var quality: AudioQuality = AudioQuality.LOSSLESS
    private var qualityModified = false
    internal var allowsCellular: Boolean = true
    private var allowsCellularModified = false
    private var nonCellularPathUnavailable = false

    internal var jobs = mutableMapOf<String, DownloadJob>()
    internal var jobIdsByTrack = mutableMapOf<Long, MutableSet<String>>()
    internal var jobSources = mutableMapOf<String, MutableSet<String>>()
    internal var restoredStagedIds = mutableSetOf<String>()
    internal var workers = mutableMapOf<String, Job>()
    internal var transferring = mutableMapOf<String, Boolean?>()
    internal var committingJobs = mutableSetOf<String>()
    internal var unpersistedJobIds = mutableSetOf<String>()
    internal var eventsBeforeRestore = mutableListOf<DownloadTransportEvent>()

    internal var changingSession = false
    var changingNetwork = false
    internal var hasActivated = false
    internal var persistenceJob: Deferred<Unit>? = null
    private var resumeBackgroundSessionHandler: BackgroundSessionResumer? = null

    private val transportEventsJob: Job

    init {
        remover = DownloadRemover(this, planner, coordinator::pump)
        transportEventsJob = storeScope.launch {
            transport.events.collect { event -> coordinator.receive(event) }
        }
    }

    override fun close() {
        transportEventsJob.cancel()
        supervisorJob.cancel()
        super.close()
    }

    fun invalidate() {
        transport.invalidate()
        close()
    }

    override fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) {
        sessionScope.onAuthenticationRequired = handler
    }

    fun setResumeBackgroundSessionHandler(handler: BackgroundSessionResumer?) {
        resumeBackgroundSessionHandler = handler
    }

    override fun updateNonCellularPath(unavailable: Boolean) {
        if (nonCellularPathUnavailable == unavailable) return
        nonCellularPathUnavailable = unavailable
        syncState()
    }

    override suspend fun handleIntent(intent: DownloadIntent) {
        when (intent) {
            DownloadIntent.Restore -> restore()
            is DownloadIntent.ActivateSession -> activate(intent.session)
            is DownloadIntent.SetQuality -> setQuality(intent.quality)
            is DownloadIntent.SetAllowsCellular -> setAllowsCellular(intent.allowsCellular)
            is DownloadIntent.UpdateNonCellularPath -> updateNonCellularPath(intent.unavailable)
            is DownloadIntent.EnqueueTracks -> enqueueTracks(intent.trackIds, intent.localPlaylistId)
            is DownloadIntent.EnqueueAlbum -> enqueueAlbum(intent.albumId)
            is DownloadIntent.EnqueuePlaylist -> enqueuePlaylist(intent.playlistId)
            is DownloadIntent.StopCollection -> stopCollection(intent.key)
            is DownloadIntent.RemoveCollection -> removeCollection(intent.key)
            is DownloadIntent.StopTrackSelection -> stopTrackSelection(intent.trackIds, intent.localPlaylistId)
            is DownloadIntent.StopTracks -> stop(intent.trackIds)
            is DownloadIntent.RemoveTracks -> remove(intent.trackIds)
            is DownloadIntent.PlaylistTracksRemoved -> playlistTracksRemoved(intent.key, intent.trackIds)
            DownloadIntent.ReconcileFiles -> reconcileFiles()
            DownloadIntent.RefreshDownloadedStorage -> refreshDownloadedStorage()
        }
    }

    override suspend fun restore() = lifecycle.restore()

    override suspend fun activate(session: SavedSession?, refresh: Boolean) = lifecycle.activate(session)

    internal suspend fun loadPreferencesIfUnmodified() {
        if (!qualityModified) {
            val rawQuality = preferences.getString(FeaturePreferenceKeys.DOWNLOAD_QUALITY)
            quality = rawQuality?.let { raw ->
                AudioQuality.entries.firstOrNull { it.wireValue == raw }
            } ?: AudioQuality.LOSSLESS
        }
        if (!allowsCellularModified) {
            allowsCellular = preferences.getBoolean(FeaturePreferenceKeys.DOWNLOAD_CELLULAR, defaultValue = true)
        }
    }

    @Throws(Exception::class)
    suspend fun setQuality(newQuality: AudioQuality) {
        qualityModified = true
        if (quality == newQuality) return
        quality = newQuality
        preferences.putString(FeaturePreferenceKeys.DOWNLOAD_QUALITY, newQuality.wireValue)
        syncState()
    }

    @Throws(Exception::class)
    suspend fun setAllowsCellular(allowed: Boolean) {
        allowsCellularModified = true
        val changed = allowsCellular != allowed
        allowsCellular = allowed
        preferences.putBoolean(FeaturePreferenceKeys.DOWNLOAD_CELLULAR, allowed)
        if (!changed) return
        syncState()
        coordinator.restartTransfersForNetworkPolicy()
    }

    @Throws(Exception::class)
    suspend fun enqueueTracks(trackIds: List<Long>, localPlaylistId: String? = null) =
        planner.enqueueTracks(trackIds, localPlaylistId)

    @Throws(Exception::class)
    suspend fun enqueueAlbum(albumId: Long) = planner.enqueueAlbum(albumId)

    @Throws(Exception::class)
    suspend fun enqueuePlaylist(playlistId: Long) = planner.enqueuePlaylist(playlistId)

    @Throws(Exception::class)
    suspend fun stopCollection(key: String) = remover.stopCollection(key)

    @Throws(Exception::class)
    suspend fun removeCollection(key: String) = remover.removeCollection(key)

    fun playlistTracksRemoved(key: String, trackIds: Set<Long>) = remover.playlistTracksRemoved(key, trackIds)

    @Throws(Exception::class)
    suspend fun stopTrackSelection(trackIds: List<Long>, localPlaylistId: String? = null) =
        remover.stopTrackSelection(trackIds, localPlaylistId)

    @Throws(Exception::class)
    suspend fun stop(trackIds: List<Long>) = remover.stop(trackIds)

    @Throws(Exception::class)
    suspend fun remove(trackIds: List<Long>) = remover.remove(trackIds)

    fun ownedSources(trackId: Long): Set<String> {
        val result = mutableSetOf<String>()
        for (id in jobIdsByTrack[trackId].orEmpty()) {
            val job = jobs[id] ?: continue
            if (!job.cancelled) jobSources[id]?.let { result.addAll(it) }
        }
        return result
    }

    fun isSongSelection(trackId: Long): Boolean =
        jobIdsByTrack[trackId]?.any { id ->
            val job = jobs[id] ?: return@any false
            !job.cancelled && job.isSongSelection == true
        } == true

    fun isMissingDownloadFile(relativePath: String): Boolean =
        DownloadPathAndCommit.isMissingDownloadFile(musicFs, relativePath)

    fun recordedSongId(relativePath: String): Long? {
        val index = recordTrackIdsByPath ?: buildMap {
            for (record in records.values) {
                if (record.relativePath !in this) put(record.relativePath, record.trackId)
            }
        }.also { recordTrackIdsByPath = it }
        return index[relativePath]
    }

    fun resourcePath(trackId: Long): String? {
        val record = records[trackId] ?: return null
        if (!DownloadPathAndCommit.isOwnedRegularFile(musicFs, record.relativePath)) return null
        return musicFs.resolvePath(record.relativePath)
    }

    fun lyricsPath(trackId: Long): String? {
        val record = records[trackId] ?: return null
        val path = DownloadPathAndCommit.indexedLyricsPath(record) ?: return null
        if (!DownloadPathAndCommit.isOwnedRegularFile(musicFs, path)) return null
        return musicFs.resolvePath(path)
    }

    @Throws(Exception::class)
    suspend fun waitForProcessing() {
        while (workers.isNotEmpty()) {
            workers.values.toList().forEach { it.join() }
        }
        awaitPersistenceQuietly()
    }

    @Throws(Exception::class)
    suspend fun finishBackgroundDelivery(deliveredIds: Set<String>) =
        coordinator.finishBackgroundDelivery(deliveredIds)

    @Throws(Exception::class)
    suspend fun reconcileFiles() {
        val snapshot = records.toMap()
        val available = withContext(ioDispatcher) { DownloadPathAndCommit.availableTrackIds(musicFs, snapshot) }
        currentCoroutineContext().ensureActive()
        if (records != snapshot) return
        if (reconcileFileAvailability(available)) emitRecordsChanged()
    }

    fun reconcileFileAvailability(availableIds: Set<Long>): Boolean {
        val checked = availableIds.filter { id ->
            id in records && (states[id] != DownloadState.Processing || id in availableFileIds)
        }.toSet()
        val availabilityChanged = availableFileIds != checked
        if (availabilityChanged) availableFileIds = checked.toMutableSet()
        val missing = records.keys.filter { states[it] == DownloadState.Downloaded && it !in checked }
        val returned = checked.filter { it !in states }
        if (!availabilityChanged && missing.isEmpty() && returned.isEmpty()) return false
        for (id in missing) states.remove(id)
        for (id in returned) states[id] = DownloadState.Downloaded
        syncState()
        return true
    }

    @Throws(Exception::class)
    suspend fun refreshDownloadedStorage() {
        restore()
        currentCoroutineContext().ensureActive()
        val snapshot = records.toMap()
        val summary = withContext(ioDispatcher) {
            DownloadPathAndCommit.measureDownloadedStorage(musicFs, snapshot)
        }
        currentCoroutineContext().ensureActive()
        downloadedStorage = summary
        syncState()
    }

    internal suspend fun persist() = enqueuePersistence().await()

    internal fun enqueuePersistence(): Deferred<Unit> {
        val snapshot = DownloadSnapshotDto(
            records = records.values.map { it.toDto() },
            collections = collections.values.map { it.toDto() },
            jobs = jobs.values.filter { it.id !in committingJobs }.map { it.toDto() },
        )
        val encoded = FeatureJson.encodeToString(snapshot)
        val previous = persistenceJob
        val writer = indexWriter
        val next = storeScope.async(ioDispatcher) {
            previous?.let { awaitQuietly(it) }
            if (writer != null) writer(encoded)
            else indexStore.writeText(encoded, updateGoodSnapshot = false)
        }
        persistenceJob = next
        return next
    }

    internal suspend fun awaitPersistenceQuietly() {
        persistenceJob?.let { awaitQuietly(it) }
    }

    internal suspend fun runPersistQuietly() {
        withContext(NonCancellable) {
            awaitQuietly(enqueuePersistence())
        }
    }

    private suspend fun awaitQuietly(deferred: Deferred<Unit>) {
        try {
            deferred.await()
        } catch (_: CancellationException) {
        } catch (_: Throwable) { // githooks:ignore bare-catch callers drain persistence without masking state
        }
    }

    internal fun setTrackState(state: DownloadState, trackId: Long) {
        if (states[trackId] == state) return
        states[trackId] = state
        syncState()
        sendEffect(DownloadEffect.ProgressChanged(trackId))
    }

    internal fun publishError(message: String?) {
        error = message
        syncState()
    }

    internal fun putRecord(trackId: Long, record: DownloadRecord?) {
        if (record != null) records[trackId] = record else records.remove(trackId)
        recordTrackIdsByPath = null
    }

    internal fun invalidateRecordPathIndex() {
        recordTrackIdsByPath = null
    }

    internal fun updateJob(id: String, job: DownloadJob?) {
        jobs[id]?.let { previous ->
            val prevTrackId = previous.metadata.track.id
            jobIdsByTrack[prevTrackId]?.remove(id)
            if (jobIdsByTrack[prevTrackId].isNullOrEmpty()) jobIdsByTrack.remove(prevTrackId)
        }
        if (job != null) {
            jobs[id] = job
            jobIdsByTrack.getOrPut(job.metadata.track.id) { mutableSetOf() }.add(id)
        } else {
            jobs.remove(id)
            jobSources.remove(id)
        }
    }

    internal fun cleanupTransfer(job: DownloadJob) {
        val file = DownloadPathAndCommit.transferRelativePath(job.id)
        if (DownloadPathAndCommit.isDirectory(downloadFs, DownloadPathAndCommit.TRANSFERS_DIR) &&
            DownloadPathAndCommit.isRegularFile(downloadFs, file)
        ) {
            downloadFs.deleteFile(file)
        }
    }

    internal fun emitFileCommitted(relativePath: String) = sendEffect(DownloadEffect.FileCommitted(relativePath))

    internal fun emitRecordsChanged() = sendEffect(DownloadEffect.RecordsChanged)

    internal fun emitError(message: String) = sendEffect(DownloadEffect.ErrorOccurred(message))

    internal fun emitRemovals(removedRecords: List<DownloadRecord>, removedFiles: List<String>) {
        if (removedRecords.isNotEmpty()) sendEffect(DownloadEffect.RecordsRemoved(removedRecords))
        if (removedFiles.isNotEmpty()) sendEffect(DownloadEffect.FilesRemoved(removedFiles))
        emitRecordsChanged()
    }

    internal suspend fun invokeResumeBackgroundSession() {
        resumeBackgroundSessionHandler?.resume() ?: resumeBackgroundSession?.invoke()
    }

    internal fun syncState() {
        val snapshot = DownloadStoreState(
            states = states.toMap(),
            records = records.toMap(),
            availableFileIds = availableFileIds.toSet(),
            downloadedStorage = downloadedStorage,
            collections = collections.toMap(),
            isRestored = isRestored,
            storageRestoreError = storageRestoreError,
            error = error,
            userId = userId,
            quality = quality,
            allowsCellular = allowsCellular,
            nonCellularPathUnavailable = nonCellularPathUnavailable,
            sessionRevision = sessionScope.revision,
        )
        updateState { snapshot }
    }
}
