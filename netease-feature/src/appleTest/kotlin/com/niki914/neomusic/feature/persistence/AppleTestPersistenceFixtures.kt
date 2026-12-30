package com.niki914.neomusic.feature.persistence

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.symlink

actual fun createInMemoryTestDatabase(): NeoMusicFeatureDatabase = createInMemoryFeatureDatabase()

@OptIn(ExperimentalForeignApi::class)
actual suspend fun withFileBackedDatabase(
    block: suspend (dbPath: String, openDatabase: () -> NeoMusicFeatureDatabase) -> Unit,
) {
    val tempDir = NSTemporaryDirectory().trimEnd('/')
    val path = "$tempDir/neomusic-feature-${NSUUID().UUIDString}.db"
    try {
        block(path) { createFeatureDatabase(path) }
    } finally {
        val manager = NSFileManager.defaultManager
        listOf("", "-wal", "-shm").forEach { suffix ->
            manager.removeItemAtPath("$path$suffix", error = null)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual fun withTempDirectory(block: (tempDir: String) -> Unit) {
    val manager = NSFileManager.defaultManager
    val root = "${NSTemporaryDirectory().trimEnd('/')}/neomusic-fs-${NSUUID().UUIDString}"
    manager.createDirectoryAtPath(
        path = root,
        withIntermediateDirectories = true,
        attributes = null,
        error = null,
    )
    try {
        block(root)
    } finally {
        manager.removeItemAtPath(root, error = null)
    }
}

@OptIn(ExperimentalForeignApi::class)
actual fun createSymlink(targetPath: String, linkPath: String) {
    check(symlink(targetPath, linkPath) == 0) {
        "symlink failed target=$targetPath link=$linkPath"
    }
}
