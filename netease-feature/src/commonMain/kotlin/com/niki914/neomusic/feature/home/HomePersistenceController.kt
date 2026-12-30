package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.cache.DailyHistoryStore
import com.niki914.neomusic.feature.infra.AsiaShanghaiCalendar
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.SessionTaskBag
import com.niki914.neomusic.feature.persistence.KeyedCacheWriter
import com.niki914.neomusic.feature.persistence.PageCacheStore
import com.niki914.neomusic.feature.persistence.dto.DailySnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.HomeBlockDto
import com.niki914.neomusic.feature.persistence.dto.HomeFeedDto
import com.niki914.neomusic.feature.persistence.dto.PlaylistDetailDto
import com.niki914.neomusic.feature.persistence.dto.PlaylistDto
import com.niki914.neomusic.feature.persistence.dto.StyleCategoryDto
import com.niki914.neomusic.feature.persistence.dto.StyleDailySnapshotDto
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.forEachPrefixJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString

internal data class RestoredHome(
    val recommendations: List<Playlist> = emptyList(),
    val daily: DailySnapshot? = null,
    val styleDaily: StyleDailySnapshot? = null,
    val categories: List<StyleCategory> = emptyList(),
    val feed: HomeFeed? = null,
    val charts: HomeBlock? = null,
    val followed: HomeBlock? = null,
    val newSongs: HomeBlock? = null,
    val roaming: RoamingCache? = null,
)

