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
    val builder = Room.databaseBuilder<NeoMusicFeatureDatabase>(name = dbPath)
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}

fun createInMemoryFeatureDatabase(): NeoMusicFeatureDatabase {
    val builder = Room.inMemoryDatabaseBuilder<NeoMusicFeatureDatabase>()
        .setDriver(BundledSQLiteDriver())
    return configureFeatureDatabase(builder)
}
