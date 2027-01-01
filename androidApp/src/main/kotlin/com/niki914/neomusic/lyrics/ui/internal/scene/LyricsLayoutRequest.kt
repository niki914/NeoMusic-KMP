package com.niki914.neomusic.lyrics.ui.internal.scene

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.niki914.neomusic.lyrics.core.model.SyncedLyrics
import com.niki914.neomusic.lyrics.ui.internal.preparation.LyricsLayoutCache
import com.niki914.neomusic.lyrics.ui.internal.preparation.prepareLyricsParallelInternal
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import com.niki914.neomusic.lyrics.ui.preparation.prepareLyrics
import com.niki914.neomusic.lyrics.ui.profile.LyricsProfile

private const val WorkerTextMeasurerCacheSize = 64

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
    val fontFamilyResolver: FontFamily.Resolver? = null,
    val localeList: LocaleList? = null,
) {

    private fun cacheKey(): LyricsLayoutCache.Key =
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

    fun prepare(): PreparedLyrics {
        val key = cacheKey()
        LyricsLayoutCache.get(key)?.let { return it }
        val prepared =
            prepareLyrics(
                lyrics, profiles, measurer, normalStyle, accompanimentStyle, phoneticStyle,
                width, density.density, true, fontScale = density.fontScale,
            )
        LyricsLayoutCache.put(key, prepared)
        return prepared
    }

    suspend fun prepareAsync(): PreparedLyrics {
        val key = cacheKey()
        val resolver = fontFamilyResolver
        val locales = localeList
        val workerMeasurerFactory: () -> TextMeasurer =
            if (resolver != null && locales != null) {
                { TextMeasurer(resolver, locales, density, direction, WorkerTextMeasurerCacheSize) }
            } else {
                { measurer }
            }
        return LyricsLayoutCache.getOrCompute(key) {
            prepareLyricsParallelInternal(
                lyrics, profiles, measurer, normalStyle, accompanimentStyle, phoneticStyle,
                width, density.density, true, fontScale = density.fontScale,
                workerMeasurerFactory = workerMeasurerFactory,
            )
        }
    }
}