internal class HomePersistenceController(
    private val pageCache: PageCacheStore,
    private val cacheWriter: KeyedCacheWriter,
    private val dailyHistoryStore: DailyHistoryStore?,
    private val sessionScope: SessionScope,
    private val scopeProvider: () -> String,
) {
    suspend fun restoreHome(scope: String, date: String, signedIn: Boolean): RestoredHome {
        val keys = buildList {
            add(KEY_RECOMMENDATIONS)
            add(KEY_FEED)
            add(KEY_CHARTS)
            add(KEY_NEW_SONGS)
            if (signedIn) {
                add(KEY_DAILY_PREFIX + date)
                add(KEY_STYLE_DAILY_PREFIX + date)
                add(KEY_STYLE_CATEGORIES)
                add(KEY_FOLLOWED)
                add(KEY_ROAMING)
            }
        }
        val raw = loadRawBatchSafe(scope, keys)
        if (!currentCoroutineContext().isActive) return RestoredHome()
        return RestoredHome(
            recommendations = decodeOrNull<List<PlaylistDto>>(raw[KEY_RECOMMENDATIONS])?.map { it.toDomain() }.orEmpty(),
            daily = decodeOrNull<DailySnapshotDto>(raw[KEY_DAILY_PREFIX + date])?.toDomain(),
            styleDaily = decodeOrNull<StyleDailySnapshotDto>(raw[KEY_STYLE_DAILY_PREFIX + date])?.toDomain(),
            categories = decodeOrNull<List<StyleCategoryDto>>(raw[KEY_STYLE_CATEGORIES])?.map { it.toDomain() }.orEmpty(),
            feed = decodeOrNull<HomeFeedDto>(raw[KEY_FEED])?.toDomain(),
            charts = decodeOrNull<HomeBlockDto>(raw[KEY_CHARTS])?.toDomain(),
            followed = decodeOrNull<HomeBlockDto>(raw[KEY_FOLLOWED])?.toDomain(),
            newSongs = decodeOrNull<HomeBlockDto>(raw[KEY_NEW_SONGS])?.toDomain(),
            roaming = decodeOrNull<RoamingCacheDto>(raw[KEY_ROAMING])?.toDomain(),
        )
    }

    suspend fun restorePlaylistDetails(scope: String, ids: List<Long>): Map<Long, PlaylistDetail> {
        if (ids.isEmpty() || !currentCoroutineContext().isActive) return emptyMap()
        val raw = loadRawBatchSafe(scope, ids.map { "$KEY_PLAYLIST_PREFIX$it" })
        val decoded = mutableMapOf<Long, PlaylistDetail>()
        for (id in ids) {
            if (!currentCoroutineContext().isActive) return emptyMap()
            val payload = raw["$KEY_PLAYLIST_PREFIX$id"] ?: continue
            decodeOrNull<PlaylistDetailDto>(payload)?.toDomain()?.let { decoded[id] = it }
        }
        return decoded
    }

    suspend fun loadDetail(scope: String, id: Long): PlaylistDetail? =
        loadDecoded<PlaylistDetailDto>(scope, "$KEY_PLAYLIST_PREFIX$id")?.toDomain()

    suspend fun loadDailySnapshot(scope: String, key: String): DailySnapshot? {
        val fromCache = loadDecoded<DailySnapshotDto>(scope, KEY_DAILY_PREFIX + key)?.toDomain()
        if (fromCache != null && matchesDailySnapshot(fromCache, key)) {
            return fromCache
        }
        val userId = scope.toLongOrNull()?.takeIf { it > 0L && scope == it.toString() } ?: return null
        val fromArchive = try {
            dailyHistoryStore?.load(userId, key)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch corrupt history archive degrades to cache miss
            null
        }
        return fromArchive?.takeIf { matchesDailySnapshot(it, key) }
    }

    suspend fun writeDailyArchive(userId: Long, snapshot: DailySnapshot) {
        if (userId <= 0L) return
        dailyHistoryStore?.save(userId, snapshot)
    }

    suspend fun readCachedTracks(ids: Set<Long>, scope: String): List<Track> {
        if (ids.isEmpty() || !currentCoroutineContext().isActive) return emptyList()
        val remaining = ids.toMutableSet()
        val found = mutableListOf<Track>()

        fun appendMatches(tracks: List<Track>): Boolean {
            for (track in tracks) {
                if (remaining.remove(track.id)) {
                    found.add(track)
                    if (remaining.isEmpty()) return false
                }
            }
            return true
        }

        try {
            pageCache.forEachPrefixJson<PlaylistDetailDto, Unit>(
                scope = scope,
                prefix = KEY_PLAYLIST_PREFIX,
                initial = Unit,
                json = FeatureJson,
            ) { _, _, dto -> appendMatches(dto.tracks.map { it.toDomain() }) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch cache scan failure degrades gracefully
        }
        if (remaining.isEmpty() || !currentCoroutineContext().isActive) return found

        try {
            pageCache.forEachPrefixJson<DailySnapshotDto, Unit>(
                scope = scope,
                prefix = KEY_DAILY_PREFIX,
                initial = Unit,
                json = FeatureJson,
            ) { _, key, dto ->
                val snapshot = dto.toDomain()
                if (matchesDailySnapshot(snapshot, key.removePrefix(KEY_DAILY_PREFIX))) {
                    appendMatches(snapshot.tracks)
                } else {
                    true
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch cache scan failure degrades gracefully
        }
        if (remaining.isEmpty() || !currentCoroutineContext().isActive) return found

        // WHY: third stage mirrors main — page cache may have evicted the daily entries while the on-disk DailyHistory archives remain.
        val userId = scope.toLongOrNull()?.takeIf { it > 0L && scope == it.toString() }
        if (userId != null && dailyHistoryStore != null) {
            try {
                for (snapshot in dailyHistoryStore.loadAll(userId)) {
                    if (!matchesDailySnapshot(snapshot, snapshot.id)) continue
                    if (!appendMatches(snapshot.tracks)) break
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch archive scan failure degrades gracefully
            }
        }
        return found
    }

    fun saveFeed(value: HomeFeed) = enqueueJson(KEY_FEED, value.toDto())
    fun saveRecommendations(value: List<Playlist>) = enqueueJson(KEY_RECOMMENDATIONS, value.map { it.toDto() })
    fun saveCharts(value: HomeBlock) = enqueueJson(KEY_CHARTS, value.toDto())
    fun saveFollowed(value: HomeBlock) = enqueueJson(KEY_FOLLOWED, value.toDto())
    fun saveNewSongs(value: HomeBlock) = enqueueJson(KEY_NEW_SONGS, value.toDto())
    fun saveDaily(value: DailySnapshot, key: String) = enqueueJson(KEY_DAILY_PREFIX + key, value.toDto())
    fun saveStyleDaily(value: StyleDailySnapshot, date: String) = enqueueJson(KEY_STYLE_DAILY_PREFIX + date, value.toDto())
    fun saveStyleCategories(value: List<StyleCategory>) = enqueueJson(KEY_STYLE_CATEGORIES, value.map { it.toDto() })
    fun saveDetail(id: Long, value: PlaylistDetail) = enqueueJson("$KEY_PLAYLIST_PREFIX$id", value.toDto())
    fun saveRoaming(value: RoamingCache) = enqueueJson(KEY_ROAMING, value.toDto())

    fun takePending(into: SessionTaskBag) {
        for ((index, job) in cacheWriter.takePending().withIndex()) {
            into.insert("home-cache-write-$index", job)
        }
    }

    suspend fun flush() {
        cacheWriter.flush()
    }

    private inline fun <reified T> enqueueJson(key: String, value: T) {
        val revision = sessionScope.revision
        val targetScope = scopeProvider()
        val payload = FeatureJson.encodeToString(value).encodeToByteArray()
        cacheWriter.enqueue(targetScope, key, payload) {
            sessionScope.isCurrent(revision)
        }
    }

    private suspend inline fun <reified T> loadDecoded(scope: String, key: String): T? {
        val bytes = try {
            pageCache.loadRaw(scope, key)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) { // githooks:ignore bare-catch cache read failure degrades to miss
            return null
        } ?: return null
        return decodeOrNull<T>(bytes) ?: run {
            try {
                pageCache.remove(scope, key)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch corrupt cleanup is best effort
            }
            null
        }
    }

    private suspend fun loadRawBatchSafe(scope: String, keys: List<String>): Map<String, ByteArray> = try {
        pageCache.loadRawBatch(scope, keys)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) { // githooks:ignore bare-catch cache batch failure degrades to empty restore
        emptyMap()
    }

    private inline fun <reified T> decodeOrNull(bytes: ByteArray?): T? {
        if (bytes == null) return null
        return try {
            FeatureJson.decodeFromString<T>(bytes.decodeToString())
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        const val KEY_RECOMMENDATIONS = "recommendations"
        const val KEY_FEED = "feed"
        const val KEY_CHARTS = "home-charts"
        const val KEY_FOLLOWED = "home-followed"
        const val KEY_NEW_SONGS = "home-new-songs"
        const val KEY_STYLE_CATEGORIES = "style-categories"
        const val KEY_ROAMING = "home-roaming"
        const val KEY_DAILY_PREFIX = "daily:"
        const val KEY_STYLE_DAILY_PREFIX = "style-daily:"
        const val KEY_PLAYLIST_PREFIX = "playlist:"

        fun matchesDailySnapshot(snapshot: DailySnapshot, key: String): Boolean =
            AsiaShanghaiCalendar.isValidDailySnapshotKey(snapshot.id) &&
                isIsoDate(snapshot.date) &&
                (snapshot.id == key || snapshot.date == key) &&
                (isCanonicalUuid(snapshot.id) || snapshot.id == snapshot.date)

        private fun isIsoDate(value: String): Boolean =
            value.length == 10 && value[4] == '-' && value[7] == '-' &&
                AsiaShanghaiCalendar.isValidDailySnapshotKey(value)

        private fun isCanonicalUuid(value: String): Boolean =
            value.length == 36 && AsiaShanghaiCalendar.isValidDailySnapshotKey(value)
    }
}
