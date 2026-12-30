package com.niki914.neomusic.feature.persistence

data class FileIdentity(
    val device: Long,
    val inode: Long,
)

data class FileStat(
    val size: Long,
    val modifiedAtMs: Long,
    val isRegularFile: Boolean,
    val isDirectory: Boolean,
    val isSymlink: Boolean,
    val identity: FileIdentity? = null,
)

interface PlatformFileSystem {
    val baseDir: String
    fun resolvePath(relativePath: String): String
    fun stat(relativePath: String): FileStat?
    fun readBytes(relativePath: String): ByteArray?
    fun readText(relativePath: String): String?
    fun writeBytesAtomically(relativePath: String, bytes: ByteArray)
    fun writeTextAtomically(relativePath: String, text: String)
    fun deleteFile(relativePath: String): Boolean
    fun deleteRecursively(relativePath: String)
    fun ensureDirectory(relativePath: String)
    fun listEntries(relativePath: String): List<String>
    fun touchModifiedTime(relativePath: String, epochMillis: Long): Boolean
    fun hardLink(sourceRelativePath: String, destinationRelativePath: String): Boolean
    fun atomicReplace(sourceRelativePath: String, destinationRelativePath: String)
    fun streamReadChunks(
        relativePath: String,
        chunkSize: Int = DEFAULT_STREAM_CHUNK_SIZE,
        onChunk: (buffer: ByteArray, length: Int) -> Unit,
    )

    companion object {
        const val DEFAULT_STREAM_CHUNK_SIZE = 262_144
    }
}

expect fun platformFileSystem(baseDir: String): PlatformFileSystem

// WHY: Reject path traversal and NUL injection at the single filesystem boundary.
internal fun requireSafeRelativePath(relativePath: String) {
    require(relativePath.isNotBlank()) { "relativePath must not be blank" }
    require('\u0000' !in relativePath) { "relativePath must not contain NUL byte" }
    require(!relativePath.startsWith("/")) { "relativePath must be relative: $relativePath" }
    require(relativePath.split('/').none { it == ".." }) { "relativePath must not escape baseDir: $relativePath" }
}

internal fun joinPath(baseDir: String, relativePath: String): String {
    requireSafeRelativePath(relativePath)
    val normalizedBase = baseDir.trimEnd('/')
    return if (normalizedBase.isEmpty()) "/$relativePath" else "$normalizedBase/$relativePath"
}
