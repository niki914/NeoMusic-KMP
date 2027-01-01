package com.niki914.neomusic.lyrics.ui.composable.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.nevoit.material.theme.local.LocalTextStyle

internal const val LyricsTextMeasurerCacheSize = 256

internal data class LyricsDefaultStyles(
    val normal: TextStyle,
    val accompaniment: TextStyle,
    val phonetic: TextStyle,
)

internal fun defaultNormalLyricsTextStyle(
    base: TextStyle,
    fontFamily: FontFamily,
    fontScale: Float = 1f,
): TextStyle =
    base.copy(
        fontFamily = fontFamily,
        fontSize = 28.sp * fontScale,
        lineHeight = 38.sp * fontScale,
        fontWeight = FontWeight.W800,
        textMotion = TextMotion.Animated,
    )

internal fun defaultAccompanimentLyricsTextStyle(
    base: TextStyle,
    fontFamily: FontFamily,
    fontScale: Float = 1f,
): TextStyle =
    base.copy(
        fontFamily = fontFamily,
        fontSize = 18.sp * fontScale,
        lineHeight = TextUnit.Unspecified,
        fontWeight = FontWeight.W800,
        textMotion = TextMotion.Animated,
    )

internal fun defaultPhoneticLyricsTextStyle(
    normalLineTextStyle: TextStyle,
    fontScale: Float = 1f,
): TextStyle =
    normalLineTextStyle.copy(
        fontSize = 15.sp * fontScale,
        lineHeight = TextUnit.Unspecified,
        fontWeight = FontWeight.Normal,
    )

@Composable
internal fun rememberDefaultLyricsStyles(
    fontFamily: FontFamily = FontFamily.Default,
    fontScale: Float = 1f,
): LyricsDefaultStyles {
    val base = LocalTextStyle.current
    val normal = defaultNormalLyricsTextStyle(base, fontFamily, fontScale)
    return LyricsDefaultStyles(
        normal = normal,
        accompaniment = defaultAccompanimentLyricsTextStyle(base, fontFamily, fontScale),
        phonetic = defaultPhoneticLyricsTextStyle(normal, fontScale),
    )
}
