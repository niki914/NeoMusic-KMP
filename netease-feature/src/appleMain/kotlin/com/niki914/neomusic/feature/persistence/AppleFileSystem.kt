package com.niki914.neomusic.feature.persistence

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSUUID
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.posix.EEXIST
import platform.posix.ENOENT
import platform.posix.S_IFDIR
import platform.posix.S_IFLNK
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.errno
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.link
import platform.posix.lstat
import platform.posix.rename
import platform.posix.stat
import platform.posix.unlink

@OptIn(ExperimentalForeignApi::class)
class AppleFileSystem(override val baseDir: String) : PlatformFileSystem {

    override fun resolvePath(relativePath: String): String = joinPath(baseDir, relativePath)

    override fun stat(relativePath: String): FileStat? {
        val fullPath = resolvePath(relativePath)
        return memScoped {
            val info = alloc<stat>()
            if (lstat(fullPath, info.ptr) != 0) return@memScoped null
            val mode = info.st_mode.toInt()
            val fileType = mode and S_IFMT
            val modifiedAtMs =
                info.st_mtimespec.tv_sec * 1000L + info.st_mtimespec.tv_nsec / 1_000_000L
            FileStat(
                size = info.st_size,
                modifiedAtMs = modifiedAtMs,
                isRegularFile = fileType == S_IFREG,
                isDirectory = fileType == S_IFDIR,
                isSymlink = fileType == S_IFLNK,
                identity = FileIdentity(
                    device = info.st_dev.toLong(),
                    inode = info.st_ino.toLong(),
                ),
            )
        }
    }

    override fun readBytes(relativePath: String): ByteArray? {
        val fullPath = resolvePath(relativePath)
        val manager = NSFileManager.defaultManager
        val fileStat = stat(relativePath) ?: return null
        if (!fileStat.isRegularFile) return null
        val data = manager.contentsAtPath(fullPath) ?: return null
        val length = data.length.toInt()
        if (length == 0) return ByteArray(0)
        return data.bytes?.readBytes(length)
    }

    override fun readText(relativePath: String): String? = readBytes(relativePath)?.decodeToString()

    override fun writeBytesAtomically(relativePath: String, bytes: ByteArray) {
        val fullPath = resolvePath(relativePath)
        ensureParentDirectory(fullPath)
        val tempPath = "$fullPath.tmp-${NSUUID().UUIDString}"
        val stream = fopen(tempPath, "wb")
            ?: throw IllegalStateException("open temp failed path=$tempPath errno=$errno")
        var closed = false
        var writeSucceeded = false
        try {
            if (bytes.isNotEmpty()) {
                bytes.usePinned { pinned ->
                    val count = bytes.size.toULong()
                    if (fwrite(pinned.addressOf(0), 1uL, count, stream) != count) {
                        throw IllegalStateException("write failed path=$tempPath errno=$errno")
                    }
                }
            }
            if (fflush(stream) != 0) {
                throw IllegalStateException("flush failed path=$tempPath errno=$errno")
            }
            if (fsync(fileno(stream)) != 0) {
                throw IllegalStateException("fsync failed path=$tempPath errno=$errno")
            }
            closed = true
            if (fclose(stream) != 0) {
                throw IllegalStateException("close failed path=$tempPath errno=$errno")
            }
            writeSucceeded = true
        } finally {
            if (!closed) {
                fclose(stream)
            }
            if (!writeSucceeded) {
                unlink(tempPath)
            }
        }
        if (rename(tempPath, fullPath) != 0) {
            val code = errno
            unlink(tempPath)
            throw IllegalStateException("rename failed path=$fullPath errno=$code")
        }
    }

    override fun writeTextAtomically(relativePath: String, text: String) {
        writeBytesAtomically(relativePath, text.encodeToByteArray())
    }

    override fun deleteFile(relativePath: String): Boolean {
        val fullPath = resolvePath(relativePath)
        if (unlink(fullPath) == 0) return true
        val code = errno
        if (code == ENOENT) return false
        throw IllegalStateException("deleteFile failed path=$relativePath errno=$code")
    }

