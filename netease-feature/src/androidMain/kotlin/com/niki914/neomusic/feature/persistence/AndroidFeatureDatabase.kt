package com.niki914.neomusic.feature.persistence

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File

actual val featureIoDispatcher: CoroutineDispatcher
    get() = Dispatchers.IO

actual fun defaultEpochMillis(): Long = System.currentTimeMillis()

// WHY: Android uses the platform SQLite runtime to avoid bundling duplicate native SQLite binaries.
fun createFeatureDatabase(
    context: Context,
    dbName: String = DEFAULT_FEATURE_DB_NAME,
): NeoMusicFeatureDatabase {
    deleteIfCorrupt(context.applicationContext, dbName)
    val builder = Room.databaseBuilder(
        context = context.applicationContext,
        klass = NeoMusicFeatureDatabase::class.java,
        name = dbName,
    )
    return configureFeatureDatabase(builder)
}

// WHY: this DB holds only cache/KV, so a corrupt file is deleted and rebuilt instead of bricking every read until reinstall (mirrors main).
private fun deleteIfCorrupt(context: Context, dbName: String) {
    val dbFile = context.getDatabasePath(dbName)
    if (!dbFile.exists()) return
    val corrupt = try {
        val database = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            val cursor = database.rawQuery("PRAGMA quick_check", null)
            val firstRow = cursor.moveToFirst()
            val result = if (firstRow) cursor.getString(0) else null
            cursor.close()
            result != "ok"
        } finally {
            database.close()
        }
    } catch (error: Exception) {
        true
    }
    if (corrupt) {
        context.deleteDatabase(dbName)
        listOf("-wal", "-shm", "-journal").forEach { suffix -> File("${dbFile.path}$suffix").delete() }
    }
}
