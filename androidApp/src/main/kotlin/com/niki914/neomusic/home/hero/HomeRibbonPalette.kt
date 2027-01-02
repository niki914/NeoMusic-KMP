package com.niki914.neomusic.home.hero

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.playback.backdrop.linearToOklab
import com.niki914.neomusic.playback.backdrop.linearToSrgb
import com.niki914.neomusic.playback.backdrop.oklabToLinear
import com.niki914.neomusic.playback.backdrop.srgbToLinear
import java.util.LinkedHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class HomeRibbonPalette(
    val color0: Color,
    val color1: Color,
    val color2: Color,
    val color3: Color,
    val veil: Color,
) {
    SAKURA_PINK(Color(0xFFFF4D8D), Color(0xFFFFACC6), Color(0xFFEB1062), Color(0xFFFFD4E2), Color(0xFFFA8BB0)),
    CRIMSON_ROSE(Color(0xFFFF3D52), Color(0xFFFFA3AD), Color(0xFFDF122B), Color(0xFFFFD1D6), Color(0xFFF77987)),
    CORAL_ORANGE(Color(0xFFFF6E38), Color(0xFFFFBA9B), Color(0xFFEB3F0A), Color(0xFFFFDFCF), Color(0xFFFA956C)),
    AMBER_GOLD(Color(0xFFF5A623), Color(0xFFFFD580), Color(0xFFD47208), Color(0xFFFFEBBC), Color(0xFFF5BD56)),
    FOREST_GREEN(Color(0xFF26CA7C), Color(0xFF96F0C4), Color(0xFF0DA05B), Color(0xFFCEFBE4), Color(0xFF62DF9F)),
    LAKE_TEAL(Color(0xFF1DC8CE), Color(0xFF93EDF0), Color(0xFF08959E), Color(0xFFCCF8FA), Color(0xFF5EDCE0)),
    SKY_BLUE(Color(0xFF3AA0FF), Color(0xFFA6D6FF), Color(0xFF126EEB), Color(0xFFD6ECFF), Color(0xFF74BCFF)),
    DEEP_INDIGO(Color(0xFF4B6BFF), Color(0xFFA8B8FF), Color(0xFF263FD9), Color(0xFFD6DEFF), Color(0xFF7E95FF)),
    IRIS_PURPLE(Color(0xFF8B57FF), Color(0xFFC8B3FF), Color(0xFF5B1FF5), Color(0xFFE4DAFF), Color(0xFFAA8BFF)),
    PLUM_MAGENTA(Color(0xFFEC4CE0), Color(0xFFF8ACF3), Color(0xFFB818AD), Color(0xFFFCD7FA), Color(0xFFF282EA)),
    GRAPHITE_SILVER(Color(0xFF788091), Color(0xFFB4BCCB), Color(0xFF4C5362), Color(0xFFDCE1EB), Color(0xFF969EAE));

    companion object {
        val chromaticPalettes: List<HomeRibbonPalette> = listOf(
            SAKURA_PINK, CRIMSON_ROSE, CORAL_ORANGE, AMBER_GOLD, FOREST_GREEN,
            LAKE_TEAL, SKY_BLUE, DEEP_INDIGO, IRIS_PURPLE, PLUM_MAGENTA,
        )

        fun defaultPalette(action: HomeQuickAction): HomeRibbonPalette = when (action) {
            HomeQuickAction.DAILY_SONGS -> SAKURA_PINK
            HomeQuickAction.STYLE_DAILY_SONGS, HomeQuickAction.HOT_SONGS -> IRIS_PURPLE
            else -> GRAPHITE_SILVER
        }

        fun matchRgb(r: Double, g: Double, b: Double): HomeRibbonPalette {
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val saturation = if (maxC > 1e-4) (maxC - minC) / maxC else 0.0
            if (saturation < 0.16 || maxC < 0.12) return GRAPHITE_SILVER

            val sample = okLabPolar(r, g, b)
            var best = SAKURA_PINK
            var bestScore = Double.MAX_VALUE
            for (palette in chromaticPalettes) {
                val target = okLabPolar(
                    palette.color0.red.toDouble(),
                    palette.color0.green.toDouble(),
                    palette.color0.blue.toDouble(),
                )
                var hueDiff = abs(sample.hue - target.hue)
                if (hueDiff > PI) hueDiff = 2 * PI - hueDiff
                val score = hueDiff * 2.2 + abs(sample.lightness - target.lightness) * 0.55
                if (score < bestScore) {
                    bestScore = score
                    best = palette
                }
            }
            return best
        }

        fun matchFromArgb(pixels: IntArray, width: Int, height: Int): HomeRibbonPalette {
            val selected = selectHeroAccent(extractHeroCandidates(pixels, width, height)) ?: return GRAPHITE_SILVER
            return matchRgb(selected.r, selected.g, selected.b)
        }

        private data class Polar(val lightness: Double, val chroma: Double, val hue: Double)

        private fun okLabPolar(r: Double, g: Double, b: Double): Polar {
            val lab = linearToOklab(
                srgbToLinear(r.toFloat().coerceIn(0f, 1f)),
                srgbToLinear(g.toFloat().coerceIn(0f, 1f)),
                srgbToLinear(b.toFloat().coerceIn(0f, 1f)),
            )
            return Polar(lab.l.toDouble(), hypot(lab.a.toDouble(), lab.b.toDouble()), atan2(lab.b.toDouble(), lab.a.toDouble()))
        }
    }
}

