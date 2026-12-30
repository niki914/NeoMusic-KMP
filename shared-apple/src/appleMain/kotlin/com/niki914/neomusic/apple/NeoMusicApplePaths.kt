package com.niki914.neomusic.apple

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
data class NeoMusicApplePaths(
    val rootDir: String,
    val cachesDir: String,
    val musicDir: String,
    val databasePath: String,
    val downloadsDir: String,
    val playbackReportsDir: String,
    val dailyHistoryDir: String,
    val avatarDir: String,
    val audioCacheDir: String,
    val amllLyricsDir: String,
) {
    fun ensureParentDirectories() {
        val manager = NSFileManager.defaultManager
        val directories = listOfNotNull(
            rootDir,
            cachesDir,
            musicDir,
            databasePath.substringBeforeLast('/', "").takeIf { it.isNotEmpty() },
            downloadsDir,
            playbackReportsDir,
            dailyHistoryDir,
            avatarDir,
            audioCacheDir,
            amllLyricsDir,
        )
        for (directory in directories) {
            manager.createDirectoryAtPath(
                path = directory,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
    }

    companion object {
        private const val APP_FOLDER = "NeoMusic"
        private const val MUSIC_FOLDER = "音乐"
        private const val DATABASE_FILENAME = "neomusic-feature.db"

        fun under(rootDir: String): NeoMusicApplePaths {
            val normalized = rootDir.trimEnd('/')
            val cachesDir = "$normalized/caches"
            return NeoMusicApplePaths(
                rootDir = normalized,
                cachesDir = cachesDir,
                musicDir = "$normalized/$MUSIC_FOLDER",
                databasePath = "$normalized/$DATABASE_FILENAME",
                downloadsDir = "$normalized/NeteaseDownloads",
                playbackReportsDir = "$normalized/NeteasePlaybackReports",
                dailyHistoryDir = "$normalized/NeteaseHome/DailyHistory",
                avatarDir = "$normalized/NeteaseAvatar",
                audioCacheDir = "$cachesDir/OnlineAudioCache",
                amllLyricsDir = "$cachesDir/AMLLLyrics",
            )
        }

        fun defaultSandbox(): NeoMusicApplePaths {
            val manager = NSFileManager.defaultManager
            val appSupport = resolveDirectory(manager, NSApplicationSupportDirectory)
                ?: error("Unable to resolve Application Support directory")
            val caches = resolveDirectory(manager, NSCachesDirectory) ?: "$appSupport/caches"
            val documents = resolveDirectory(manager, NSDocumentDirectory) ?: "$appSupport/documents"

            val baseDir = "$appSupport/$APP_FOLDER"
            val cachesDir = "$caches/$APP_FOLDER"
            return NeoMusicApplePaths(
                rootDir = baseDir,
                cachesDir = cachesDir,
                musicDir = "$documents/$MUSIC_FOLDER",
                databasePath = "$baseDir/$DATABASE_FILENAME",
                downloadsDir = "$baseDir/NeteaseDownloads",
                playbackReportsDir = "$baseDir/NeteasePlaybackReports",
                dailyHistoryDir = "$baseDir/NeteaseHome/DailyHistory",
                avatarDir = "$baseDir/NeteaseAvatar",
                audioCacheDir = "$cachesDir/OnlineAudioCache",
                amllLyricsDir = "$cachesDir/AMLLLyrics",
            )
        }

        private fun resolveDirectory(manager: NSFileManager, directory: ULong): String? =
            manager.URLForDirectory(
                directory = directory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = true,
                error = null,
            )?.path?.trimEnd('/')
    }
}
