package com.niki914.neomusic.lyrics.ui

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.niki914.neomusic.R

enum class LyricsTypeface(val displayName: String) {
    System("系统默认"),
    Inter("Inter"),
}

val LyricsFontFamily: FontFamily =
    FontFamily(
        Font(R.font.inter_light, FontWeight.Light),
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_bold, FontWeight.Bold),
    )

internal val LyricsTypeface.fontFamily: FontFamily
    get() = when (this) {
        LyricsTypeface.Inter -> LyricsFontFamily
        LyricsTypeface.System -> FontFamily.Default
    }
