package com.niki914.neomusic.playback.backdrop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingBackdropPaletteTest {

    private fun solid(argb: Int, width: Int = 64, height: Int = 64): IntArray =
        IntArray(width * height) { argb }

    private fun lightnessOf(swatch: NowPlayingBackdropPalette.Swatch): Float =
        linearToOklab(
            srgbToLinear(swatch.red),
            srgbToLinear(swatch.green),
            srgbToLinear(swatch.blue),
        ).l

    @Test
    fun okLabRoundTripIsAccurate() {
        val samples = listOf(
            Triple(1f, 0f, 0f),
            Triple(0f, 0.6f, 0.2f),
            Triple(0.2f, 0.5f, 0.9f),
            Triple(0.9f, 0.9f, 0.85f),
            Triple(0.05f, 0.05f, 0.05f),
        )
        for ((r, g, b) in samples) {
            val lab = linearToOklab(srgbToLinear(r), srgbToLinear(g), srgbToLinear(b))
            val linear = oklabToLinear(lab.l, lab.a, lab.b)
            assertEquals(r, linearToSrgb(linear.r), 0.01f)
            assertEquals(g, linearToSrgb(linear.g), 0.01f)
            assertEquals(b, linearToSrgb(linear.b), 0.01f)
        }
    }

    @Test
    fun brightWhiteClampsAtMaxAllowedL() {
        val palette = NowPlayingBackdropPalette.extractFromArgb(solid(0xFFFFFFFF.toInt()), 64, 64)
        assertEquals(0.480f, palette.maxAllowedL, 0.001f)
        val frame = palette.frame()
        assertEquals(
            NowPlayingBackdropPalette.meshWidth * NowPlayingBackdropPalette.meshHeight,
            frame.size,
        )
        for (swatch in frame) {
            assertTrue(lightnessOf(swatch) <= palette.maxAllowedL + 0.01f)
        }
    }

    @Test
    fun darkArtworkRespectsLightnessFloor() {
        val palette = NowPlayingBackdropPalette.extractFromArgb(solid(0xFF000000.toInt()), 64, 64)
        for (swatch in palette.frame()) {
            assertTrue(lightnessOf(swatch) >= 0.14f - 0.005f)
        }
    }

    @Test
    fun bottomRowsAreDarkerThanTopRows() {
        val palette = NowPlayingBackdropPalette(
            swatches = NowPlayingBackdropPalette.fallback.swatches,
            seed = 0uL,
            sources = listOf(
                NowPlayingBackdropPalette.Source(
                    l = 0.40f, a = 0.05f, b = -0.03f, weight = 1f, isAccent = false,
                ),
            ),
            maxAllowedL = 0.60f,
        )
        val frame = palette.frame()
        val width = NowPlayingBackdropPalette.meshWidth
        val topAvg = frame.subList(0, width).map { lightnessOf(it) }.average().toFloat()
        val bottomStart = frame.lastIndex - width + 1
        val bottomAvg = frame.subList(bottomStart, frame.size).map { lightnessOf(it) }.average().toFloat()
        assertTrue("top=$topAvg bottom=$bottomAvg", bottomAvg < topAvg)
    }

    @Test
    fun solidAndGradientInputsAreDeterministicAndFinite() {
        val gradient = IntArray(64 * 64) { index ->
            val x = index % 64
            val y = index / 64
            val r = (x * 255 / 63) shl 16
            val g = (y * 255 / 63) shl 8
            (0xFF shl 24) or r or g or 0x80
        }
        val first = NowPlayingBackdropPalette.extractFromArgb(gradient, 64, 64)
        val second = NowPlayingBackdropPalette.extractFromArgb(gradient, 64, 64)
        assertEquals(first.seed, second.seed)
        assertEquals(first.frame(), second.frame())
        for (swatch in first.frame(lyricsMix = 1f)) {
            assertTrue(swatch.red.isFinite() && swatch.red in 0f..1f)
            assertTrue(swatch.green.isFinite() && swatch.green in 0f..1f)
            assertTrue(swatch.blue.isFinite() && swatch.blue in 0f..1f)
        }

        val solidRed = NowPlayingBackdropPalette.extractFromArgb(solid(0xFFFF0000.toInt()), 64, 64)
        for (swatch in solidRed.frame()) {
            assertTrue(swatch.red.isFinite())
            assertTrue(swatch.green.isFinite())
            assertTrue(swatch.blue.isFinite())
        }
    }

    @Test
    fun frameEvolvesOverTime() {
        val palette = NowPlayingBackdropPalette.extractFromArgb(solid(0xFFFF0000.toInt()), 64, 64)
        val at0 = palette.frame(elapsed = 0f)
        val at5 = palette.frame(elapsed = 5f)
        assertEquals(at0.size, at5.size)
        var maxDelta = 0f
        for (index in at0.indices) {
            for (swatch in listOf(at0[index], at5[index])) {
                assertTrue(swatch.red.isFinite() && swatch.red in 0f..1f)
                assertTrue(swatch.green.isFinite() && swatch.green in 0f..1f)
                assertTrue(swatch.blue.isFinite() && swatch.blue in 0f..1f)
            }
            maxDelta = maxOf(
                maxDelta,
                kotlin.math.abs(at0[index].red - at5[index].red),
                kotlin.math.abs(at0[index].green - at5[index].green),
                kotlin.math.abs(at0[index].blue - at5[index].blue),
            )
        }
        assertTrue("frame should evolve between elapsed=0 and elapsed=5, maxDelta=$maxDelta", maxDelta > 0.01f)
    }

    @Test
    fun emptyAndUndersizedInputsFallBack() {
        assertEquals(
            NowPlayingBackdropPalette.fallback.swatches,
            NowPlayingBackdropPalette.extractFromArgb(intArrayOf(), 0, 0).swatches,
        )
        assertEquals(
            NowPlayingBackdropPalette.fallback.swatches,
            NowPlayingBackdropPalette.extractFromArgb(solid(0xFF112233.toInt(), 2, 2), 2, 2).swatches,
        )
        assertEquals(
            NowPlayingBackdropPalette.fallback.swatches,
            NowPlayingBackdropPalette.extractFromArgb(intArrayOf(0xFF112233.toInt()), 64, 64).swatches,
        )
    }
}
