// githooks:ignore-file monitor-lock
package com.niki914.neomusic.lyrics.ui.internal.preparation

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import com.niki914.neomusic.lyrics.core.model.SyncedLyrics
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import com.niki914.neomusic.lyrics.ui.profile.LyricsProfile

internal object LyricsLayoutCache {

    private const val MaxEntries = 3

    private val entries =
        object : LinkedHashMap<Key, PreparedLyrics>(8, 0.75f,  true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, PreparedLyrics>) =
                size > MaxEntries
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
