package com.niki914.neomusic.feature.persistence

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

class JvmFileSystem(override val baseDir: String) : PlatformFileSystem {

    override fun resolvePath(relativePath: String): String = joinPath(baseDir, relativePath)

    override fun stat(relativePath: String): FileStat? {
        val path = File(resolvePath(relativePath)).toPath()
        val attrs = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        } catch (_: IOException) {
            return null
        }
        val identity = try {
            val unixAttrs = Files.readAttributes(path, "unix:dev,ino", LinkOption.NOFOLLOW_LINKS)
            val dev = (unixAttrs["dev"] as? Number)?.toLong()
            val ino = (unixAttrs["ino"] as? Number)?.toLong()
            if (dev != null && ino != null) FileIdentity(device = dev, inode = ino) else null
        } catch (_: UnsupportedOperationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IOException) {
            null
        }
        return FileStat(
            size = attrs.size(),
            modifiedAtMs = attrs.lastModifiedTime().toMillis(),
            isRegularFile = attrs.isRegularFile,
            isDirectory = attrs.isDirectory,
            isSymlink = attrs.isSymbolicLink,
            identity = identity,
        )
    }

    override fun readBytes(relativePath: String): ByteArray? {
        val path = File(resolvePath(relativePath)).toPath()
        return try {
            if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) Files.readAllBytes(path) else null
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    override fun readText(relativePath: String): String? = readBytes(relativePath)?.decodeToString()

    override fun writeBytesAtomically(relativePath: String, bytes: ByteArray) {
        val target = File(resolvePath(relativePath))
        target.parentFile?.mkdirs()
        // WHY: Rename requires the temp file in the target directory; UUID suffix avoids concurrent collisions.
        val temp = File(target.parentFile, ".${target.name}.tmp-${UUID.randomUUID()}")
        try {
            temp.writeBytes(bytes)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    override fun writeTextAtomically(relativePath: String, text: String) {
        writeBytesAtomically(relativePath, text.encodeToByteArray())
    }

    override fun deleteFile(relativePath: String): Boolean {
        val path = File(resolvePath(relativePath)).toPath()
        return Files.deleteIfExists(path)
    }

    override fun deleteRecursively(relativePath: String) {
        val target = File(resolvePath(relativePath))
        deleteEntryRecursively(target)
    }

    private fun deleteEntryRecursively(entry: File) {
        val path = entry.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (!Files.isSymbolicLink(path) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.newDirectoryStream(path).use { stream ->
                for (child in stream) {
                    deleteEntryRecursively(child.toFile())
                }
            }
        }
        Files.deleteIfExists(path)
    }

    override fun ensureDirectory(relativePath: String) {
        val dir = File(resolvePath(relativePath))
        Files.createDirectories(dir.toPath())
    }

    override fun listEntries(relativePath: String): List<String> {
        val path = File(resolvePath(relativePath)).toPath()
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        return try {
            Files.newDirectoryStream(path).use { stream ->
                stream.map { it.fileName.toString() }
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    override fun touchModifiedTime(relativePath: String, epochMillis: Long): Boolean {
        val file = File(resolvePath(relativePath))
        if (!file.exists()) return false
        return file.setLastModified(epochMillis)
    }

    override fun hardLink(sourceRelativePath: String, destinationRelativePath: String): Boolean {
        val source = File(resolvePath(sourceRelativePath)).toPath()
        val destination = File(resolvePath(destinationRelativePath))
        destination.parentFile?.mkdirs()
        return try {
            Files.createLink(destination.toPath(), source)
            true
        } catch (_: FileAlreadyExistsException) {
            false
        }
    }

    override fun atomicReplace(sourceRelativePath: String, destinationRelativePath: String) {
        val source = File(resolvePath(sourceRelativePath)).toPath()
        val destination = File(resolvePath(destinationRelativePath))
        destination.parentFile?.mkdirs()
        try {
            Files.move(
                source,
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun streamReadChunks(
        relativePath: String,
        chunkSize: Int,
        onChunk: (buffer: ByteArray, length: Int) -> Unit,
    ) {
        require(chunkSize > 0) { "chunkSize must be positive" }
        val file = File(resolvePath(relativePath))
        FileInputStream(file).use { input ->
            val buffer = ByteArray(chunkSize)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                onChunk(buffer, read)
            }
        }
    }
}

actual fun platformFileSystem(baseDir: String): PlatformFileSystem = JvmFileSystem(baseDir)