internal data class HomeMeshStops(val color0: Color, val color1: Color, val color2: Color, val color3: Color, val veil: Color)

internal val HomeRibbonPalette.meshStops: HomeMeshStops
    get() = HomeMeshStops(color0, color1, color2, color3, veil)

internal data class HeroColorCandidate(val r: Double, val g: Double, val b: Double, val weight: Double) {
    val chroma: Double get() = max(r, max(g, b)) - min(r, min(g, b))
}

internal fun selectHeroAccent(candidates: List<HeroColorCandidate>): HeroColorCandidate? {
    val accents = candidates.filter { it.weight >= 0.04 && it.chroma >= 0.10 }
    return accents.maxByOrNull { it.weight * it.chroma } ?: candidates.maxByOrNull { it.weight }
}

// WHY: deterministic farthest-point k-means in OKLab over a 32x32 averaged grid; iOS uses CIFilter.kMeans(count=8, passes=10) in RGB, this keeps the same accent-selection contract without CoreImage
internal fun extractHeroCandidates(pixels: IntArray, width: Int, height: Int): List<HeroColorCandidate> {
    if (width <= 0 || height <= 0 || pixels.size < width.toLong() * height) return emptyList()
    val gridW = min(32, width)
    val gridH = min(32, height)
    val samples = ArrayList<DoubleArray>(gridW * gridH)
    for (gy in 0 until gridH) {
        val y0 = gy * height / gridH
        val y1 = max(y0 + 1, (gy + 1) * height / gridH)
        for (gx in 0 until gridW) {
            val x0 = gx * width / gridW
            val x1 = max(x0 + 1, (gx + 1) * width / gridW)
            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var count = 0.0
            for (y in y0 until y1) {
                val row = y * width
                for (x in x0 until x1) {
                    val px = pixels[row + x]
                    sumR += ((px shr 16) and 0xff) / 255.0
                    sumG += ((px shr 8) and 0xff) / 255.0
                    sumB += (px and 0xff) / 255.0
                    count += 1.0
                }
            }
            val inv = 1.0 / max(count, 1.0)
            val lab = linearToOklab(
                srgbToLinear((sumR * inv).toFloat()),
                srgbToLinear((sumG * inv).toFloat()),
                srgbToLinear((sumB * inv).toFloat()),
            )
            samples += doubleArrayOf(lab.l.toDouble(), lab.a.toDouble(), lab.b.toDouble())
        }
    }
    if (samples.isEmpty()) return emptyList()

    fun distSq(a: DoubleArray, b: DoubleArray): Double {
        val dl = a[0] - b[0]
        val da = a[1] - b[1]
        val db = a[2] - b[2]
        return dl * dl + da * da + db * db
    }

    val mean = DoubleArray(3)
    for (s in samples) for (c in 0..2) mean[c] += s[c]
    for (c in 0..2) mean[c] /= samples.size
    val centers = mutableListOf(mean.copyOf())
    while (centers.size < 8) {
        var bestSample: DoubleArray? = null
        var bestDist = 0.0
        for (s in samples) {
            var minDist = Double.MAX_VALUE
            for (center in centers) minDist = min(minDist, distSq(s, center))
            if (minDist > bestDist) {
                bestDist = minDist
                bestSample = s
            }
        }
        if (bestSample == null || bestDist < 1e-12) break
        centers += bestSample.copyOf()
    }

    val weights = DoubleArray(centers.size)
    repeat(10) {
        val sums = Array(centers.size) { DoubleArray(3) }
        val counts = DoubleArray(centers.size)
        weights.fill(0.0)
        for (s in samples) {
            var bestIndex = 0
            var bestDist = Double.MAX_VALUE
            for ((index, center) in centers.withIndex()) {
                val d = distSq(s, center)
                if (d < bestDist) {
                    bestDist = d
                    bestIndex = index
                }
            }
            counts[bestIndex] += 1.0
            for (c in 0..2) sums[bestIndex][c] += s[c]
        }
        for (i in centers.indices) {
            if (counts[i] > 0.0) {
                for (c in 0..2) centers[i][c] = sums[i][c] / counts[i]
                weights[i] = counts[i] / samples.size
            }
        }
    }

    return centers.mapIndexedNotNull { i, center ->
        if (weights[i] <= 0.0) {
            null
        } else {
            val linear = oklabToLinear(center[0].toFloat(), center[1].toFloat(), center[2].toFloat())
            HeroColorCandidate(
                linearToSrgb(linear.r).coerceIn(0f, 1f).toDouble(),
                linearToSrgb(linear.g).coerceIn(0f, 1f).toDouble(),
                linearToSrgb(linear.b).coerceIn(0f, 1f).toDouble(),
                weights[i],
            )
        }
    }
}

