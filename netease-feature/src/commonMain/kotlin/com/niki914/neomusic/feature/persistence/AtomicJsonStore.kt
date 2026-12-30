package com.niki914.neomusic.feature.persistence

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class AtomicJsonStore(
    private val fs: PlatformFileSystem,
    private val relativePath: String,
    private val storeId: String = "${fs.baseDir}/$relativePath",
) {
    private val snapshotPath: String = relativePath + SNAPSHOT_SUFFIX

    suspend fun readTextWithFallback(): String? = mutexFor(storeId).withLock {
        val text = fs.readText(relativePath) ?: return@withLock null
        if (isWellFormedJson(text)) return@withLock text
        val snapshot = fs.readText(snapshotPath)
        if (snapshot == null || !isWellFormedJson(snapshot)) {
            return@withLock text
        }
        try {
            fs.writeTextAtomically(relativePath, snapshot)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // githooks:ignore bare-catch self-heal write failure still returns valid snapshot
        }
        snapshot
    }

    suspend fun readTextStrict(): String? = mutexFor(storeId).withLock {
        fs.readText(relativePath)
    }

    suspend fun writeText(json: String, updateGoodSnapshot: Boolean = true) = mutexFor(storeId).withLock {
        fs.writeTextAtomically(relativePath, json)
        if (!updateGoodSnapshot || !isWellFormedJson(json)) return@withLock
        try {
            fs.writeTextAtomically(snapshotPath, json)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // githooks:ignore bare-catch snapshot update failure must not block main write
        }
    }

    suspend fun delete() = mutexFor(storeId).withLock {
        fs.deleteFile(relativePath)
        fs.deleteFile(snapshotPath)
    }

    companion object {
        private const val SNAPSHOT_SUFFIX = ".good"

        private val registryMutex = Mutex()
        private val mutexes = mutableMapOf<String, Mutex>()

        // WHY: Share locks process-wide so separate store instances serialize access to the same file.
        private suspend fun mutexFor(storeId: String): Mutex = registryMutex.withLock {
            mutexes.getOrPut(storeId) { Mutex() }
        }

        internal fun isWellFormedJson(text: String): Boolean {
            if (text.isBlank()) return false
            return try {
                Json.parseToJsonElement(text)
                true
            } catch (_: SerializationException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
        }
    }
}
