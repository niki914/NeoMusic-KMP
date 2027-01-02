package com.niki914.neomusic.home.hero

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.niki914.neomusic.playback.backdrop.linearToOklab
import com.niki914.neomusic.playback.backdrop.srgbToLinear
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SimilarArtistCardPalette(val topColor: Color, val bottomColor: Color) {
    companion object {
        val NeutralGraphite: SimilarArtistCardPalette = SimilarArtistCardPalette(
            topColor = Color(0xFF262930),
            bottomColor = Color(0xFF4D5461),
        )

        fun extractFromArgb(pixels: IntArray, width: Int, height: Int): SimilarArtistCardPalette {
            val selected = selectHeroAccent(extractHeroCandidates(pixels, width, height)) ?: return NeutralGraphite
            val hsb = rgbToHsb(selected.r, selected.g, selected.b)
            if (hsb.saturation < 0.14) return NeutralGraphite

            val vividSat = hsb.saturation.coerceIn(0.68, 0.96)
            val bottomB = solveLegibleBottomBrightness(hsb.hue, vividSat, 0.59)
            val topB = max(0.20, bottomB * 0.46)
            val top = hsbToRgb(hsb.hue, vividSat, topB)
            val bottom = hsbToRgb(hsb.hue, vividSat, bottomB)
            return SimilarArtistCardPalette(
                topColor = Color(red = top[0].toFloat(), green = top[1].toFloat(), blue = top[2].toFloat()),
                bottomColor = Color(red = bottom[0].toFloat(), green = bottom[1].toFloat(), blue = bottom[2].toFloat()),
            )
        }

        private data class Hsb(val hue: Double, val saturation: Double, val brightness: Double)

        private fun rgbToHsb(r: Double, g: Double, b: Double): Hsb {
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val delta = maxC - minC
            val saturation = if (maxC > 1e-9) delta / maxC else 0.0
            val hue = when {
                delta <= 1e-9 -> 0.0
                maxC == r -> (((g - b) / delta) % 6.0).let { if (it < 0) it + 6.0 else it } / 6.0
                maxC == g -> ((b - r) / delta + 2.0) / 6.0
                else -> ((r - g) / delta + 4.0) / 6.0
            }
            return Hsb(hue, saturation.coerceIn(0.0, 1.0), maxC)
        }

        private fun hsbToRgb(hue: Double, saturation: Double, brightness: Double): DoubleArray {
            val h = ((hue % 1.0) + 1.0) % 1.0 * 6.0
            val c = brightness * saturation
            val x = c * (1.0 - abs(h % 2.0 - 1.0))
            val m = brightness - c
            val (r, g, b) = when {
                h < 1.0 -> Triple(c, x, 0.0)
                h < 2.0 -> Triple(x, c, 0.0)
                h < 3.0 -> Triple(0.0, c, x)
                h < 4.0 -> Triple(0.0, x, c)
                h < 5.0 -> Triple(x, 0.0, c)
                else -> Triple(c, 0.0, x)
            }
            return doubleArrayOf(
                (r + m).coerceIn(0.0, 1.0),
                (g + m).coerceIn(0.0, 1.0),
                (b + m).coerceIn(0.0, 1.0),
            )
        }

        private fun solveLegibleBottomBrightness(hue: Double, saturation: Double, maxOKLabL: Double): Double {
            val maxB = 0.94
            if (okLabLightness(hue, saturation, maxB) <= maxOKLabL) return maxB
            var low = 0.42
            var high = maxB
            repeat(12) {
                val mid = (low + high) * 0.5
                if (okLabLightness(hue, saturation, mid) <= maxOKLabL) {
                    low = mid
                } else {
                    high = mid
                }
            }
            return low
        }

        private fun okLabLightness(hue: Double, saturation: Double, brightness: Double): Double {
            val rgb = hsbToRgb(hue, saturation, brightness)
            return linearToOklab(
                srgbToLinear(rgb[0].toFloat()),
                srgbToLinear(rgb[1].toFloat()),
                srgbToLinear(rgb[2].toFloat()),
            ).l.toDouble()
        }
    }
}

object SimilarArtistCardPaletteCache {
    private val cache = HeroLruCache<SimilarArtistCardPalette>(64)

    fun cached(url: String): SimilarArtistCardPalette? = cache.get(url)

    suspend fun resolve(context: Context, url: String): SimilarArtistCardPalette? {
        cache.get(url)?.let { return it }
        val image = fetchHeroPixels(context, url) ?: return null
        val palette = withContext(Dispatchers.Default) {
            SimilarArtistCardPalette.extractFromArgb(image.pixels, image.width, image.height)
        }
        cache.put(url, palette)
        return palette
    }
}
