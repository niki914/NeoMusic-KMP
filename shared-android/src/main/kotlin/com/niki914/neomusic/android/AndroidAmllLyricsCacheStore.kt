package com.niki914.neomusic.android

import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.protocol.lyrics.AmllLyricsCacheStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class AndroidAmllLyricsCacheStore(
    val cacheDir: String,
    private val fileSystem: PlatformFileSystem = platformFileSystem(cacheDir),
) : AmllLyricsCacheStore {
    private val mutex = Mutex()

    override suspend fun loadHit(trackId: Long): ByteArray? = mutex.withLock {
        if (trackId <= 0L) return@withLock null
        fileSystem.readBytes(hitPath(trackId))
    }

    override suspend fun saveHit(trackId: Long, bytes: ByteArray) {
        if (trackId <= 0L) return
        mutex.withLock {
            fileSystem.writeBytesAtomically(hitPath(trackId), bytes)
        }
    }

    override suspend fun loadMisses(): Map<Long, Long> = mutex.withLock {
        val raw = fileSystem.readText(MISSES_FILE) ?: return@withLock emptyMap()
        try {
            json.decodeFromString<Map<Long, Long>>(raw)
        } catch (_: SerializationException) {
            emptyMap()
        } catch (_: IllegalArgumentException) {
            emptyMap()
        }
    }

    override suspend fun saveMisses(misses: Map<Long, Long>) {
        mutex.withLock {
            fileSystem.writeTextAtomically(MISSES_FILE, json.encodeToString(misses))
        }
    }

    fun loadTtmlText(trackId: Long): String? {
        if (trackId <= 0L) return null
        return fileSystem.readText(hitPath(trackId))
    }

    fun saveTtmlText(trackId: Long, ttml: String) {
        if (trackId <= 0L) return
        fileSystem.writeTextAtomically(hitPath(trackId), ttml)
    }

    private fun hitPath(trackId: Long): String = "$trackId.ttml"

    private companion object {
        const val MISSES_FILE = "misses.json"
        val json = Json { ignoreUnknownKeys = true }
    }
}
