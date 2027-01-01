// githooks:ignore-file monitor-lock
package com.niki914.neomusic.lyrics.ui.internal.rendering

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics

internal class LyricsRenderCache {

    private companion object {
        const val MaxEntries = 3
    }

    private val entries =
        object : LinkedHashMap<Key, LyricsRenderResources>(8, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Key, LyricsRenderResources>,
            ) = size > MaxEntries
        }

    @Synchronized
    fun get(key: Key): LyricsRenderResources? = entries[key]

    @Synchronized
    fun getOrCreate(key: Key, create: () -> LyricsRenderResources): LyricsRenderResources =
        entries.getOrPut(key, create)

    @Synchronized
    fun put(key: Key, value: LyricsRenderResources) {
        entries[key] = value
    }

    internal class Key(
        val prepared: PreparedLyrics,
        val color: Color,
        val density: Density,
        val direction: LayoutDirection,
    ) {
        override fun equals(other: Any?): Boolean =
            other is Key &&
                prepared === other.prepared &&
                color == other.color &&
                density == other.density &&
                direction == other.direction

        override fun hashCode(): Int {
            var result = System.identityHashCode(prepared)
            result = 31 * result + color.hashCode()
            result = 31 * result + density.hashCode()
            result = 31 * result + direction.hashCode()
            return result
        }
    }
}

internal val LocalLyricsRenderCache = staticCompositionLocalOf<LyricsRenderCache?> { null }
