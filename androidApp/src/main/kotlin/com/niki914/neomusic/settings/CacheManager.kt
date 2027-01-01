package com.niki914.neomusic.settings

import android.content.Context
import coil3.imageLoader
import com.niki914.neomusic.playback.PlaybackAudioCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class CacheCategory(val title: String) {
    Audio("音频"),
    Images("图片"),
    Lyrics("歌词"),
}

data class CacheUsage(val audio: Long, val images: Long, val lyrics: Long) {
    val total: Long get() = audio + images + lyrics

    operator fun get(category: CacheCategory): Long = when (category) {
        CacheCategory.Audio -> audio
        CacheCategory.Images -> images
        CacheCategory.Lyrics -> lyrics
    }
}

class CacheManager internal constructor(
    context: Context,
    private val audio: PlaybackAudioCache,
    private val lyricsDir: File,
) {
    private val imageLoader = context.applicationContext.imageLoader

    suspend fun usage(): CacheUsage = withContext(Dispatchers.IO) {
        CacheUsage(audio.cacheSize(), imageLoader.diskCache?.size ?: 0L, lyricsSize())
    }

    suspend fun clear(category: CacheCategory): Unit = withContext(Dispatchers.IO) {
        when (category) {
            CacheCategory.Audio -> audio.clearUnused()
            CacheCategory.Images -> {
                imageLoader.diskCache?.clear()
                imageLoader.memoryCache?.clear()
            }
            CacheCategory.Lyrics -> clearLyrics()
        }
    }

    private fun lyricsSize(): Long =
        if (lyricsDir.isDirectory) lyricsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L

    private fun clearLyrics() {
        if (!lyricsDir.isDirectory) return
        lyricsDir.listFiles()?.forEach { it.deleteRecursively() }
    }
}
