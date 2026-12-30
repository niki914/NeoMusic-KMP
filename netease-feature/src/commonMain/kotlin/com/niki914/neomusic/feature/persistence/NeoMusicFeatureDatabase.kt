package com.niki914.neomusic.feature.persistence

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.Transaction
import androidx.room.ConstructedBy
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext

const val DEFAULT_FEATURE_DB_NAME = "neomusic_feature.db"

@Entity(
    tableName = "page_content",
    primaryKeys = ["namespace", "scope", "cache_key"],
    indices = [Index(value = ["namespace", "updated_at_ms"])],
)
data class PageCacheEntity(
    val namespace: String,
    val scope: String,
    @ColumnInfo(name = "cache_key") val cacheKey: String,
    val payload: ByteArray,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PageCacheEntity) return false
        return namespace == other.namespace &&
            scope == other.scope &&
            cacheKey == other.cacheKey &&
            payload.contentEquals(other.payload) &&
            updatedAtMs == other.updatedAtMs
    }

    override fun hashCode(): Int {
        var result = namespace.hashCode()
        result = 31 * result + scope.hashCode()
        result = 31 * result + cacheKey.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + updatedAtMs.hashCode()
        return result
    }
}

@Entity(tableName = "kv_preferences")
data class KeyValueEntity(
    @PrimaryKey val key: String,
    val value: String,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
)

@Dao
interface PageCacheDao {
    @Query(
        "SELECT * FROM page_content " +
            "WHERE namespace = :namespace AND scope = :scope AND cache_key = :cacheKey LIMIT 1",
    )
    suspend fun get(namespace: String, scope: String, cacheKey: String): PageCacheEntity?

    @Query(
        "SELECT * FROM page_content " +
            "WHERE namespace = :namespace AND scope = :scope AND cache_key IN (:cacheKeys)",
    )
    suspend fun getBatch(
        namespace: String,
        scope: String,
        cacheKeys: List<String>,
    ): List<PageCacheEntity>

    @Query(
        "SELECT * FROM page_content " +
            "WHERE namespace = :namespace AND scope = :scope " +
            "AND cache_key >= :lowerBound AND cache_key < :upperBound " +
            "ORDER BY cache_key",
    )
    suspend fun scanRange(
        namespace: String,
        scope: String,
        lowerBound: String,
        upperBound: String,
    ): List<PageCacheEntity>

    @Query(
        "SELECT * FROM page_content " +
            "WHERE namespace = :namespace AND scope = :scope AND cache_key >= :lowerBound " +
            "ORDER BY cache_key",
    )
    suspend fun scanFrom(
        namespace: String,
        scope: String,
        lowerBound: String,
    ): List<PageCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PageCacheEntity)

    @Query(
        "UPDATE page_content SET updated_at_ms = :updatedAtMs " +
            "WHERE namespace = :namespace AND scope = :scope AND cache_key = :cacheKey",
    )
    suspend fun updateTimestamp(
        namespace: String,
        scope: String,
        cacheKey: String,
        updatedAtMs: Long,
    )

    @Query("SELECT COUNT(*) FROM page_content WHERE namespace = :namespace")
    suspend fun count(namespace: String): Int

    @Query(
        "DELETE FROM page_content " +
            "WHERE namespace = :namespace AND scope = :scope AND cache_key = :cacheKey",
    )
    suspend fun delete(namespace: String, scope: String, cacheKey: String)

    @Query("DELETE FROM page_content WHERE namespace = :namespace AND scope = :scope")
    suspend fun deleteByScope(namespace: String, scope: String)

    @Query(
        "DELETE FROM page_content " +
            "WHERE namespace = :namespace " +
            "AND cache_key NOT IN (:protectedKeys) " +
            "AND cache_key NOT LIKE :protectedPrefix1 " +
            "AND cache_key NOT LIKE :protectedPrefix2 " +
            "AND rowid NOT IN (" +
            "SELECT rowid FROM page_content " +
            "WHERE namespace = :namespace " +
            "ORDER BY updated_at_ms DESC, rowid DESC LIMIT :limit)",
    )
    suspend fun trimNamespace(
        namespace: String,
        limit: Int,
        protectedKeys: List<String>,
        protectedPrefix1: String,
        protectedPrefix2: String,
    )

    @Transaction
    suspend fun upsertAndTrim(
        entity: PageCacheEntity,
        limit: Int,
        protectedKeys: List<String>,
        protectedPrefix1: String,
        protectedPrefix2: String,
    ) {
        upsert(entity)
        if (count(entity.namespace) > limit) {
            trimNamespace(
                namespace = entity.namespace,
                limit = limit,
                protectedKeys = protectedKeys,
                protectedPrefix1 = protectedPrefix1,
                protectedPrefix2 = protectedPrefix2,
            )
        }
    }
}

@Dao
interface KeyValueDao {
    @Query("SELECT * FROM kv_preferences WHERE `key` = :key LIMIT 1")
    suspend fun get(key: String): KeyValueEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: KeyValueEntity)

    @Query("DELETE FROM kv_preferences WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("SELECT * FROM kv_preferences")
    suspend fun getAll(): List<KeyValueEntity>
}

@Database(
    entities = [
        PageCacheEntity::class,
        KeyValueEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(NeoMusicFeatureDatabaseConstructor::class)
abstract class NeoMusicFeatureDatabase : RoomDatabase() {
    abstract fun pageCacheDao(): PageCacheDao
    abstract fun keyValueDao(): KeyValueDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object NeoMusicFeatureDatabaseConstructor : RoomDatabaseConstructor<NeoMusicFeatureDatabase> {
    override fun initialize(): NeoMusicFeatureDatabase
}

expect val featureIoDispatcher: CoroutineDispatcher

expect fun defaultEpochMillis(): Long

fun configureFeatureDatabase(
    builder: RoomDatabase.Builder<NeoMusicFeatureDatabase>,
    queryCoroutineContext: CoroutineContext = featureIoDispatcher,
): NeoMusicFeatureDatabase {
    return builder
        .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
        .setQueryCoroutineContext(queryCoroutineContext)
        .build()
}
