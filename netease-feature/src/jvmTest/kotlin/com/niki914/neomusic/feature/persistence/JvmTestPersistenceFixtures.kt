package com.niki914.neomusic.feature.persistence

import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

actual fun createInMemoryTestDatabase(): NeoMusicFeatureDatabase = createInMemoryFeatureDatabase()

actual suspend fun withFileBackedDatabase(
    block: suspend (dbPath: String, openDatabase: () -> NeoMusicFeatureDatabase) -> Unit,
) {
    val dbFile = Files.createTempFile("neomusic-feature-", ".db").toFile()
    val path = dbFile.absolutePath
    dbFile.delete()
    try {
        block(path) { createFeatureDatabase(path) }
    } finally {
        listOf("", "-wal", "-shm").forEach { suffix ->
            File("$path$suffix").delete()
        }
    }
}

actual fun withTempDirectory(block: (tempDir: String) -> Unit) {
    val root = Files.createTempDirectory("neomusic-fs-").toFile()
    try {
        block(root.absolutePath)
    } finally {
        root.deleteRecursively()
    }
}

actual fun createSymlink(targetPath: String, linkPath: String) {
    Files.createSymbolicLink(Paths.get(linkPath), Paths.get(targetPath))
}
