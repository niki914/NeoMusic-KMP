package com.niki914.neomusic.lyrics.data

import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.lyrics.LyricsDocumentParser
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.lyrics.model.Lyrics
import com.niki914.neomusic.mapper.toCirroLyrics
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface LyricsLoadState {
    data object Idle : LyricsLoadState
    data object Loading : LyricsLoadState
    data class Ready(val lyrics: Lyrics) : LyricsLoadState
    data object Empty : LyricsLoadState
    data class Error(val message: String) : LyricsLoadState
}

interface LyricsRepository {
    fun observe(song: Song): Flow<LyricsLoadState>

    suspend fun prefetch(song: Song)

    fun refresh(song: Song)

    fun registerDebugLyrics(songId: Long, lyrics: Lyrics)
}

class KmpLyricsRepository(
    private val lyricsGateway: LyricsGateway,
    private val resolveWithFallback: suspend (
        trackId: Long,
        baseDocument: LyricDocument,
        neteaseTranslation: String,
    ) -> LyricDocument = { _, baseDocument, _ -> baseDocument },
    private val credentialProvider: suspend () -> AuthCredential? = { null },
    private val cacheSize: Int = 32,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : LyricsRepository {
    private val mutex = Mutex()
    private val cache = object : LinkedHashMap<Long, Lyrics>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Long, Lyrics>?,
        ): Boolean {
            val evict = size > cacheSize
            if (evict && eldest != null) {
                states[eldest.key]?.let { evicted ->
                    if (evicted.subscriptionCount.value == 0) {
                        evicted.value = LyricsLoadState.Idle
                        states.remove(eldest.key, evicted)
                    }
                }
            }
            return evict
        }
    }
    private val debugLyrics = ConcurrentHashMap<Long, Lyrics>()
    private val states = ConcurrentHashMap<Long, MutableStateFlow<LyricsLoadState>>()

    private val loadLockGuard = Any()
    private val loadLocks = mutableMapOf<Long, LoadLockRef>()

    private class LoadLockRef(val mutex: Mutex) {
        var refs = 0
    }

    private fun acquireLoadLock(songId: Long): Mutex = synchronized(loadLockGuard) { // githooks:ignore monitor-lock
        val ref = loadLocks.getOrPut(songId) { LoadLockRef(Mutex()) }
        ref.refs++
        ref.mutex
    }

    private fun releaseLoadLock(songId: Long, mutex: Mutex) {
        synchronized(loadLockGuard) { // githooks:ignore monitor-lock
            val ref = loadLocks[songId]?.takeIf { it.mutex === mutex } ?: return
            if (--ref.refs <= 0) loadLocks.remove(songId)
        }
    }

    override fun observe(song: Song): Flow<LyricsLoadState> {
        val state = stateFor(song.id)
        debugLyrics[song.id]?.let { state.value = LyricsLoadState.Ready(it) }
        if (state.value == LyricsLoadState.Idle) {
            scope.launch { load(song, state) }
        }
        return state
    }

    override suspend fun prefetch(song: Song) {
        load(song, stateFor(song.id))
    }

    override fun refresh(song: Song) {
        scope.launch {
            mutex.withLock { cache.remove(song.id) }
            load(song, stateFor(song.id), force = true)
        }
    }

    override fun registerDebugLyrics(songId: Long, lyrics: Lyrics) {
        debugLyrics[songId] = lyrics
        stateFor(songId).value = LyricsLoadState.Ready(lyrics)
    }

    private fun stateFor(songId: Long): MutableStateFlow<LyricsLoadState> =
        states.getOrPut(songId) { MutableStateFlow(LyricsLoadState.Idle) }

    private suspend fun load(
        song: Song,
        state: MutableStateFlow<LyricsLoadState>,
        force: Boolean = false,
    ) {
        debugLyrics[song.id]?.let {
            state.value = LyricsLoadState.Ready(it)
            return
        }
        if (!force) {
            val cached = mutex.withLock { cache[song.id] }
            if (cached != null) {
                state.value = LyricsLoadState.Ready(cached)
                return
            }
        }
        val loadLock = acquireLoadLock(song.id)
        try {
            loadLock.withLock {
                if (!force) {
                    val cached = mutex.withLock { cache[song.id] }
                    if (cached != null) {
                        state.value = LyricsLoadState.Ready(cached)
                        return@withLock
                    }
                }
                state.value = LyricsLoadState.Loading
                try {
                    val raw = lyricsGateway.fetchRawLyrics(song.id, credentialProvider())
                    val base = LyricsDocumentParser.merge(raw.original, raw.translation)
                    val document = resolveWithFallback(song.id, base, raw.translation)
                    val lyrics = document.toCirroLyrics()
                    mutex.withLock { cache[song.id] = lyrics }
                    state.value = if (lyrics.lines.isEmpty()) {
                        LyricsLoadState.Empty
                    } else {
                        LyricsLoadState.Ready(lyrics)
                    }
                } catch (cancellation: CancellationException) {
                    if (state.value === LyricsLoadState.Loading) {
                        state.value = LyricsLoadState.Idle
                    }
                    throw cancellation
                } catch (failure: Exception) { // githooks:ignore bare-catch
                    state.value = LyricsLoadState.Error(failure.message ?: "歌词加载失败")
                }
            }
        } finally {
            releaseLoadLock(song.id, loadLock)
        }
    }
}
