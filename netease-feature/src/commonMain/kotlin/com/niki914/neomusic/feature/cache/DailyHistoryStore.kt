package com.niki914.neomusic.feature.cache

import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.feature.infra.AsiaShanghaiCalendar
import com.niki914.neomusic.feature.persistence.AtomicJsonStore
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.dto.DailySnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.toDto
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString

class DailyHistoryStore(
    private val fs: PlatformFileSystem,
) {
    @Throws(Exception::class)
    suspend fun save(userId: Long, snapshot: DailySnapshot) {
        require(userId > 0L) { "userId must be positive: $userId" }
        require(AsiaShanghaiCalendar.isValidDailySnapshotKey(snapshot.id)) {
            "Invalid daily snapshot id: ${snapshot.id}"
        }
        val store = AtomicJsonStore(fs, snapshotPath(userId, snapshot.id))
        store.writeText(FeatureJson.encodeToString(snapshot.toDto()))
    }

    @Throws(Exception::class)
    suspend fun load(userId: Long, snapshotId: String): DailySnapshot? {
        if (userId <= 0L || !AsiaShanghaiCalendar.isValidDailySnapshotKey(snapshotId)) {
            return null
        }
        val store = AtomicJsonStore(fs, snapshotPath(userId, snapshotId))
        val raw = store.readTextWithFallback() ?: return null
        return try {
            FeatureJson.decodeFromString<DailySnapshotDto>(raw).toDomain()
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @Throws(Exception::class)
    suspend fun loadAll(userId: Long): List<DailySnapshot> {
        if (userId <= 0L) return emptyList()
        return fs.listEntries("$HISTORY_DIR/$userId")
            .filter { it.endsWith(".json") }
            .mapNotNull { name -> load(userId, name.removeSuffix(".json")) }
    }

    @Throws(Exception::class)
    suspend fun deleteAll(userId: Long) {
        if (userId <= 0L) return
        fs.deleteRecursively("$HISTORY_DIR/$userId")
    }

    private fun snapshotPath(userId: Long, snapshotId: String): String =
        "$HISTORY_DIR/$userId/$snapshotId.json"

    private companion object {
        const val HISTORY_DIR = "DailyHistory"
    }
}
