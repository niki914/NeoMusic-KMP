package com.niki914.neomusic.feature.cache

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.HashDigest
import com.niki914.neomusic.feature.infra.RandomUuidGenerator
import com.niki914.neomusic.feature.infra.SystemFeatureClock
import com.niki914.neomusic.feature.infra.UuidGenerator
import com.niki914.neomusic.feature.mvi.MviStore
import com.niki914.neomusic.feature.persistence.FeaturePreferenceKeys
import com.niki914.neomusic.feature.persistence.KeyValueStore
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.featureIoDispatcher
import com.niki914.neomusic.feature.persistence.getBoolean
import com.niki914.neomusic.feature.persistence.getInt
import com.niki914.neomusic.feature.persistence.putBoolean
import com.niki914.neomusic.feature.persistence.putInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class OnlineAudioCacheStore(
    private val fs: PlatformFileSystem,
    private val preferences: KeyValueStore,
    scope: CoroutineScope,
    private val clock: FeatureClock = SystemFeatureClock,
    private val uuidGenerator: UuidGenerator = RandomUuidGenerator,
    private val ioDispatcher: CoroutineDispatcher = featureIoDispatcher,
    ownsScope: Boolean = false,
) : MviStore<OnlineAudioCacheIntent, OnlineAudioCacheState, OnlineAudioCacheEffect>(
    initialState = OnlineAudioCacheState(),
    scope = scope,
    ownsScope = ownsScope,
) {
    private val storageMutex = Mutex()
    private val diskOps = OnlineAudioCacheDiskOps(fs, clock, uuidGenerator)
    private val activeClears = MutableStateFlow(0)

    override suspend fun handleIntent(intent: OnlineAudioCacheIntent) {
        when (intent) {
            OnlineAudioCacheIntent.LoadPreferences -> loadPreferences()
            is OnlineAudioCacheIntent.SetLimit -> setLimit(intent.limit)
            is OnlineAudioCacheIntent.SetAllowsCellular -> setAllowsCellular(intent.allowsCellular)
            is OnlineAudioCacheIntent.OpenOwner -> open(intent.ownerId)
            OnlineAudioCacheIntent.Revoke -> revoke()
            is OnlineAudioCacheIntent.RemoveOwner -> remove(intent.ownerId)
            OnlineAudioCacheIntent.RefreshUsage -> refreshUsage()
            OnlineAudioCacheIntent.ClearCache -> clearCache()
        }
    }

    @Throws(Exception::class)
    suspend fun loadPreferences() {
        val limitMb = preferences.getInt(
            FeaturePreferenceKeys.ONLINE_CACHE_LIMIT_MB,
            OnlineAudioCacheLimit.MB512.limitMb,
        )
        val allowsCellular = preferences.getBoolean(
            FeaturePreferenceKeys.ONLINE_CACHE_CELLULAR,
            false,
        )
        val parsedLimit = OnlineAudioCacheLimit.fromLimitMb(limitMb)
        updateState {
            copy(limit = parsedLimit, allowsCellular = allowsCellular)
        }
    }

    @Throws(Exception::class)
    suspend fun setLimit(limit: OnlineAudioCacheLimit) {
        if (currentState.limit == limit) return
        preferences.putInt(FeaturePreferenceKeys.ONLINE_CACHE_LIMIT_MB, limit.limitMb)
        updateState { copy(limit = limit) }
        if (!limit.isEnabled) {
            clearCurrentTarget(forceZeroUsage = true)
        } else {
            val ownerId = currentState.currentOwnerId ?: return
            storageMutex.withLock {
                val result = withContext(ioDispatcher) {
                    diskOps.pruneDirectory(
                        diskOps.audioDir(ownerId),
                        limit.byteLimit,
                        protectedRelativePath = null,
                    )
                }
                emitInvalidated(result.removedPaths)
                if (currentState.currentOwnerId == ownerId) {
                    updateState { copy(cachedBytes = result.remainingBytes) }
                }
            }
        }
    }

    @Throws(Exception::class)
    suspend fun setAllowsCellular(allowsCellular: Boolean) {
        if (currentState.allowsCellular == allowsCellular) return
        preferences.putBoolean(FeaturePreferenceKeys.ONLINE_CACHE_CELLULAR, allowsCellular)
        updateState { copy(allowsCellular = allowsCellular) }
    }

    @Throws(Exception::class)
    suspend fun open(ownerId: Long) {
        updateState { copy(currentOwnerId = ownerId) }
        val openedAtMs = clock.nowEpochMillis()
        storageMutex.withLock {
            val byteLimit = currentState.limit.byteLimit
            val result = withContext(ioDispatcher) {
                diskOps.prepareOwnerStorage(ownerId, byteLimit, openedAtMs)
            }
            emitInvalidated(result.removedPaths)
            if (currentState.currentOwnerId == ownerId) {
                updateState { copy(cachedBytes = result.remainingBytes) }
            }
        }
    }

    @Throws(Exception::class)
    suspend fun revoke() {
        updateState { copy(currentOwnerId = null) }
    }

    @Throws(Exception::class)
    suspend fun remove(ownerId: Long) {
        if (currentState.currentOwnerId == ownerId) {
            updateState { copy(currentOwnerId = null) }
        }
        storageMutex.withLock {
            val removed = withContext(ioDispatcher) {
                diskOps.removeDirectoryCollectingFiles(diskOps.ownerDir(ownerId))
            }
            emitInvalidated(removed)
            if (currentState.currentOwnerId == null) {
                val remaining = withContext(ioDispatcher) {
                    diskOps.rootAudioSize()
                }
                if (currentState.currentOwnerId == null) {
                    updateState { copy(cachedBytes = remaining) }
                }
            }
        }
    }

    @Throws(Exception::class)
    suspend fun cachedFilePath(ownerId: Long, trackId: Long, stream: PlaybackStream): String? {
        if (!currentState.limit.isEnabled) return null
        val ext = fileExtension(stream) ?: return null
        val relativePath = destinationRelativePath(ownerId, trackId, stream, ext)
        return withContext(ioDispatcher) {
            val fileStat = fs.stat(relativePath) ?: return@withContext null
            if (!fileStat.isRegularFile || fileStat.size <= 0L) return@withContext null
            val expectedBytes = stream.byteCount
            if (expectedBytes != null && expectedBytes > 0L && fileStat.size != expectedBytes) {
                return@withContext null
            }
            fs.touchModifiedTime(relativePath, clock.nowEpochMillis())
            fs.resolvePath(relativePath)
        }
    }

    @Throws(Exception::class)
    suspend fun cachedAccompanimentFilePath(ownerId: Long, trackId: Long): String? {
        if (!currentState.limit.isEnabled) return null
        val audioDir = diskOps.audioDir(ownerId)
        val baseName = accompanimentFileBaseName(trackId)
        return withContext(ioDispatcher) {
            for (ext in ACCOMPANIMENT_PROBE_EXTENSIONS) {
                val relativePath = "$audioDir/$baseName.$ext"
                val fileStat = fs.stat(relativePath) ?: continue
                if (fileStat.isRegularFile && fileStat.size > 0L) {
                    fs.touchModifiedTime(relativePath, clock.nowEpochMillis())
                    return@withContext fs.resolvePath(relativePath)
                }
            }
            null
        }
    }

    fun makeStreamCacheConfiguration(
        ownerId: Long,
        trackId: Long,
        stream: PlaybackStream,
        isCellular: Boolean,
    ): OnlineStreamCachePlan {
        val snapshot = currentState
        val ext = fileExtension(stream)
        if (!snapshot.limit.isEnabled || ext == null) {
            return OnlineStreamCachePlan(enabled = false, expectedByteCount = stream.byteCount)
        }
        val maxBytes = minOf(snapshot.limit.byteLimit, MAX_SINGLE_FILE_BYTES)
        val expectedBytes = stream.byteCount
        if (expectedBytes != null && expectedBytes > maxBytes) {
            return OnlineStreamCachePlan(enabled = false, expectedByteCount = expectedBytes)
        }
        val prefetchFullTrack = !isCellular || snapshot.allowsCellular
        val partialPath = "${diskOps.partialDir(ownerId)}/${uuidGenerator.nextUuid()}.part"
        val targetAudioDir = diskOps.audioDir(ownerId)
        val targetPath = destinationRelativePath(ownerId, trackId, stream, ext)
        val expectedChecksum = stream.checksum
        val planLimitBytes = snapshot.limit.byteLimit

        return OnlineStreamCachePlan(
            enabled = true,
            partialRelativePath = partialPath,
            prefetchFullTrack = prefetchFullTrack,
            expectedByteCount = expectedBytes,
            onComplete = { completedPartialPath, reportedByteCount ->
                commitPartial(
                    ownerId = ownerId,
                    partialPath = completedPartialPath,
                    targetAudioDir = targetAudioDir,
                    targetPath = targetPath,
                    expectedBytes = expectedBytes,
                    expectedChecksum = expectedChecksum,
                    planLimitBytes = planLimitBytes,
                    reportedByteCount = reportedByteCount,
                )
            },
        )
    }

    @Throws(Exception::class)
    suspend fun needsDisableConfirmation(): Boolean {
        if (!currentState.limit.isEnabled) return false
        val owner = currentState.currentOwnerId
        refreshUsage()
        return owner != currentState.currentOwnerId || currentState.cachedBytes > 0L
    }

    @Throws(Exception::class)
    suspend fun refreshUsage() {
        storageMutex.withLock {
            val owner = currentState.currentOwnerId
            val bytes = withContext(ioDispatcher) {
                owner?.let { diskOps.directorySize(diskOps.audioDir(it)) } ?: diskOps.rootAudioSize()
            }
            if (owner == currentState.currentOwnerId) {
                updateState { copy(cachedBytes = bytes) }
            }
        }
    }

    @Throws(Exception::class)
    suspend fun clearCache() {
        clearCurrentTarget(forceZeroUsage = false)
    }

    private suspend fun clearCurrentTarget(forceZeroUsage: Boolean) {
        activeClears.update { it + 1 }
        updateState { copy(isClearing = true) }
        try {
            storageMutex.withLock {
                val target = currentState.currentOwnerId?.let(diskOps::ownerDir)
                    ?: OnlineAudioCacheDiskOps.ROOT_PATH
                val removed = withContext(ioDispatcher) {
                    if (target == OnlineAudioCacheDiskOps.ROOT_PATH) diskOps.clearRootCollectingFiles()
                    else diskOps.removeDirectoryCollectingFiles(target)
                }
                emitInvalidated(removed)
                if (!forceZeroUsage || !currentState.limit.isEnabled) {
                    updateState { copy(cachedBytes = 0L) }
                }
            }
        } finally {
            if (activeClears.updateAndGet { maxOf(0, it - 1) } == 0) {
                updateState { copy(isClearing = false) }
            }
        }
    }

    private suspend fun commitPartial(
        ownerId: Long,
        partialPath: String,
        targetAudioDir: String,
        targetPath: String,
        expectedBytes: Long?,
        expectedChecksum: String?,
        planLimitBytes: Long,
        reportedByteCount: Long?,
    ): String? {
        if (currentState.currentOwnerId != ownerId || !currentState.limit.isEnabled) {
            withContext(ioDispatcher) { fs.deleteFile(partialPath) }
            return null
        }
        return storageMutex.withLock {
            if (currentState.currentOwnerId != ownerId || !currentState.limit.isEnabled) {
                withContext(ioDispatcher) { fs.deleteFile(partialPath) }
                return@withLock null
            }
            val effectiveLimit = minOf(planLimitBytes, currentState.limit.byteLimit)
            val maxSingleFileBytes = minOf(effectiveLimit, MAX_SINGLE_FILE_BYTES)
            val outcome = withContext(ioDispatcher) {
                diskOps.commitCompletedPartial(
                    partialPath = partialPath,
                    targetAudioDir = targetAudioDir,
                    targetPath = targetPath,
                    expectedBytes = expectedBytes,
                    expectedChecksum = expectedChecksum,
                    maxSingleFileBytes = maxSingleFileBytes,
                    byteLimit = effectiveLimit,
                    reportedByteCount = reportedByteCount,
                )
            } ?: return@withLock null
            emitInvalidated(outcome.pruneResult.removedPaths)
            if (currentState.currentOwnerId == ownerId) {
                updateState { copy(cachedBytes = outcome.pruneResult.remainingBytes) }
            }
            outcome.resolvedPath
        }
    }

    private fun emitInvalidated(paths: List<String>) {
        if (paths.isNotEmpty()) {
            sendEffect(OnlineAudioCacheEffect.FilesInvalidated(paths))
        }
    }

    private fun destinationRelativePath(
        ownerId: Long,
        trackId: Long,
        stream: PlaybackStream,
        ext: String,
    ): String {
        val audioDir = diskOps.audioDir(ownerId)
        if (stream.isAccompaniment) {
            return "$audioDir/${accompanimentFileBaseName(trackId)}.$ext"
        }
        val key = cacheKey(trackId, stream.quality, stream.contentVersion, isAccompaniment = false)
        return "$audioDir/$key.$ext"
    }

    companion object {
        const val MAX_SINGLE_FILE_BYTES: Long = 256_000_000L
        private val ALLOWED_EXTENSIONS = setOf("flac", "mp3", "m4a", "aac", "wav")
        private val ACCOMPANIMENT_PROBE_EXTENSIONS = listOf("m4a", "flac", "mp3", "aac", "wav")

        fun accompanimentFileBaseName(trackId: Long): String = "${trackId}_accompany"

        fun cacheKey(
            trackId: Long,
            quality: AudioQuality,
            contentVersion: String?,
            isAccompaniment: Boolean = false,
        ): String {
            val raw = if (isAccompaniment) {
                "$trackId:accompany:${contentVersion ?: quality.wireValue}"
            } else {
                "$trackId:${contentVersion ?: quality.wireValue}"
            }
            return HashDigest.sha256Hex(raw).take(16)
        }

        fun fileExtension(stream: PlaybackStream): String? {
            val raw = stream.fileExtension?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: extractUrlExtension(stream.url)
            val normalized = if (raw == "mp4") "m4a" else raw
            return normalized?.takeIf { it in ALLOWED_EXTENSIONS }
        }

        private fun extractUrlExtension(url: String): String? {
            val withoutQuery = url.substringBefore('?').substringBefore('#')
            val lastSegment = withoutQuery.substringAfterLast('/')
            val dotIndex = lastSegment.lastIndexOf('.')
            if (dotIndex <= 0 || dotIndex == lastSegment.lastIndex) return null
            return lastSegment.substring(dotIndex + 1).lowercase()
        }
    }
}
