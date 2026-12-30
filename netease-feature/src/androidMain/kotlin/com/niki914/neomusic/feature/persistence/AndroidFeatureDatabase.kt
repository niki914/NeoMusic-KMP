package com.niki914.neomusic.feature.persistence

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual val featureIoDispatcher: CoroutineDispatcher
    get() = Dispatchers.IO

actual fun defaultEpochMillis(): Long = System.currentTimeMillis()

// WHY: Android uses the platform SQLite runtime to avoid bundling duplicate native SQLite binaries.
fun createFeatureDatabase(
    context: Context,
    dbName: String = DEFAULT_FEATURE_DB_NAME,
): NeoMusicFeatureDatabase {
    val builder = Room.databaseBuilder(
        context = context.applicationContext,
        klass = NeoMusicFeatureDatabase::class.java,
        name = dbName,
    )
    return configureFeatureDatabase(builder)
}
