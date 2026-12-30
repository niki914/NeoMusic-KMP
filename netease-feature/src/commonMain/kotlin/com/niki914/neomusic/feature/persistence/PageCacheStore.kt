package com.niki914.neomusic.feature.persistence

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object PageCacheNamespaces {
    const val MUSIC = "music"
    const val HOME = "home"
    const val ARTISTS_PAGES = "artists_pages"
    const val ARTISTS_PORTRAITS = "artists_portraits"
}

interface PageCacheStore {
    @Throws(Exception::class)
    suspend fun loadRaw(scope: String, key: String): ByteArray?
    @Throws(Exception::class)
    suspend fun loadRawBatch(scope: String, keys: Collection<String>): Map<String, ByteArray>
    @Throws(Exception::class)
    suspend fun saveRaw(scope: String, key: String, payload: ByteArray)
    @Throws(Exception::class)
    suspend fun scanPrefixRaw(scope: String, prefix: String): List<Pair<String, ByteArray>>
    @Throws(Exception::class)
    suspend fun remove(scope: String, key: String)
    @Throws(Exception::class)
    suspend fun removeAll(scope: String)
}

val defaultPageCacheJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

suspend inline fun <reified T> PageCacheStore.loadJson(
    scope: String,
    key: String,
    json: Json = defaultPageCacheJson,
): T? {
    val bytes = loadRaw(scope, key) ?: return null
    return try {
        json.decodeFromString<T>(bytes.decodeToString())
    } catch (_: SerializationException) {
        remove(scope, key)
        null
    } catch (_: IllegalArgumentException) {
        remove(scope, key)
        null
    }
}

suspend inline fun <reified T> PageCacheStore.saveJson(
    scope: String,
    key: String,
    value: T,
    json: Json = defaultPageCacheJson,
) {
    saveRaw(scope, key, json.encodeToString(value).encodeToByteArray())
}

suspend inline fun <reified T, R> PageCacheStore.forEachPrefixJson(
    scope: String,
    prefix: String,
    initial: R,
    json: Json = defaultPageCacheJson,
    shouldContinue: (accumulator: R, key: String, value: T) -> Boolean,
): R {
    val rows = scanPrefixRaw(scope, prefix)
    val invalidKeys = mutableListOf<String>()
    for ((key, bytes) in rows) {
        val decoded = try {
            json.decodeFromString<T>(bytes.decodeToString())
        } catch (_: SerializationException) {
            invalidKeys.add(key)
            continue
        } catch (_: IllegalArgumentException) {
            invalidKeys.add(key)
            continue
        }
        if (!shouldContinue(initial, key, decoded)) break
    }
    for (key in invalidKeys) {
        remove(scope, key)
    }
    return initial
}