    override fun deleteRecursively(relativePath: String) {
        val fullPath = resolvePath(relativePath)
        NSFileManager.defaultManager.removeItemAtPath(fullPath, error = null)
    }

    override fun ensureDirectory(relativePath: String) {
        createDirectoryOrThrow(resolvePath(relativePath))
    }

    override fun listEntries(relativePath: String): List<String> {
        val fileStat = stat(relativePath) ?: return emptyList()
        if (!fileStat.isDirectory) return emptyList()
        val fullPath = resolvePath(relativePath)
        val entries = NSFileManager.defaultManager.contentsOfDirectoryAtPath(fullPath, error = null)
            ?: return emptyList()
        return entries.mapNotNull { it as? String }
    }

    override fun touchModifiedTime(relativePath: String, epochMillis: Long): Boolean {
        val fullPath = resolvePath(relativePath)
        val manager = NSFileManager.defaultManager
        if (!manager.fileExistsAtPath(fullPath)) return false
        val date = NSDate.dateWithTimeIntervalSince1970(epochMillis / 1000.0)
        val attrs = mapOf<Any?, Any?>(NSFileModificationDate to date)
        return manager.setAttributes(attrs, ofItemAtPath = fullPath, error = null)
    }

    override fun hardLink(sourceRelativePath: String, destinationRelativePath: String): Boolean {
        val sourceFullPath = resolvePath(sourceRelativePath)
        val destinationFullPath = resolvePath(destinationRelativePath)
        ensureParentDirectory(destinationFullPath)
        if (link(sourceFullPath, destinationFullPath) == 0) return true
        val code = errno
        if (code == EEXIST) return false
        throw IllegalStateException(
            "hardLink failed src=$sourceRelativePath dst=$destinationRelativePath errno=$code",
        )
    }

    override fun atomicReplace(sourceRelativePath: String, destinationRelativePath: String) {
        val sourceFullPath = resolvePath(sourceRelativePath)
        val destinationFullPath = resolvePath(destinationRelativePath)
        ensureParentDirectory(destinationFullPath)
        if (rename(sourceFullPath, destinationFullPath) != 0) {
            throw IllegalStateException(
                "atomicReplace failed src=$sourceRelativePath dst=$destinationRelativePath errno=$errno",
            )
        }
    }

    override fun streamReadChunks(
        relativePath: String,
        chunkSize: Int,
        onChunk: (buffer: ByteArray, length: Int) -> Unit,
    ) {
        require(chunkSize > 0) { "chunkSize must be positive" }
        val fullPath = resolvePath(relativePath)
        val stream = fopen(fullPath, "rb")
            ?: throw IllegalStateException("open failed path=$fullPath errno=$errno")
        try {
            val buffer = ByteArray(chunkSize)
            buffer.usePinned { pinned ->
                val capacity = chunkSize.toULong()
                while (true) {
                    val read = fread(pinned.addressOf(0), 1uL, capacity, stream).toInt()
                    val readErrno = errno
                    if (read > 0) {
                        onChunk(buffer, read)
                    }
                    if (read < chunkSize) {
                        if (ferror(stream) != 0) {
                            throw IllegalStateException("stream read failed path=$fullPath errno=$readErrno")
                        }
                        break
                    }
                }
            }
        } finally {
            fclose(stream)
        }
    }

    private fun ensureParentDirectory(fullPath: String) {
        val parent = fullPath.substringBeforeLast('/', missingDelimiterValue = "")
        if (parent.isNotEmpty()) {
            createDirectoryOrThrow(parent)
        }
    }

    private fun createDirectoryOrThrow(path: String) {
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            val ok = NSFileManager.defaultManager.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = null,
                error = error.ptr,
            )
            if (!ok) {
                val reason = error.value?.localizedDescription ?: "unknown error"
                throw IllegalStateException("createDirectory failed path=$path error=$reason")
            }
        }
    }
}

actual fun platformFileSystem(baseDir: String): PlatformFileSystem = AppleFileSystem(baseDir)