internal data class HeroPixelImage(val pixels: IntArray, val width: Int, val height: Int)

internal suspend fun fetchHeroPixels(context: Context, url: String): HeroPixelImage? {
    if (url.isEmpty()) return null
    return try {
        val result = context.imageLoader.execute(
            ImageRequest.Builder(context)
                .data(url)
                .size(Size(64, 64))
                .allowHardware(false)
                .build(),
        )
        val image = (result as? SuccessResult)?.image ?: return null
        withContext(Dispatchers.Default) {
            val bitmap = image.toBitmap(image.width, image.height)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            HeroPixelImage(pixels, bitmap.width, bitmap.height)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) { // githooks:ignore bare-catch
        null
    }
}

internal class HeroLruCache<V>(private val limit: Int) {
    private val lock = ReentrantLock()
    private val entries = object : LinkedHashMap<String, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>): Boolean = size > limit
    }

    fun get(key: String): V? = lock.withLock { entries[key] }

    fun put(key: String, value: V) {
        lock.withLock { entries[key] = value }
    }
}

object HomeRibbonPaletteCache {
    private val cache = HeroLruCache<HomeRibbonPalette>(128)

    fun cached(url: String): HomeRibbonPalette? = cache.get(url)

    suspend fun resolve(context: Context, url: String): HomeRibbonPalette? {
        cache.get(url)?.let { return it }
        val image = fetchHeroPixels(context, url) ?: return null
        val palette = withContext(Dispatchers.Default) {
            HomeRibbonPalette.matchFromArgb(image.pixels, image.width, image.height)
        }
        cache.put(url, palette)
        return palette
    }
}
