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
    val builder = Room.databaseBuilder<NeoMusicFeatureDatabase>(name = dbPath)
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}

fun createInMemoryFeatureDatabase(): NeoMusicFeatureDatabase {
    val builder = Room.inMemoryDatabaseBuilder<NeoMusicFeatureDatabase>()
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}
