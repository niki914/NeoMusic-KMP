package com.niki914.neomusic.feature.cache

import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.HashDigest
import com.niki914.neomusic.feature.infra.UuidGenerator
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import kotlinx.coroutines.CancellationException

internal data class CachePruneResult(
    val remainingBytes: Long,
    val removedPaths: List<String>,
)

internal data class CacheCommitOutcome(
    val resolvedPath: String,
    val pruneResult: CachePruneResult,
)

internal class OnlineAudioCacheDiskOps(
    private val fs: PlatformFileSystem,
    private val clock: FeatureClock,
    private val uuidGenerator: UuidGenerator,
) {
    fun prepareOwnerStorage(
        ownerId: Long,
        byteLimit: Long,
        stalePartialCutoffMs: Long,
    ): CachePruneResult {
        val ownerName = ownerId.toString()
        val removed = mutableListOf<String>()
        for (entry in fs.listEntries(ROOT_PATH)) {
            if (entry == "." || entry == ".." || entry == ownerName) continue
            removed.addAll(removeDirectoryCollectingFiles(entry))
        }
        val currentOwnerDir = ownerDir(ownerId)
        fs.deleteRecursively("$currentOwnerDir/$LEGACY_PENDING_DIR")
        val currentPartialDir = partialDir(ownerId)
        for (entry in fs.listEntries(currentPartialDir)) {
            if (entry.startsWith('.')) continue
            val entryPath = "$currentPartialDir/$entry"
            val entryStat = fs.stat(entryPath) ?: continue
            if (entryStat.modifiedAtMs < stalePartialCutoffMs) {
                fs.deleteFile(entryPath)
            }
        }
        val currentAudioDir = audioDir(ownerId)
        if (byteLimit <= 0L) {
            removed.addAll(removeDirectoryCollectingFiles(currentAudioDir))
            return CachePruneResult(remainingBytes = 0L, removedPaths = removed)
        }
        val pruned = pruneDirectory(currentAudioDir, byteLimit, protectedRelativePath = null)
        removed.addAll(pruned.removedPaths)
        return CachePruneResult(remainingBytes = pruned.remainingBytes, removedPaths = removed)
    }

    fun commitCompletedPartial(
        partialPath: String,
        targetAudioDir: String,
        targetPath: String,
        expectedBytes: Long?,
        expectedChecksum: String?,
        maxSingleFileBytes: Long,
        byteLimit: Long,
        reportedByteCount: Long?,
    ): CacheCommitOutcome? {
        val partialStat = fs.stat(partialPath) ?: return null
        val stagedPath = "$targetAudioDir/.${uuidGenerator.nextUuid()}.tmp"
        try {
            if (!partialStat.isRegularFile) return null
            val actualSize = partialStat.size
            if (actualSize <= 0L || actualSize > maxSingleFileBytes) return null
            if (reportedByteCount != null && reportedByteCount > 0L && actualSize != reportedByteCount) {
                return null
            }
            if (expectedBytes != null && expectedBytes > 0L && actualSize != expectedBytes) {
                return null
            }
            if (expectedChecksum != null) {
                val digest = computeStreamingMd5(partialPath)
                if (!digest.equals(expectedChecksum, ignoreCase = true)) return null
            }
            fs.ensureDirectory(targetAudioDir)
            fs.atomicReplace(partialPath, stagedPath)
            fs.touchModifiedTime(stagedPath, clock.nowEpochMillis())
            fs.atomicReplace(stagedPath, targetPath)
            val pruneResult = pruneDirectory(targetAudioDir, byteLimit, protectedRelativePath = targetPath)
            return CacheCommitOutcome(fs.resolvePath(targetPath), pruneResult)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) { // githooks:ignore bare-catch IO errors abort cache commit cleanly
            return null
        } finally {
            fs.deleteFile(partialPath)
            fs.deleteFile(stagedPath)
        }
    }

    fun pruneDirectory(
        directory: String,
        byteLimit: Long,
        protectedRelativePath: String?,
    ): CachePruneResult {
        val entries = mutableListOf<CacheEntry>()
        var total = 0L
        for (name in fs.listEntries(directory)) {
            if (name.startsWith('.')) continue
            val entryPath = "$directory/$name"
            val entryStat = fs.stat(entryPath) ?: continue
            if (!entryStat.isRegularFile) continue
            total += entryStat.size
            entries.add(CacheEntry(entryPath, entryStat.size, entryStat.modifiedAtMs))
        }
        val removed = mutableListOf<String>()
        if (byteLimit <= 0L) {
            for (entry in entries) {
                if (fs.deleteFile(entry.relativePath)) {
                    removed.add(fs.resolvePath(entry.relativePath))
                }
            }
            return CachePruneResult(remainingBytes = 0L, removedPaths = removed)
        }
        if (total > byteLimit) {
            for (entry in entries.sortedBy { it.modifiedAtMs }) {
                if (total <= byteLimit) break
                if (entry.relativePath == protectedRelativePath) continue
                if (fs.deleteFile(entry.relativePath)) {
                    removed.add(fs.resolvePath(entry.relativePath))
                    total -= entry.size
                }
            }
        }
        return CachePruneResult(remainingBytes = maxOf(0L, total), removedPaths = removed)
    }

    fun rootAudioSize(): Long {
        var total = 0L
        for (name in fs.listEntries(ROOT_PATH)) {
            if (name == "." || name == ".." || name.startsWith('.')) continue
            val entryStat = fs.stat(name) ?: continue
            if (entryStat.isSymlink) continue
            if (entryStat.isRegularFile) {
                total += entryStat.size
            } else if (entryStat.isDirectory) {
                total += directorySize("$name/$AUDIO_DIR")
            }
        }
        return total
    }

    fun directorySize(directory: String): Long {
        val dirStat = fs.stat(directory) ?: return 0L
        if (dirStat.isSymlink) return 0L
        if (dirStat.isRegularFile) return dirStat.size
        if (!dirStat.isDirectory) return 0L
        var total = 0L
        for (name in fs.listEntries(directory)) {
            if (name == "." || name == ".." || name.startsWith('.')) continue
            val childPath = if (directory == ROOT_PATH) name else "$directory/$name"
            total += directorySize(childPath)
        }
        return total
    }

    fun removeDirectoryCollectingFiles(directory: String): List<String> {
        val files = collectRegularFiles(directory)
        fs.deleteRecursively(directory)
        return files
    }

    fun clearRootCollectingFiles(): List<String> {
        val removed = mutableListOf<String>()
        for (entry in fs.listEntries(ROOT_PATH)) {
            if (entry == "." || entry == "..") continue
            removed.addAll(removeDirectoryCollectingFiles(entry))
        }
        return removed
    }

    fun ownerDir(ownerId: Long): String = ownerId.toString()
    fun audioDir(ownerId: Long): String = "$ownerId/$AUDIO_DIR"
    fun partialDir(ownerId: Long): String = "$ownerId/$PARTIAL_DIR"

    private fun computeStreamingMd5(relativePath: String): String {
        val hasher = HashDigest.IncrementalMd5()
        fs.streamReadChunks(relativePath) { buffer, length ->
            hasher.update(buffer, 0, length)
        }
        return hasher.digestHex()
    }

    private fun collectRegularFiles(directory: String): List<String> {
        val dirStat = fs.stat(directory) ?: return emptyList()
        if (dirStat.isSymlink) return emptyList()
        if (dirStat.isRegularFile) return listOf(fs.resolvePath(directory))
        if (!dirStat.isDirectory) return emptyList()
        val files = mutableListOf<String>()
        for (name in fs.listEntries(directory)) {
            if (name == "." || name == ".." || name.startsWith('.')) continue
            val childPath = if (directory == ROOT_PATH) name else "$directory/$name"
            files.addAll(collectRegularFiles(childPath))
        }
        return files
    }

    private data class CacheEntry(
        val relativePath: String,
        val size: Long,
        val modifiedAtMs: Long,
    )

    companion object {
        const val ROOT_PATH = "."
        private const val AUDIO_DIR = "Audio"
        private const val PARTIAL_DIR = "Partial"
        private const val LEGACY_PENDING_DIR = "Pending"
    }
}
