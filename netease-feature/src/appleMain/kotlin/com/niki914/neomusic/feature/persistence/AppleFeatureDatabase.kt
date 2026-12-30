package com.niki914.neomusic.feature.persistence

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.timeIntervalSince1970

actual val featureIoDispatcher: CoroutineDispatcher
    get() = Dispatchers.IO

actual fun defaultEpochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

@OptIn(ExperimentalForeignApi::class)
fun createFeatureDatabase(dbPath: String): NeoMusicFeatureDatabase {
    val parent = dbPath.substringBeforeLast('/', missingDelimiterValue = "")
    if (parent.isNotEmpty()) {
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = parent,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
    }
    deleteIfCorrupt(dbPath)
    val builder = Room.databaseBuilder<NeoMusicFeatureDatabase>(name = dbPath)
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}

// WHY: this DB holds only cache/KV, so a corrupt file is deleted and rebuilt instead of bricking every read until reinstall (mirrors main).
@OptIn(ExperimentalForeignApi::class)
private fun deleteIfCorrupt(dbPath: String) {
    val manager = NSFileManager.defaultManager
    if (!manager.fileExistsAtPath(dbPath)) return
    val corrupt = try {
        val connection = BundledSQLiteDriver().open(dbPath)
        try {
            val statement = connection.prepare("PRAGMA quick_check")
            !statement.step() || statement.getText(0) != "ok"
        } finally {
            connection.close()
        }
    } catch (error: Exception) {
        true
    }
    if (corrupt) {
        listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
            manager.removeItemAtPath("$dbPath$suffix", null)
        }
    }
}

fun createInMemoryFeatureDatabase(): NeoMusicFeatureDatabase {
    val builder = Room.inMemoryDatabaseBuilder<NeoMusicFeatureDatabase>()
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}
