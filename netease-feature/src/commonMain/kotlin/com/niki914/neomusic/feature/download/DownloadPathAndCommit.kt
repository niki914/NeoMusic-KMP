package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DownloadFailureReason
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.feature.persistence.FileIdentity
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.platformFileSystem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object DownloadPathAndCommit {
    const val DOWNLOAD_PATH_PREFIX = "网易云/"
    const val TRANSFERS_DIR = "Transfers"
    const val PROCESSING_DIR = "Processing"
    const val INDEX_FILENAME = "index.json"
    const val SELECTION_SOURCE_KEY = "selection"
    private const val MISSING_VALUE_PLACEHOLDER = "——"
    private const val TRANSFER_SUFFIX = ".transfer"
    private const val MAX_COMPONENT_LENGTH = 100
    private val FORBIDDEN_COMPONENT_CHARS = setOf('/', '\\', ':', '\n', '\r', '\u0000')
    private val ALLOWED_PROCESSING_EXTENSIONS = setOf("flac", "mp3", "m4a", "aac", "wav", "ogg", "partial", "lrc")

    fun transferFilename(jobId: String): String = "$jobId$TRANSFER_SUFFIX"

    fun transferRelativePath(jobId: String): String = "$TRANSFERS_DIR/${transferFilename(jobId)}"

    fun processingDirRelativePath(jobId: String): String = "$PROCESSING_DIR/$jobId"

    fun songPlanKey(sortedIds: List<Long>, localPlaylistId: String?): String =
        if (localPlaylistId != null) "local:$localPlaylistId" else "songs:${sortedIds.joinToString(",")}"

    fun realText(value: String?): String? {
        val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (trimmed == MISSING_VALUE_PLACEHOLDER) null else trimmed
    }

    fun sanitizeComponent(value: String, fallback: String): String {
        val cleaned = buildString(value.length) {
            for (ch in value) {
                append(if (ch in FORBIDDEN_COMPONENT_CHARS) '_' else ch)
            }
        }.trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return fallback
        return cleaned.take(MAX_COMPONENT_LENGTH)
    }

    fun formatDestinationParts(metadata: DownloadTrack): Pair<String, String> {
        val track = metadata.track
        val realTitle = realText(track.title) ?: ""
        val realAlbum = realText(track.album) ?: ""
        val albumId = track.albumId?.takeIf { it > 0L }
        val folder = when {
            albumId != null -> "$DOWNLOAD_PATH_PREFIX${sanitizeComponent(realAlbum, "未知专辑")} [$albumId]"
            realAlbum.isNotEmpty() -> "$DOWNLOAD_PATH_PREFIX${sanitizeComponent(realAlbum, "未知专辑")} [cloud]"
            else -> "${DOWNLOAD_PATH_PREFIX}未归类单曲 [${track.id}]"
        }
        val disc = metadata.discNumber.coerceAtLeast(0).toString().padStart(2, '0')
        val number = metadata.trackNumber.coerceAtLeast(0).toString().padStart(2, '0')
        val stem = "$disc-$number ${sanitizeComponent(realTitle, "歌曲")} [${track.id}]"
        return folder to stem
    }

    fun chooseDestinationPath(
        musicFs: PlatformFileSystem,
        folder: String,
        stem: String,
        fileExtension: String,
    ): String {
        val ext = fileExtension.trim().trimStart('.')
        val primary = "$folder/$stem.$ext"
        if (!validateOwnedRelativePath(primary)) {
            throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE, "Invalid destination path")
        }
        if (musicFs.stat(primary) == null) return primary
        for (suffix in 2..32) {
            val candidate = "$folder/$stem ($suffix).$ext"
            if (musicFs.stat(candidate) == null) return candidate
        }
        throw DomainError.DownloadFailure(DownloadFailureReason.INVALID_FILE, "Destination collision limit reached")
    }

    fun validateOwnedRelativePath(relativePath: String): Boolean {
        if (!relativePath.startsWith(DOWNLOAD_PATH_PREFIX)) return false
        val components = relativePath.split('/')
        if (components.size < 2) return false
        return components.all { it.isNotEmpty() && it != "." && it != ".." && '\u0000' !in it }
    }

    fun parentsAreSafeDirectories(musicFs: PlatformFileSystem, relativePath: String): Boolean {
        if (!validateOwnedRelativePath(relativePath)) return false
        val components = relativePath.split('/')
        var current = ""
        for (index in 0 until components.size - 1) {
            current = if (current.isEmpty()) components[index] else "$current/${components[index]}"
            val info = musicFs.stat(current) ?: continue
            if (!info.isDirectory || info.isSymlink) return false
        }
        return true
    }

    fun ensureOwnedParentDirectories(musicFs: PlatformFileSystem, relativePath: String): Boolean {
        if (!validateOwnedRelativePath(relativePath)) return false
        val components = relativePath.split('/')
        var current = ""
        for (index in 0 until components.size - 1) {
            current = if (current.isEmpty()) components[index] else "$current/${components[index]}"
            val existing = musicFs.stat(current)
            if (existing != null) {
                if (!existing.isDirectory || existing.isSymlink) return false
            } else {
                musicFs.ensureDirectory(current)
                val created = musicFs.stat(current) ?: return false
                if (!created.isDirectory || created.isSymlink) return false
            }
        }
        return true
    }

    fun isOwnedRegularFile(musicFs: PlatformFileSystem, relativePath: String): Boolean {
        if (!parentsAreSafeDirectories(musicFs, relativePath)) return false
        val info = musicFs.stat(relativePath) ?: return false
        return info.isRegularFile && !info.isSymlink
    }

    fun isMissingDownloadFile(musicFs: PlatformFileSystem, relativePath: String): Boolean {
        if (!relativePath.startsWith(DOWNLOAD_PATH_PREFIX)) return false
        return !isOwnedRegularFile(musicFs, relativePath)
    }

    fun isRegularFile(fs: PlatformFileSystem, relativePath: String): Boolean {
        val info = fs.stat(relativePath) ?: return false
        return info.isRegularFile && !info.isSymlink
    }

    fun isDirectory(fs: PlatformFileSystem, relativePath: String): Boolean {
        val info = fs.stat(relativePath) ?: return false
        return info.isDirectory && !info.isSymlink
    }

    fun regularFileIdentity(fs: PlatformFileSystem, relativePath: String): FileIdentity? {
        val info = fs.stat(relativePath) ?: return null
        if (!info.isRegularFile || info.isSymlink) return null
        return info.identity
    }

    fun hasStagedLink(
        downloadFs: PlatformFileSystem,
        musicFs: PlatformFileSystem,
        destinationRelativePath: String,
        processingDirRelativePath: String,
        candidateNames: List<String>,
    ): Boolean {
        val destIdentity = regularFileIdentity(musicFs, destinationRelativePath) ?: return false
        val destExt = fileExtensionOf(destinationRelativePath)
        return candidateNames.any { name ->
            fileExtensionOf(name) == destExt &&
                regularFileIdentity(downloadFs, "$processingDirRelativePath/$name") == destIdentity
        }
    }

    fun claimFile(
        sourceFs: PlatformFileSystem,
        sourceRelativePath: String,
        musicFs: PlatformFileSystem,
        destinationRelativePath: String,
    ): Boolean {
        if (sourceFs.baseDir.trimEnd('/') == musicFs.baseDir.trimEnd('/')) {
            return musicFs.hardLink(sourceRelativePath, destinationRelativePath)
        }
        val sourceAbs = sourceFs.resolvePath(sourceRelativePath)
        val destinationAbs = musicFs.resolvePath(destinationRelativePath)
        val commonRoot = commonDirectoryPrefix(sourceAbs, destinationAbs)
        val srcRel = relativeFromRoot(commonRoot, sourceAbs)
        val dstRel = relativeFromRoot(commonRoot, destinationAbs)
        return platformFileSystem(commonRoot).hardLink(srcRel, dstRel)
    }

    fun removeClaimedFile(
        musicFs: PlatformFileSystem,
        relativePath: String,
        expectedIdentity: FileIdentity,
    ) {
        if (!isOwnedRegularFile(musicFs, relativePath)) return
        if (regularFileIdentity(musicFs, relativePath) != expectedIdentity) return
        musicFs.deleteFile(relativePath)
    }

    fun replaceExtensionWithLrc(relativePath: String): String {
        val lastSlash = relativePath.lastIndexOf('/')
        val lastDot = relativePath.lastIndexOf('.')
        val stem = if (lastDot > lastSlash) relativePath.substring(0, lastDot) else relativePath
        return "$stem.lrc"
    }

    fun indexedLyricsPath(record: DownloadRecord): String? {
        val path = record.lyricsRelativePath ?: return null
        return if (path != record.relativePath && path == replaceExtensionWithLrc(record.relativePath)) {
            path
        } else {
            null
        }
    }

    fun fileExtensionOf(path: String): String {
        val lastSlash = path.lastIndexOf('/')
        val lastDot = path.lastIndexOf('.')
        return if (lastDot > lastSlash && lastDot < path.lastIndex) {
            path.substring(lastDot + 1)
        } else {
            ""
        }
    }

    fun fileStemOf(name: String): String {
        val lastDot = name.lastIndexOf('.')
        return if (lastDot > 0) name.substring(0, lastDot) else name
    }

    fun isCanonicalUuid(value: String): Boolean {
        if (value.length != 36) return false
        for (i in value.indices) {
            val ch = value[i]
            if (i == 8 || i == 13 || i == 18 || i == 23) {
                if (ch != '-') return false
            } else if (ch !in '0'..'9' && ch !in 'a'..'f' && ch !in 'A'..'F') {
                return false
            }
        }
        return true
    }

    fun recoverStaging(downloadFs: PlatformFileSystem, keeping: Set<String>) {
        if (isDirectory(downloadFs, TRANSFERS_DIR)) {
            for (name in downloadFs.listEntries(TRANSFERS_DIR)) {
                if (!name.endsWith(TRANSFER_SUFFIX)) continue
                val id = name.removeSuffix(TRANSFER_SUFFIX)
                if (!isCanonicalUuid(id) || id in keeping) continue
                val path = "$TRANSFERS_DIR/$name"
                if (isRegularFile(downloadFs, path)) {
                    downloadFs.deleteFile(path)
                }
            }
        }
        if (isDirectory(downloadFs, PROCESSING_DIR)) {
            for (name in downloadFs.listEntries(PROCESSING_DIR)) {
                if (!isCanonicalUuid(name) || name in keeping) continue
                val dirPath = "$PROCESSING_DIR/$name"
                if (!isDirectory(downloadFs, dirPath)) continue
                val children = downloadFs.listEntries(dirPath)
                val allSafe = children.all { child ->
                    val stem = fileStemOf(child)
                    val ext = fileExtensionOf(child)
                    isCanonicalUuid(stem) &&
                        ext in ALLOWED_PROCESSING_EXTENSIONS &&
                        isRegularFile(downloadFs, "$dirPath/$child")
                }
                if (!allSafe) continue
                for (child in children) {
                    downloadFs.deleteFile("$dirPath/$child")
                }
                if (downloadFs.listEntries(dirPath).isEmpty() && isDirectory(downloadFs, dirPath)) {
                    downloadFs.deleteRecursively(dirPath)
                }
            }
        }
    }

    fun cleanupProcessingDirectory(downloadFs: PlatformFileSystem, dirPath: String) {
        if (!isDirectory(downloadFs, dirPath)) return
        for (child in downloadFs.listEntries(dirPath)) {
            val childPath = "$dirPath/$child"
            if (isRegularFile(downloadFs, childPath)) {
                downloadFs.deleteFile(childPath)
            }
        }
        if (downloadFs.listEntries(dirPath).isEmpty() && isDirectory(downloadFs, dirPath)) {
            downloadFs.deleteRecursively(dirPath)
        }
    }

    suspend fun availableTrackIds(
        musicFs: PlatformFileSystem,
        records: Map<Long, DownloadRecord>,
    ): Set<Long> {
        val available = mutableSetOf<Long>()
        for (record in records.values) {
            currentCoroutineContext().ensureActive()
            if (isOwnedRegularFile(musicFs, record.relativePath)) {
                available.add(record.trackId)
            }
        }
        return available
    }

    suspend fun measureDownloadedStorage(
        musicFs: PlatformFileSystem,
        records: Map<Long, DownloadRecord>,
    ): DownloadedStorageSummary {
        var trackCount = 0
        var totalBytes = 0L
        for (record in records.values) {
            currentCoroutineContext().ensureActive()
            if (!isOwnedRegularFile(musicFs, record.relativePath)) continue
            trackCount += 1
            totalBytes += musicFs.stat(record.relativePath)?.size ?: 0L
            val lyricPath = indexedLyricsPath(record) ?: continue
            if (isOwnedRegularFile(musicFs, lyricPath)) {
                totalBytes += musicFs.stat(lyricPath)?.size ?: 0L
            }
        }
        return DownloadedStorageSummary(trackCount = trackCount, totalBytes = totalBytes)
    }

    // WHY: Compute longest shared directory prefix so POSIX hard-link works across sibling directories.
    private fun commonDirectoryPrefix(a: String, b: String): String {
        val partsA = a.split('/')
        val partsB = b.split('/')
        val limit = minOf(partsA.size, partsB.size) - 1
        var matched = 0
        while (matched < limit && partsA[matched] == partsB[matched]) {
            matched += 1
        }
        if (matched <= 1) return "/"
        return partsA.subList(0, matched).joinToString("/").ifEmpty { "/" }
    }

    private fun relativeFromRoot(root: String, absolutePath: String): String {
        val prefix = if (root == "/") "/" else "${root.trimEnd('/')}/"
        return absolutePath.removePrefix(prefix)
    }
}
