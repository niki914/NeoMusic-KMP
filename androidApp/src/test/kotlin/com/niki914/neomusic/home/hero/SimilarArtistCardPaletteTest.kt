package com.niki914.neomusic.home.hero

import com.niki914.neomusic.playback.backdrop.linearToOklab
import com.niki914.neomusic.playback.backdrop.srgbToLinear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarArtistCardPaletteTest {

    private fun okLabLightnessOf(r: Float, g: Float, b: Float): Float =
        linearToOklab(srgbToLinear(r), srgbToLinear(g), srgbToLinear(b)).l

    private fun solid(argb: Int, width: Int = 64, height: Int = 64): IntArray =
        IntArray(width * height) { argb }

    @Test
    fun chromaticArtworkProducesDarkerTopThanBottom() {
        val palette = SimilarArtistCardPalette.extractFromArgb(solid(0xFFE04080.toInt()), 64, 64)
        val topL = okLabLightnessOf(palette.topColor.red, palette.topColor.green, palette.topColor.blue)
        val bottomL = okLabLightnessOf(palette.bottomColor.red, palette.bottomColor.green, palette.bottomColor.blue)
        assertTrue(topL < bottomL)
        assertTrue(bottomL <= 0.60f)
    }

    @Test
    fun grayscaleAndEmptyArtworkFallBackToNeutralGraphite() {
        assertEquals(
            SimilarArtistCardPalette.NeutralGraphite,
            SimilarArtistCardPalette.extractFromArgb(solid(0xFF808080.toInt()), 64, 64),
        )
        assertEquals(
            SimilarArtistCardPalette.NeutralGraphite,
            SimilarArtistCardPalette.extractFromArgb(solid(0xFFFFFFFF.toInt()), 64, 64),
        )
        assertEquals(
            SimilarArtistCardPalette.NeutralGraphite,
            SimilarArtistCardPalette.extractFromArgb(IntArray(0), 0, 0),
        )
    }
}
