package com.niki914.neomusic.feature.persistence

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface KeyValueStore {
    @Throws(Exception::class)
    suspend fun getString(key: String): String?
    @Throws(Exception::class)
    suspend fun putString(key: String, value: String)
    @Throws(Exception::class)
    suspend fun remove(key: String)
}

@Throws(Exception::class)
suspend fun KeyValueStore.getInt(key: String, defaultValue: Int = 0): Int =
    getString(key)?.toIntOrNull() ?: defaultValue

@Throws(Exception::class)
suspend fun KeyValueStore.putInt(key: String, value: Int) {
    putString(key, value.toString())
}

@Throws(Exception::class)
suspend fun KeyValueStore.getBoolean(key: String, defaultValue: Boolean = false): Boolean =
    when (getString(key)?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> defaultValue
    }

@Throws(Exception::class)
suspend fun KeyValueStore.putBoolean(key: String, value: Boolean) {
    putString(key, value.toString())
}

@Throws(Exception::class)
suspend fun KeyValueStore.getStringList(key: String): List<String> {
    val raw = getString(key) ?: return emptyList()
    return try {
        Json.decodeFromString<List<String>>(raw)
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}

@Throws(Exception::class)
suspend fun KeyValueStore.putStringList(key: String, value: List<String>) {
    putString(key, Json.encodeToString(value))
}

class RoomKeyValueStore(
    private val dao: KeyValueDao,
    private val clockMillis: () -> Long = ::defaultEpochMillis,
    private val ioDispatcher: CoroutineDispatcher = featureIoDispatcher,
) : KeyValueStore {

    override suspend fun getString(key: String): String? = withContext(ioDispatcher) {
        dao.get(key)?.value
    }

    override suspend fun putString(key: String, value: String): Unit = withContext(ioDispatcher) {
        dao.upsert(
            KeyValueEntity(
                key = key,
                value = value,
                updatedAtMs = clockMillis(),
            ),
        )
    }

    override suspend fun remove(key: String): Unit = withContext(ioDispatcher) {
        dao.delete(key)
    }
}

class InMemoryKeyValueStore : KeyValueStore {
    private val mutex = Mutex()
    private val values = mutableMapOf<String, String>()

    override suspend fun getString(key: String): String? = mutex.withLock {
        values[key]
    }

    override suspend fun putString(key: String, value: String) {
        mutex.withLock {
            values[key] = value
        }
    }

    override suspend fun remove(key: String) {
        mutex.withLock {
            values.remove(key)
        }
    }
}

object FeaturePreferenceKeys {
    const val QUALITY_WIFI = "netease.quality.wifi"
    const val QUALITY_CELLULAR = "netease.quality.cellular"
    const val DOWNLOAD_QUALITY = "netease.download.quality"
    const val DOWNLOAD_CELLULAR = "netease.download.cellular"
    const val ONLINE_CACHE_LIMIT_MB = "playback.onlineCache.limitMB"
    const val ONLINE_CACHE_CELLULAR = "playback.onlineCache.cellular"

    fun searchHistory(owner: String): String = "search.history.$owner.online"
}