class RoomPageCacheStore(
    private val dao: PageCacheDao,
    private val namespace: String,
    capacity: Int = DEFAULT_CAPACITY,
    maxCapacity: Int = DEFAULT_CAPACITY,
    private val clockMillis: () -> Long = ::defaultEpochMillis,
    private val ioDispatcher: CoroutineDispatcher = featureIoDispatcher,
) : PageCacheStore {

    private val effectiveCapacity: Int = capacity.coerceIn(1, maxOf(maxCapacity, 1))

    override suspend fun loadRaw(scope: String, key: String): ByteArray? = withContext(ioDispatcher) {
        val entity = dao.get(namespace, scope, key) ?: return@withContext null
        if (!isProtectedKey(key)) {
            val now = clockMillis()
            if (now - entity.updatedAtMs >= TOUCH_THROTTLE_MS) {
                dao.updateTimestamp(namespace, scope, key, now)
            }
        }
        entity.payload
    }

    override suspend fun loadRawBatch(scope: String, keys: Collection<String>): Map<String, ByteArray> {
        if (keys.isEmpty()) return emptyMap()
        return withContext(ioDispatcher) {
            val uniqueKeys = keys.distinct()
            val entities = dao.getBatch(namespace, scope, uniqueKeys)
            buildMap(entities.size) {
                for (entity in entities) {
                    put(entity.cacheKey, entity.payload)
                }
            }
        }
    }

    override suspend fun saveRaw(scope: String, key: String, payload: ByteArray): Unit =
        withContext(ioDispatcher) {
            val now = clockMillis()
            dao.upsertAndTrim(
                entity = PageCacheEntity(
                    namespace = namespace,
                    scope = scope,
                    cacheKey = key,
                    payload = payload,
                    updatedAtMs = now,
                ),
                limit = effectiveCapacity,
                protectedKeys = PROTECTED_EXACT_KEYS,
                protectedPrefix1 = "$PROTECTED_PREFIX_DAILY%",
                protectedPrefix2 = "$PROTECTED_PREFIX_STYLE_DAILY%",
            )
        }

    override suspend fun scanPrefixRaw(
        scope: String,
        prefix: String,
    ): List<Pair<String, ByteArray>> = withContext(ioDispatcher) {
        val rows = if (prefix.isEmpty()) {
            dao.scanFrom(namespace, scope, "")
        } else {
            val upper = prefixUpperBound(prefix)
            if (upper != null) {
                dao.scanRange(namespace, scope, prefix, upper)
            } else {
                dao.scanFrom(namespace, scope, prefix)
            }
        }
        rows.mapNotNull { entity ->
            if (prefix.isEmpty() || entity.cacheKey.startsWith(prefix)) {
                entity.cacheKey to entity.payload
            } else {
                null
            }
        }
    }

    override suspend fun remove(scope: String, key: String): Unit = withContext(ioDispatcher) {
        dao.delete(namespace, scope, key)
    }

    override suspend fun removeAll(scope: String): Unit = withContext(ioDispatcher) {
        dao.deleteByScope(namespace, scope)
    }

    companion object {
        const val DEFAULT_CAPACITY = 256
        const val TOUCH_THROTTLE_MS = 60_000L

        const val PROTECTED_PREFIX_DAILY = "daily:"
        const val PROTECTED_PREFIX_STYLE_DAILY = "style-daily:"

        val PROTECTED_EXACT_KEYS: List<String> = listOf(
            "library",
            "feed",
            "subscriptions",
            "home-charts",
            "home-roaming",
            "home-followed",
            "home-new-songs",
            "style-categories",
            "recommendations",
        )

        private val protectedExactKeySet: Set<String> = PROTECTED_EXACT_KEYS.toSet()

        fun isProtectedKey(key: String): Boolean {
            if (key in protectedExactKeySet) return true
            return key.startsWith(PROTECTED_PREFIX_DAILY) ||
                key.startsWith(PROTECTED_PREFIX_STYLE_DAILY)
        }

        // WHY: SQLite BINARY collation compares UTF-8 bytes, so advancing the last Unicode scalar preserves exact range bounds without invalid UTF-8 replacement.
        internal fun prefixUpperBound(prefix: String): String? {
            if (prefix.isEmpty()) return null
            val codePoints = mutableListOf<Int>()
            var index = 0
            while (index < prefix.length) {
                val ch = prefix[index]
                if (ch.isHighSurrogate() && index + 1 < prefix.length && prefix[index + 1].isLowSurrogate()) {
                    val high = ch.code
                    val low = prefix[index + 1].code
                    val cp = 0x10000 + ((high - 0xD800) shl 10) + (low - 0xDC00)
                    codePoints.add(cp)
                    index += 2
                } else {
                    codePoints.add(ch.code)
                    index += 1
                }
            }
            for (pos in codePoints.lastIndex downTo 0) {
                val next = nextUnicodeScalar(codePoints[pos]) ?: continue
                return buildString {
                    for (i in 0 until pos) {
                        appendCodePointCompat(codePoints[i])
                    }
                    appendCodePointCompat(next)
                }
            }
            return null
        }

        private fun nextUnicodeScalar(cp: Int): Int? = when {
            cp < 0xD7FF -> cp + 1
            cp == 0xD7FF -> 0xE000
            cp < 0x10FFFF -> cp + 1
            else -> null
        }

        private fun StringBuilder.appendCodePointCompat(cp: Int) {
            if (cp <= 0xFFFF) {
                append(cp.toChar())
            } else {
                val shifted = cp - 0x10000
                append((0xD800 + (shifted shr 10)).toChar())
                append((0xDC00 + (shifted and 0x3FF)).toChar())
            }
        }
    }
}
