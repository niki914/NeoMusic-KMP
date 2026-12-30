package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.lyrics.LyricsDocumentParser
import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.domain.model.DownloadJob
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadState
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.feature.infra.ArtworkUrlPolicy
import com.niki914.neomusic.feature.persistence.FileIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal class DownloadCommitter(
    private val store: NeteaseDownloadStore,
    private val checkActive: (jobId: String, revision: Long) -> Unit,
) {
    suspend fun finish(job: DownloadJob, saved: SavedSession, revision: Long) {
        checkActive(job.id, revision)
        val type = job.type ?: throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
        val actualQuality = job.actualQuality ?: throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
        val stagedPath = DownloadPathAndCommit.transferRelativePath(job.id)
        val validStaged = withContext(store.ioDispatcher) {
            DownloadPathAndCommit.isDirectory(store.downloadFs, DownloadPathAndCommit.TRANSFERS_DIR) &&
                DownloadPathAndCommit.isRegularFile(store.downloadFs, stagedPath)
        }
        if (!validStaged) {
            throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
        }
        val size = withContext(store.ioDispatcher) { store.downloadFs.stat(stagedPath)?.size ?: 0L }
        val expected = job.expectedSize
        if (size <= 0L || (expected != null && expected != size)) {
            throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
        }
        store.setTrackState(DownloadState.Processing, job.metadata.track.id)
        val track = job.metadata.track
        val (coverBytes, lyricText) = coroutineScope {
            val coverDeferred = async { fetchOptionalArtwork(track.artworkUrl) }
            val lyricsDeferred = async { fetchOptionalLyrics(track.id, saved.credential, revision) }
            coverDeferred.await() to lyricsDeferred.await()
        }
        checkActive(job.id, revision)
        val processingDir = DownloadPathAndCommit.processingDirRelativePath(job.id)
        val recoveryCandidates = prepareProcessingDirectory(processingDir)
        try {
            val prepared = store.postProcessor.process(
                jobId = job.id,
                stagedRelativePath = stagedPath,
                declaredType = type,
                metadata = job.metadata,
                coverBytes = coverBytes,
                processingDirRelativePath = processingDir,
            )
            checkActive(job.id, revision)
            commitPreparedAudio(
                job = job,
                saved = saved,
                revision = revision,
                actualQuality = actualQuality,
                prepared = prepared,
                lyricText = lyricText,
                processingDir = processingDir,
                recoveryCandidates = recoveryCandidates,
            )
            store.featureLogger.info(
                "Download",
                "download.completed track=${track.id} quality=$actualQuality",
            )
        } finally {
            withContext(NonCancellable + store.ioDispatcher) {
                DownloadPathAndCommit.cleanupProcessingDirectory(store.downloadFs, processingDir)
            }
        }
    }

    private suspend fun prepareProcessingDirectory(processingDir: String): List<String> =
        withContext(store.ioDispatcher) {
            store.downloadFs.ensureDirectory(DownloadPathAndCommit.PROCESSING_DIR)
            if (!DownloadPathAndCommit.isDirectory(store.downloadFs, DownloadPathAndCommit.PROCESSING_DIR)) {
                throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
            }
            if (!DownloadPathAndCommit.isDirectory(store.downloadFs, processingDir)) {
                store.downloadFs.ensureDirectory(processingDir)
            }
            if (!DownloadPathAndCommit.isDirectory(store.downloadFs, processingDir)) {
                throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
            }
            store.downloadFs.listEntries(processingDir)
        }

    private suspend fun commitPreparedAudio(
        job: DownloadJob,
        saved: SavedSession,
        revision: Long,
        actualQuality: AudioQuality,
        prepared: ProcessedAudioResult,
        lyricText: String?,
        processingDir: String,
        recoveryCandidates: List<String>,
    ) {
        val track = job.metadata.track
        val (folder, stem) = DownloadPathAndCommit.formatDestinationParts(job.metadata)
        val relative = withContext(store.ioDispatcher) {
            val chosen = job.destinationRelativePath ?: DownloadPathAndCommit.chooseDestinationPath(
                musicFs = store.musicFs,
                folder = folder,
                stem = stem,
                fileExtension = prepared.fileExtension,
            )
            if (!DownloadPathAndCommit.ensureOwnedParentDirectories(store.musicFs, chosen)) {
                throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
            }
            chosen
        }
        if (store.resourcePath(track.id) != null) {
            store.committingJobs.add(job.id)
            try {
                store.persist()
            } finally {
                store.committingJobs.remove(job.id)
            }
            store.updateJob(job.id, null)
            store.cleanupTransfer(job)
            store.availableFileIds.add(track.id)
            store.setTrackState(DownloadState.Downloaded, track.id)
            return
        }
        val recoveringCommit = withContext(store.ioDispatcher) {
            job.destinationRelativePath == relative && DownloadPathAndCommit.hasStagedLink(
                downloadFs = store.downloadFs,
                musicFs = store.musicFs,
                destinationRelativePath = relative,
                processingDirRelativePath = processingDir,
                candidateNames = recoveryCandidates,
            )
        }
        var currentJob = job
        var audioIdentity: FileIdentity? = null
        val previousRecord = store.records[track.id]
        val lyricPath = DownloadPathAndCommit.replaceExtensionWithLrc(relative)
        var newLyricIdentity: FileIdentity? = null
        if (!recoveringCommit) {
            val exists = withContext(store.ioDispatcher) { store.musicFs.stat(relative) != null }
            if (exists) {
                throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE, "Destination already exists")
            }
            currentJob = job.copy(destinationRelativePath = relative)
            store.updateJob(job.id, currentJob)
            store.persist()
            checkActive(job.id, revision)
        }
        try {
            if (!recoveringCommit) {
                // WHY: NonCancellable ensures claimFile and audioIdentity assignment complete together before rollback.
                withContext(NonCancellable + store.ioDispatcher) {
                    val identity = DownloadPathAndCommit.regularFileIdentity(store.downloadFs, prepared.relativePath)
                        ?: throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
                    val claimed = DownloadPathAndCommit.claimFile(
                        sourceFs = store.downloadFs,
                        sourceRelativePath = prepared.relativePath,
                        musicFs = store.musicFs,
                        destinationRelativePath = relative,
                    )
                    if (!claimed) {
                        throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE, "Destination already exists")
                    }
                    audioIdentity = identity
                }
                checkActive(job.id, revision)
            }
            val recoveredLyrics = withContext(store.ioDispatcher) {
                recoveringCommit && DownloadPathAndCommit.hasStagedLink(
                    downloadFs = store.downloadFs,
                    musicFs = store.musicFs,
                    destinationRelativePath = lyricPath,
                    processingDirRelativePath = processingDir,
                    candidateNames = recoveryCandidates,
                )
            }
            if (lyricText != null && !recoveredLyrics) {
                newLyricIdentity = claimOptionalLyrics(processingDir, lyricPath, lyricText)
            }
            store.putRecord(
                track.id,
                DownloadRecord(
                    metadata = job.metadata,
                    relativePath = relative,
                    lyricsRelativePath = if (recoveredLyrics || newLyricIdentity != null) lyricPath else null,
                    quality = actualQuality,
                    downloadedAtMs = store.clock.nowEpochMillis(),
                    ownerId = saved.profile.userId,
                ),
            )
            store.syncState()
            store.committingJobs.add(job.id)
            store.persist()
            store.committingJobs.remove(job.id)
            store.updateJob(job.id, null)
        } catch (error: CancellationException) {
            rollbackCommit(job.id, currentJob, track.id, previousRecord, relative, audioIdentity, lyricPath, newLyricIdentity)
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch rollback claimed hard-links on any commit failure
            rollbackCommit(job.id, currentJob, track.id, previousRecord, relative, audioIdentity, lyricPath, newLyricIdentity)
            throw error
        }
        store.cleanupTransfer(currentJob)
        store.availableFileIds.add(track.id)
        store.setTrackState(DownloadState.Downloaded, track.id)
        store.emitFileCommitted(relative)
    }

    private suspend fun claimOptionalLyrics(
        processingDir: String,
        lyricPath: String,
        lyricText: String,
    ): FileIdentity? = withContext(store.ioDispatcher) {
        if (!DownloadPathAndCommit.ensureOwnedParentDirectories(store.musicFs, lyricPath)) {
            return@withContext null
        }
        val candidate = "$processingDir/${store.uuidGenerator.nextUuid()}.lrc"
        store.downloadFs.writeBytesAtomically(candidate, lyricText.encodeToByteArray())
        val identity = DownloadPathAndCommit.regularFileIdentity(store.downloadFs, candidate)
            ?: throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE)
        val claimed = DownloadPathAndCommit.claimFile(
            sourceFs = store.downloadFs,
            sourceRelativePath = candidate,
            musicFs = store.musicFs,
            destinationRelativePath = lyricPath,
        )
        if (claimed) identity else null
    }

    private suspend fun rollbackCommit(
        jobId: String,
        job: DownloadJob,
        trackId: Long,
        previousRecord: DownloadRecord?,
        relativePath: String,
        audioIdentity: FileIdentity?,
        lyricPath: String,
        lyricIdentity: FileIdentity?,
    ) {
        store.committingJobs.remove(jobId)
        store.putRecord(trackId, previousRecord)
        if (store.jobs[jobId] == null) {
            store.updateJob(jobId, job)
        }
        withContext(NonCancellable + store.ioDispatcher) {
            if (audioIdentity != null) {
                DownloadPathAndCommit.removeClaimedFile(store.musicFs, relativePath, audioIdentity)
            }
            if (lyricIdentity != null) {
                DownloadPathAndCommit.removeClaimedFile(store.musicFs, lyricPath, lyricIdentity)
            }
        }
        store.syncState()
        store.enqueuePersistence()
    }

    private suspend fun fetchOptionalArtwork(url: String?): ByteArray? {
        val fetcher = store.artworkFetcher ?: return null
        val rawUrl = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val downloadUrl = ArtworkUrlPolicy.downloadUrl(rawUrl)
        store.artworkCache.get(downloadUrl)?.let { return it }
        val bytes = try {
            fetcher.fetch(downloadUrl, BoundedArtworkFetcher.DEFAULT_MAX_BYTES)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) { // githooks:ignore bare-catch artwork is optional for download commit
            null
        } ?: return null
        store.artworkCache.put(downloadUrl, bytes)
        return bytes
    }

    private suspend fun fetchOptionalLyrics(
        trackId: Long,
        credential: AuthCredential,
        revision: Long,
    ): String? {
        return try {
            val lyrics = store.lyricsGateway.fetchRawLyrics(trackId, credential)
            if (lyrics.original.isEmpty()) return null
            LyricsDocumentParser.storedText(lyrics.original, lyrics.translation)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch lyrics are optional for download commit
            store.sessionScope.reportAuthError(error, revision, signedIn = true)
            null
        }
    }
}
