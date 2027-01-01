package com.niki914.neomusic.lyrics.ui.internal.rendering

import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import com.niki914.neomusic.lyrics.ui.internal.effects.LyricsTextEffects

internal class RowPaints(color: Color, density: Float = 1f) {
    val wordGlowEffect = BlurEffect(
        LyricsTextEffects.GlowRadiusPoints * density,
        LyricsTextEffects.GlowRadiusPoints * density, TileMode.Decal,
    )
    val blurEffects =
        Array<RenderEffect?>(65) {
            if (it == 0) null else BlurEffect(10f * it / 64f, 10f * it / 64f, TileMode.Decal)
        }
    val phoneticColor = color.copy(alpha = color.alpha * 0.4f)
    val debugStroke = Stroke(1f)
}
