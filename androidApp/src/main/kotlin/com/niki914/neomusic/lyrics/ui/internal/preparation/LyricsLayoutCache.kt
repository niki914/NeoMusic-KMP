// githooks:ignore-file monitor-lock
package com.niki914.neomusic.lyrics.ui.internal.preparation

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import com.niki914.neomusic.lyrics.core.model.SyncedLyrics
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import com.niki914.neomusic.lyrics.ui.profile.LyricsProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal object LyricsLayoutCache {

    private const val MaxEntries = 3

    private val entries =
        object : LinkedHashMap<Key, PreparedLyrics>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, PreparedLyrics>) =
                size > MaxEntries
        }

    private val inFlight = HashMap<Key, CompletableDeferred<PreparedLyrics>>()

    @Synchronized
    fun hasWarmEntry(songId: String): Boolean {
        val entry = entries.entries.firstOrNull { it.key.lyrics.id == songId } ?: return false
        return !entry.value.hasStaleFonts()
    }

    @Synchronized
    fun get(key: Key): PreparedLyrics? {
        val cached = entries[key] ?: return null
        if (cached.hasStaleFonts()) {
            entries.remove(key)
            return null
        }
        return cached
    }

    @Synchronized
    fun put(key: Key, value: PreparedLyrics) {
        entries[key] = value
    }

    suspend fun getOrCompute(
        key: Key,
        compute: suspend () -> PreparedLyrics,
    ): PreparedLyrics {
        while (true) {
            val cached: PreparedLyrics?
            val existing: CompletableDeferred<PreparedLyrics>?
            val mine: CompletableDeferred<PreparedLyrics>?
            synchronized(this) {
                val rawCached = entries[key]
                val evictedStale = if (rawCached != null && rawCached.hasStaleFonts()) {
                    entries.remove(key)
                    true
                } else false
                cached = if (evictedStale) null else rawCached
                if (cached != null) {
                    existing = null
                    mine = null
                } else {
                    val pending = inFlight[key]
                    if (pending != null && !pending.isCancelled) {
                        existing = pending
                        mine = null
                    } else {
                        existing = null
                        mine = CompletableDeferred()
                        inFlight[key] = mine
                    }
                }
            }
            if (cached != null) return cached
            if (existing != null) {
                try {
                    val joined = existing.await()
                    if (!joined.hasStaleFonts()) {
                        return joined
                    }
                } catch (e: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw e
                }
                continue
            }
            val deferred = mine!!
            try {
                val built = compute()
                synchronized(this) {
                    entries[key] = built
                    if (inFlight[key] === deferred) inFlight.remove(key)
                }
                deferred.complete(built)
                return built
            } catch (t: Throwable) { // githooks:ignore bare-catch
                synchronized(this) {
                    if (inFlight[key] === deferred) inFlight.remove(key)
                }
                deferred.completeExceptionally(t)
                throw t
            }
        }
    }

    internal data class Key(
        val lyrics: SyncedLyrics,
        val profiles: List<LyricsProfile>,
        val width: Float,
        val density: Float,
        val fontScale: Float,
        val direction: LayoutDirection,
        val normalStyle: TextStyle,
        val accompanimentStyle: TextStyle,
        val phoneticStyle: TextStyle,
    )
}
