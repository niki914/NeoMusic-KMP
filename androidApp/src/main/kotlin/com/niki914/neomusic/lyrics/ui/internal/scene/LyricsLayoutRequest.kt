package com.niki914.neomusic.lyrics.ui.internal.scene

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.niki914.neomusic.lyrics.core.model.SyncedLyrics
import com.niki914.neomusic.lyrics.ui.internal.preparation.LyricsLayoutCache
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import com.niki914.neomusic.lyrics.ui.preparation.prepareLyrics
import com.niki914.neomusic.lyrics.ui.profile.LyricsProfile

internal data class LyricsLayoutRequest(
    val lyrics: SyncedLyrics,
    val profiles: List<LyricsProfile>,
    val measurer: TextMeasurer,
    val normalStyle: TextStyle,
    val accompanimentStyle: TextStyle,
    val phoneticStyle: TextStyle,
    val width: Float,
    val density: Density,
    val direction: LayoutDirection,
) {

    fun prepare(): PreparedLyrics {
        val key =
            LyricsLayoutCache.Key(
                lyrics = lyrics,
                profiles = profiles,
                width = width,
                density = density.density,
                fontScale = density.fontScale,
                direction = direction,
                normalStyle = normalStyle,
                accompanimentStyle = accompanimentStyle,
                phoneticStyle = phoneticStyle,
            )
        LyricsLayoutCache.get(key)?.let {
            return it
        }
        val prepared =
            prepareLyrics(
                lyrics, profiles, measurer, normalStyle, accompanimentStyle, phoneticStyle,
                width, density.density, true, fontScale = density.fontScale,
            )
        LyricsLayoutCache.put(key, prepared)
        return prepared
    }
}
