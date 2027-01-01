// githooks:ignore-file file-token-limit
package com.niki914.neomusic.playback

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log // githooks:ignore log-api
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PriorityTaskManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.SongUnavailableException
import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.SongAudio
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.feature.music.NeteaseMusicStore
import com.niki914.neomusic.mapper.toSongAudio
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

fun interface SongStreamResolver {
    suspend fun resolveStream(songId: Long, requested: AudioQuality): SongAudio
}

class KmpSongStreamResolver(
    private val musicStore: NeteaseMusicStore,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : SongStreamResolver {
    // WHY: KMP stream() resolves at the current network tier; requested stays a cache-key and tracing label only
    override suspend fun resolveStream(songId: Long, requested: AudioQuality): SongAudio {
        try {
            return musicStore.stream(songId).toSongAudio(clockMillis())
        } catch (error: DomainError.Unavailable) {
            throw SongUnavailableException(error.message ?: "歌曲不可用")
        } catch (error: DomainError.Http) {
            if (error.statusCode == 404 || error.statusCode == 403) {
                throw SongUnavailableException(error.message ?: "歌曲不可用")
            }
            throw IOException(error.message ?: "音频加载失败", error)
        } catch (error: DomainError) {
            throw IOException(error.message ?: "音频加载失败", error)
        }
    }
}

fun interface AccompanimentStreamResolver {
    suspend fun resolveAccompanimentStream(songId: Long): SongAudio?
}

class KmpAccompanimentStreamResolver(
    private val musicStore: NeteaseMusicStore,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : AccompanimentStreamResolver {
    override suspend fun resolveAccompanimentStream(songId: Long): SongAudio? =
        musicStore.accompanimentStream(songId)?.toSongAudio(clockMillis())
}

internal fun accompanimentUri(songId: Long): Uri = Uri.parse("neomusic://accompaniment/$songId")

internal fun isAccompanimentUri(uri: Uri?): Boolean =
    uri?.scheme == "neomusic" && uri.host == "accompaniment"

@Serializable
internal data class CachedAudio(
    val key: String,
    val songId: Long,
    val requestedQuality: String,
    val level: String,
    val size: Long,
    val gainDb: Double?,
    val peak: Double?,
    val accompaniment: Boolean = false,
)

@OptIn(UnstableApi::class)
internal class PlaybackAudioCache(
    context: Context,
    private val scope: CoroutineScope,
    private val ownerProvider: () -> Long,
    private val preferences: PlaybackPreferencesStore,
    private val streamResolver: SongStreamResolver,
    private val accompanimentResolver: AccompanimentStreamResolver,
) {
    val priority = PriorityTaskManager()
    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }
    private val indexFile = AtomicFile(File(appContext.filesDir, "playback/audio-cache.json"))
    private val indexLock = Any()
    private var index = AudioCacheIndex()
    private val uses = ConcurrentHashMap<Long, CachedSongUse>()
    private val urls = ConcurrentHashMap<String, CachedUrl>()
    private val urlRefreshes = ConcurrentHashMap<String, AudioUrlRefreshBudget>()
    private val resolutionLocks = ConcurrentHashMap<String, Any>()
    private val debugOverrides = ConcurrentHashMap<Long, SongAudio>()
    private val maintenance = AudioCacheMaintenance()
    private val evictor = PlaybackCacheEvictor(MaxBytes, uses)
    @Volatile private var playingEntryKey: String? = null
    private val storage = scope.async(Dispatchers.IO) {
        synchronized(indexLock) { // githooks:ignore monitor-lock
            index = readIndex()
            uses.putAll(index.uses)
        }
        try {
            val cache = SimpleCache(
                File(appContext.cacheDir, "playback-audio"), evictor,
                StandaloneDatabaseProvider(appContext),
            )
            try {
                cache.checkInitialization()
                cache
            } catch (error: Exception) {
                cache.release()
                throw error
            }
        } catch (error: Exception) {
            Log.w(Tag, "音频缓存不可用，回退网络播放", error) // githooks:ignore log-api
            null
        }
    }

    fun owner(): Long = ownerProvider()

    fun registerDebugOverride(songId: Long, audio: SongAudio) {
        debugOverrides[songId] = audio
    }

    fun clearDebugOverrides() {
        debugOverrides.clear()
    }

    fun setPlayingSong(songId: Long?, entryKey: String? = null) {
        evictor.playingSongId = songId
        playingEntryKey = entryKey
    }

    fun setNextSong(songId: Long?) {
        evictor.nextSongId = songId
    }

    fun recordPlay(songId: Long) {
        scope.launch(Dispatchers.IO) {
            storage.await()
            synchronized(indexLock) { // githooks:ignore monitor-lock
                val previous = uses[songId] ?: CachedSongUse()
                uses[songId] = CachedSongUse(
                    (previous.plays + 1).coerceAtLeast(previous.plays), System.currentTimeMillis(),
                )
                index = index.copy(uses = uses.toMap())
                writeIndex()
            }
        }
    }

    fun factory(onResolved: (String, CachedAudio) -> Unit): DataSource.Factory =
        DataSource.Factory { AudioDataSource(onResolved) }

    suspend fun cacheSize(): Long = withContext(Dispatchers.IO) {
        storage.await()?.cacheSpace ?: throw IOException("音频缓存暂不可用")
    }

    suspend fun clearUnused(): Unit = withContext(Dispatchers.IO) {
        val cache = storage.await() ?: throw IOException("音频缓存暂不可用")
        maintenance.clearUnused(cache.keys, cache::removeResource)
    }

    fun preload(songId: Long, requested: AudioQuality, owner: Long, task: AudioPreloadTask) {
        val cache = awaitStorage() ?: return
        if (task.cancelled) return
        priority.add(C.PRIORITY_DOWNLOAD)
        var protectedKey: String? = null
        try {
            priority.proceed(C.PRIORITY_DOWNLOAD)
            if (task.cancelled) return
            val audio = resolve(songId, requested, owner, cache)
            if (task.cancelled) return
            maintenance.acquire(audio.key)
            protectedKey = audio.key
            val protectedSize = cache.keys.filter { it.substringBefore(':').toLongOrNull() == evictor.playingSongId }
                .sumOf { key -> cache.getCachedSpans(key).sumOf { it.length } }
            val budget = (MaxBytes - protectedSize).coerceAtLeast(0)
            val length = if (audio.size > 0) minOf(audio.size, budget) else budget
            if (length == 0L) return
            val writer = CacheWriter(
                cacheFactory(cache, audio, preload = true).createDataSource(),
                DataSpec.Builder().setUri(songUri(songId)).setKey(audio.key).setLength(length)
                    .setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build(),
                null, null,
            )
            task.writer = writer
            if (task.cancelled) writer.cancel()
            while (!task.cancelled) {
                priority.proceed(C.PRIORITY_DOWNLOAD)
                try {
                    writer.cache()
                    break
                } catch (_: PriorityTaskManager.PriorityTooLowException) {
                }
            }
            if (task.cancelled) return
            val total = ContentMetadata.getContentLength(cache.getContentMetadata(audio.key))
            if (total > 0 && cache.isCached(audio.key, 0, total)) {
                Log.i(Tag, "下一首缓存完整 song=$songId bytes=$total") // githooks:ignore log-api
            } else if (audio.size > length) {
                Log.i(Tag, "容量不足，仅预缓存下一首的部分音频 song=$songId bytes=$length") // githooks:ignore log-api
            } else {
                throw IOException("下一首音频尚未完整写入缓存")
            }
        } finally {
            protectedKey?.let(maintenance::release)
            priority.remove(C.PRIORITY_DOWNLOAD)
            task.writer = null
        }
    }

    private fun awaitStorage(): SimpleCache? = runBlocking { storage.await() }

    private fun resolveStreamBlocking(songId: Long, requested: AudioQuality): SongAudio =
        runBlocking { streamResolver.resolveStream(songId, requested) }

    private fun resolveAccompanimentBlocking(songId: Long): SongAudio =
        runBlocking { accompanimentResolver.resolveAccompanimentStream(songId) }
            ?: throw IOException("跟唱伴奏不可用")

    private fun resolve(
        songId: Long,
        requested: AudioQuality,
        owner: Long,
        cache: SimpleCache?,
        accompaniment: Boolean = false,
    ): CachedAudio {
        if (!accompaniment) {
            debugOverrides[songId]?.let { audio ->
                val resource = resource(songId, requested.wire, audio)
                rememberUrl(resource, audio)
                return resource
            }
        }
        // WHY: accompaniment request/cache keys never collide with the lossless original stream entry
        val requestKey = if (accompaniment) "accompany:$owner:$songId" else "$owner:$songId:${requested.wire}"
        synchronized(resolutionLocks.computeIfAbsent(requestKey) { Any() }) { // githooks:ignore monitor-lock
            val previous = synchronized(indexLock) { index.requests[requestKey] } // githooks:ignore monitor-lock
                ?.takeIf { AudioQuality.fromWire(it.level) in AudioQuality.supported }
            val storedLength = previous?.let { audio ->
                cache?.let { ContentMetadata.getContentLength(it.getContentMetadata(audio.key)) }
                    ?.takeIf { it > 0 } ?: audio.size
            } ?: 0
            if (previous != null && (
                urls[previous.key]?.valid() == true ||
                    (storedLength > 0 && cache?.isCached(previous.key, 0, storedLength) == true)
                )) return previous
            val audio = if (accompaniment) resolveAccompanimentBlocking(songId)
                else resolveStreamBlocking(songId, requested)
            val resource = resource(songId, requested.wire, audio, accompaniment)
            rememberUrl(resource, audio)
            synchronized(indexLock) { // githooks:ignore monitor-lock
                index = index.copy(requests = index.requests + (requestKey to resource))
                writeIndex()
            }
            return resource
        }
    }

    // WHY: continuation reads must stay on the same audio file, so MD5 joins level/type/size/URL path in the cache key
    private fun resource(
        songId: Long,
        requested: String,
        audio: SongAudio,
        accompaniment: Boolean = false,
    ): CachedAudio {
        val prefix = if (accompaniment) "accompany:" else ""
        val identity = "$prefix${audio.level}:${audio.type}:${audio.sizeBytes}:${Uri.parse(audio.url).encodedPath}" +
            audio.md5.takeIf { it.isNotEmpty() }?.let { ":$it" }.orEmpty()
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val key = if (accompaniment) "$songId:accompany:$digest" else "$songId:$digest"
        return CachedAudio(key, songId, requested, audio.level, audio.sizeBytes, audio.gainDb, audio.peak, accompaniment)
    }

    private fun rememberUrl(resource: CachedAudio, audio: SongAudio) {
        val lifetime = (audio.expiresInSeconds - 30).coerceIn(0, 86_400) * 1_000
        urls[resource.key] = CachedUrl(audio.url, SystemClock.elapsedRealtime() + lifetime)
    }

    private fun url(resource: CachedAudio): String {
        synchronized(resolutionLocks.computeIfAbsent(resource.key) { Any() }) { // githooks:ignore monitor-lock
            urls[resource.key]?.takeIf { it.valid() }?.let { return it.url }
            val requested = AudioQuality.fromWire(resource.requestedQuality) ?: preferences.currentQuality()
            val audio = if (resource.accompaniment) resolveAccompanimentBlocking(resource.songId)
                else resolveStreamBlocking(resource.songId, requested)
            val updated = resource(resource.songId, resource.requestedQuality, audio, resource.accompaniment)
            if (updated.key != resource.key) {
                urls.remove(resource.key)
                synchronized(indexLock) { // githooks:ignore monitor-lock
                    index = index.copy(requests = index.requests.filterValues { it.key != resource.key })
                    writeIndex()
                }
                throw AudioResourceChangedException()
            }
            rememberUrl(resource, audio)
            return audio.url
        }
    }

    private fun invalidateFailedUrl(resource: CachedAudio, failedUrl: String): Boolean {
        synchronized(resolutionLocks.computeIfAbsent(resource.key) { Any() }) { // githooks:ignore monitor-lock
            val current = urls[resource.key] ?: return false
            // WHY: preload and playback can fail concurrently; a stale failure must keep the refreshed URL
            if (current.url != failedUrl) return true
            if (!urlRefreshes.computeIfAbsent(resource.key) { AudioUrlRefreshBudget() }
                    .claim(SystemClock.elapsedRealtime())) return false
            urls.remove(resource.key)
            return true
        }
    }

    private fun upstream(resource: CachedAudio): DataSource.Factory = DataSource.Factory {
        val delegate = DefaultDataSource.Factory(appContext).createDataSource()
        object : DataSource by delegate {
            private var activeUrl: String? = null

            override fun open(dataSpec: DataSpec): Long {
                val current = url(resource)
                activeUrl = current
                try {
                    return delegate.open(dataSpec.withUri(Uri.parse(current)))
                } catch (error: HttpDataSource.HttpDataSourceException) {
                    val recovery = recovery(error)
                    if (recovery == AudioUrlRecovery.None || !invalidateFailedUrl(resource, current) ||
                        recovery != AudioUrlRecovery.Immediate) throw error
                    delegate.close()
                    activeUrl = url(resource)
                    try {
                        return delegate.open(dataSpec.withUri(Uri.parse(requireNotNull(activeUrl))))
                    } catch (retryError: HttpDataSource.HttpDataSourceException) {
                        invalidate(retryError)
                        throw retryError
                    }
                }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = try {
                delegate.read(buffer, offset, length)
            } catch (error: HttpDataSource.HttpDataSourceException) {
                invalidate(error)
                throw error
            }

            private fun invalidate(error: HttpDataSource.HttpDataSourceException) {
                if (recovery(error) != AudioUrlRecovery.None) {
                    activeUrl?.let { invalidateFailedUrl(resource, it) }
                }
            }

            private fun recovery(error: HttpDataSource.HttpDataSourceException): AudioUrlRecovery =
                audioUrlRecovery((error as? HttpDataSource.InvalidResponseCodeException)?.responseCode, error.reason)
        }
    }

    private fun cacheFactory(
        cache: SimpleCache,
        audio: CachedAudio,
        preload: Boolean,
        writable: Boolean = true,
    ): CacheDataSource.Factory {
        // WHY: bounded preload records no EOF, so known total length must enter content metadata for offline tail reads
        if (audio.size > 0 && ContentMetadata.getContentLength(cache.getContentMetadata(audio.key)) == C.LENGTH_UNSET.toLong()) {
            cache.applyContentMetadataMutations(
                audio.key, ContentMetadataMutations.setContentLength(ContentMetadataMutations(), audio.size),
            )
        }
        return CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream(audio))
            .setCacheWriteDataSinkFactory(if (writable) {
                CacheDataSink.Factory().setCache(cache).setFragmentSize(FragmentBytes)
            } else null)
            .setUpstreamPriorityTaskManager(priority)
            .setUpstreamPriority(if (preload) C.PRIORITY_DOWNLOAD else C.PRIORITY_PLAYBACK)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR or
                if (preload) CacheDataSource.FLAG_BLOCK_ON_CACHE else 0)
    }

    private inner class AudioDataSource(private val onResolved: (String, CachedAudio) -> Unit) : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var delegate: DataSource? = null
        private var entryKey: String? = null
        private var selected: CachedAudio? = null
        private var cache: SimpleCache? = null
        private var request: DataSpec? = null
        private var bytesRead = 0L
        private var writable = false
        private var direct = false
        private var protectedKey: String? = null

        override fun addTransferListener(transferListener: TransferListener) {
            listeners += transferListener
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val id = dataSpec.uri.lastPathSegment?.toLongOrNull() ?: throw IOException("无法识别的歌曲地址")
            val key = dataSpec.key ?: id.toString()
            val accompaniment = isAccompanimentUri(dataSpec.uri)
            val overrideAudio = if (accompaniment) null else debugOverrides[id]
            if (overrideAudio != null) {
                val audio = resource(id, preferences.currentQuality().wire, overrideAudio)
                rememberUrl(audio, overrideAudio)
                selected = audio
                entryKey = key
                if (protectedKey != audio.key) {
                    protectedKey?.let(maintenance::release)
                    maintenance.acquire(audio.key)
                    protectedKey = audio.key
                }
                onResolved(key, audio)
                request = dataSpec.buildUpon().setUri(Uri.parse(overrideAudio.url)).setKey(audio.key)
                    .setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
                bytesRead = 0
                writable = false
                direct = true
                val source = DefaultDataSource.Factory(appContext).createDataSource()
                delegate = source
                listeners.forEach(source::addTransferListener)
                return source.open(requireNotNull(request))
            }
            val cache = awaitStorage()
            this.cache = cache
            if (entryKey != key || selected == null || selected?.accompaniment != accompaniment) {
                selected = resolve(id, preferences.currentQuality(), owner(), cache, accompaniment)
                entryKey = key
            }
            val audio = requireNotNull(selected)
            if (protectedKey != audio.key) {
                protectedKey?.let(maintenance::release)
                maintenance.acquire(audio.key)
                protectedKey = audio.key
            }
            onResolved(key, audio)
            val total = cache?.let { ContentMetadata.getContentLength(it.getContentMetadata(audio.key)) }
                ?.takeIf { it > 0 } ?: audio.size
            if (total > 0 && cache?.isCached(audio.key, 0, total) == true) {
                Log.i(Tag, "本地完整缓存命中 song=$id bytes=$total") // githooks:ignore log-api
            }
            request = dataSpec.buildUpon().setKey(audio.key)
                .setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
            bytesRead = 0
            return openSource(audio, cache)
        }

        private fun openSource(audio: CachedAudio, cache: SimpleCache?): Long {
            direct = false
            writable = entryKey == playingEntryKey
            // WHY: next-track preparation runs non-writable here so its paused network read cannot hold the preload write lock
            val source = if (cache == null) upstream(audio).createDataSource()
                else cacheFactory(cache, audio, preload = false, writable = writable).createDataSource()
            delegate = source
            listeners.forEach(source::addTransferListener)
            return source.open(requireNotNull(request).subrange(bytesRead))
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val audio = requireNotNull(selected)
            if (!direct && writable != (entryKey == playingEntryKey)) {
                closeForReopen()
                openSource(audio, cache)
            }
            val count = try {
                requireNotNull(delegate).read(buffer, offset, length)
            } catch (error: HttpDataSource.HttpDataSourceException) {
                val position = requireNotNull(request).position + bytesRead
                if (direct || cache?.isCached(audio.key, position, 1) != true) throw error
                closeForReopen()
                openSource(audio, cache)
                requireNotNull(delegate).read(buffer, offset, length)
            }
            if (count > 0) bytesRead += count
            return count
        }

        private fun closeForReopen() {
            try {
                delegate?.close()
            } catch (error: IOException) {
                Log.d(Tag, "关闭旧连接失败，继续按相同位置读取缓存", error) // githooks:ignore log-api
            }
        }

        override fun getUri(): Uri? = delegate?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()

        override fun close() {
            try {
                delegate?.close()
            } finally {
                delegate = null
                protectedKey?.let(maintenance::release)
                protectedKey = null
            }
        }
    }

    private fun readIndex(): AudioCacheIndex = try {
        indexFile.openRead().bufferedReader(Charsets.UTF_8).use { json.decodeFromString<AudioCacheIndex>(it.readText()) }
    } catch (_: FileNotFoundException) {
        AudioCacheIndex()
    } catch (error: Exception) {
        Log.w(Tag, "音频缓存索引读取失败，将按音源重新建立", error) // githooks:ignore log-api
        AudioCacheIndex()
    }

    private fun writeIndex() {
        var output: java.io.FileOutputStream? = null
        try {
            indexFile.baseFile.parentFile?.mkdirs()
            output = indexFile.startWrite()
            output.write(json.encodeToString(AudioCacheIndex.serializer(), index).toByteArray(Charsets.UTF_8))
            indexFile.finishWrite(output)
        } catch (error: Exception) {
            output?.let(indexFile::failWrite)
            Log.w(Tag, "音频缓存索引写入失败", error) // githooks:ignore log-api
        }
    }

    private data class CachedUrl(val url: String, val expiresAt: Long) {
        fun valid() = SystemClock.elapsedRealtime() < expiresAt
    }

    @Serializable
    private data class AudioCacheIndex(
        val requests: Map<String, CachedAudio> = emptyMap(),
        val uses: Map<Long, CachedSongUse> = emptyMap(),
    )

    companion object {
        const val MaxBytes = 1_024L * 1_024 * 1_024
        private const val FragmentBytes = 2L * 1_024 * 1_024
        private const val Tag = "PlaybackAudioCache"
    }
}

@OptIn(UnstableApi::class)
internal class AudioPreloadTask {
    @Volatile var cancelled = false
        private set
    @Volatile var writer: CacheWriter? = null

    fun cancel() {
        cancelled = true
        writer?.cancel()
    }
}

internal class AudioResourceChangedException : IOException("歌曲音源已变化，需要重新加载")
