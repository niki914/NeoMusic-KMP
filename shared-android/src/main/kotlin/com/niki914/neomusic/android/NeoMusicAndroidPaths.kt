package com.niki914.neomusic.android

import android.content.Context
import com.niki914.neomusic.feature.persistence.DEFAULT_FEATURE_DB_NAME
import java.io.File

data class NeoMusicAndroidPaths(
    val rootDir: String,
    val cachesDir: String,
    val musicDir: String,
    val databaseName: String,
    val downloadsDir: String,
    val playbackReportsDir: String,
    val dailyHistoryDir: String,
    val avatarDir: String,
    val audioCacheDir: String,
    val amllLyricsDir: String,
) {
    fun ensureParentDirectories() {
        val directories = listOf(
            rootDir,
            cachesDir,
            musicDir,
            File(databaseName).parent,
            downloadsDir,
            playbackReportsDir,
            dailyHistoryDir,
            avatarDir,
            audioCacheDir,
            amllLyricsDir,
        )
        for (directory in directories) {
            if (!directory.isNullOrBlank()) File(directory).mkdirs()
        }
    }

    companion object {
        private const val APP_FOLDER = "NeoMusic"
        private const val MUSIC_FOLDER = "音乐"

        fun default(context: Context): NeoMusicAndroidPaths {
            val appContext = context.applicationContext
            val rootDir = File(appContext.filesDir, APP_FOLDER).absolutePath
            val cachesDir = File(appContext.cacheDir, APP_FOLDER).absolutePath
            return layout(
                rootDir = rootDir,
                cachesDir = cachesDir,
                databaseName = DEFAULT_FEATURE_DB_NAME,
            )
        }

        fun under(
            rootDir: String,
            databaseName: String = DEFAULT_FEATURE_DB_NAME,
        ): NeoMusicAndroidPaths {
            val normalized = rootDir.trimEnd('/')
            return layout(
                rootDir = normalized,
                cachesDir = "$normalized/caches",
                databaseName = databaseName,
            )
        }

        private fun layout(
            rootDir: String,
            cachesDir: String,
            databaseName: String,
        ): NeoMusicAndroidPaths = NeoMusicAndroidPaths(
            rootDir = rootDir,
            cachesDir = cachesDir,
            musicDir = "$rootDir/$MUSIC_FOLDER",
            databaseName = databaseName,
            downloadsDir = "$rootDir/NeteaseDownloads",
            playbackReportsDir = "$rootDir/NeteasePlaybackReports",
            dailyHistoryDir = "$rootDir/NeteaseHome/DailyHistory",
            avatarDir = "$rootDir/NeteaseAvatar",
            audioCacheDir = "$cachesDir/OnlineAudioCache",
            amllLyricsDir = "$cachesDir/AMLLLyrics",
        )
    }
}
