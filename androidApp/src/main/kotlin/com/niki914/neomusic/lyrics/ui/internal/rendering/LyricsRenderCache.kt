// githooks:ignore-file monitor-lock
package com.niki914.neomusic.lyrics.ui.internal.rendering

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics

internal class LyricsRenderCache {

    private var key: Key? = null
    private var resources: LyricsRenderResources? = null

    @Synchronized
    fun get(key: Key): LyricsRenderResources? = resources?.takeIf { key == this.key }

    @Synchronized
    fun put(key: Key, value: LyricsRenderResources) {
        this.key = key
        this.resources = value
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
