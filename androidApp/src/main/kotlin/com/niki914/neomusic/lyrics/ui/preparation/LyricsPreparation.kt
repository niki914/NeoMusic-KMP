package com.niki914.neomusic.lyrics.ui.preparation

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import com.niki914.neomusic.lyrics.core.model.SyncedLyrics
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeLine
import com.niki914.neomusic.lyrics.ui.internal.preparation.prepareLyricsInternal
import com.niki914.neomusic.lyrics.ui.internal.preparation.prepareLyricsLineInternal
import com.niki914.neomusic.lyrics.ui.profile.LyricsProfile

fun prepareLyrics(
    lyrics: SyncedLyrics,
    profiles: List<LyricsProfile>,
    measurer: TextMeasurer,
    normalStyle: TextStyle,
    accompanimentStyle: TextStyle,
    phoneticStyle: TextStyle,
    width: Float,
    density: Float,
    showPhonetic: Boolean,
    fontScale: Float = 1f,
): PreparedLyrics =
    prepareLyricsInternal(
        lyrics,
        profiles,
        measurer,
        normalStyle,
        accompanimentStyle,
        phoneticStyle,
        width,
        density,
        showPhonetic,
        fontScale,
    )

fun prepareLyricsLine(
    line: KaraokeLine,
    profiles: List<LyricsProfile>,
    measurer: TextMeasurer,
    normalStyle: TextStyle,
    accompanimentStyle: TextStyle,
    phoneticStyle: TextStyle,
    width: Float,
    density: Float,
    showPhonetic: Boolean,
    animate: Boolean = true,
    fontScale: Float = 1f,
): PreparedLine =
    prepareLyricsLineInternal(
        line,
        profiles,
        measurer,
        normalStyle,
        accompanimentStyle,
        phoneticStyle,
        width,
        density,
        showPhonetic,
        animate,
        fontScale,
    )
