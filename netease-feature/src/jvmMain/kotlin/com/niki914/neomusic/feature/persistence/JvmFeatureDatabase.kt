package com.niki914.neomusic.feature.persistence

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File

actual val featureIoDispatcher: CoroutineDispatcher
    get() = Dispatchers.IO

actual fun defaultEpochMillis(): Long = System.currentTimeMillis()

fun createFeatureDatabase(dbPath: String): NeoMusicFeatureDatabase {
    File(dbPath).parentFile?.mkdirs()
    deleteIfCorrupt(dbPath)
    val builder = Room.databaseBuilder<NeoMusicFeatureDatabase>(name = dbPath)
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}

// WHY: this DB holds only cache/KV, so a corrupt file is deleted and rebuilt instead of bricking every read until reinstall (mirrors main).
private fun deleteIfCorrupt(dbPath: String) {
    if (!File(dbPath).exists()) return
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
        listOf("", "-wal", "-shm", "-journal").forEach { suffix -> File("$dbPath$suffix").delete() }
    }
}

fun createInMemoryFeatureDatabase(): NeoMusicFeatureDatabase {
    val builder = Room.inMemoryDatabaseBuilder<NeoMusicFeatureDatabase>()
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}
