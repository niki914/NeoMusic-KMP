// githooks:ignore-file file-token-limit
package com.niki914.neomusic.playback.backdrop

import kotlin.math.cos
import kotlin.math.cbrt
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

internal data class Oklab(val l: Float, val a: Float, val b: Float)

internal data class LinearRgb(val r: Float, val g: Float, val b: Float)

// WHY: 1:1 port of FrontAM ArtworkColorSpace (sRGB <-> linear <-> OKLab), kept Android-free so JVM unit tests exercise it directly
internal fun srgbToLinear(value: Float): Float =
    if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)

internal fun linearToSrgb(value: Float): Float {
    val clamped = value.coerceIn(0f, 1f)
    return if (clamped <= 0.0031308f) clamped * 12.92f else 1.055f * clamped.pow(1.0f / 2.4f) - 0.055f
}

internal fun linearToOklab(r: Float, g: Float, b: Float): Oklab {
    val l = cbrt(max(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b, 0f))
    val m = cbrt(max(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b, 0f))
    val s = cbrt(max(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b, 0f))
    return Oklab(
        l = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s,
        a = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s,
        b = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s,
    )
}

internal fun oklabToLinear(l: Float, a: Float, b: Float): LinearRgb {
    val lRoot = l + 0.3963377774f * a + 0.2158037573f * b
    val mRoot = l - 0.1055613458f * a - 0.0638541728f * b
    val sRoot = l - 0.0894841775f * a - 1.2914855480f * b
    val l3 = lRoot * lRoot * lRoot
    val m3 = mRoot * mRoot * mRoot
    val s3 = sRoot * sRoot * sRoot
    return LinearRgb(
        r = 4.0767416621f * l3 - 3.3077115913f * m3 + 0.2309699292f * s3,
        g = -1.2684380046f * l3 + 2.6097574011f * m3 - 0.3413193965f * s3,
        b = -0.0041960863f * l3 - 0.7034186147f * m3 + 1.7076147010f * s3,
    )
}

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

class NowPlayingBackdropPalette internal constructor(
    val swatches: List<Swatch>,
    val seed: ULong,
    internal val sources: List<Source> = emptyList(),
    val maxAllowedL: Float = 0.56f,
) {
    class Swatch(red: Float, green: Float, blue: Float) {
        val red: Float = red.coerceIn(0f, 1f)
        val green: Float = green.coerceIn(0f, 1f)
        val blue: Float = blue.coerceIn(0f, 1f)

        override fun equals(other: Any?): Boolean =
            other is Swatch && red == other.red && green == other.green && blue == other.blue

        override fun hashCode(): Int = listOf(red, green, blue).hashCode()
    }

    internal data class Source(
        val l: Float,
        val a: Float,
        val b: Float,
        val weight: Float,
        val isAccent: Boolean,
    )

    private data class ColorCluster(
        var l: Float,
        var a: Float,
        var b: Float,
        var weight: Float,
        var isAccent: Boolean = false,
    )

    fun frame(elapsed: Float = 0f, lyricsMix: Float = 0f): List<Swatch> {
        val first = sources.firstOrNull()
            ?: return points.map { p ->
                swatches[(p.second * 2f).roundToInt().coerceIn(0, 2) * 3 +
                    (p.first * 2f).roundToInt().coerceIn(0, 2)]
            }
        val mix = lyricsMix.coerceIn(0f, 1f)
        val phase = (seed and 0xffffuL).toFloat() * (2f * PI / 65536f)
        val phase2 = ((seed shr 16) and 0xffffuL).toFloat() * (2f * PI / 65536f)
        val dirSign = if (((seed shr 32) and 1uL) == 0uL) 1f else -1f
        val t = elapsed

        // WHY: slowly rotating frame from the Swift original; the Android backdrop pins elapsed=0 so the field stays calm/static
        val a = phase + dirSign * t * 0.050f
        val b = a + PI / 2f + 0.24f * sin(t * 0.064f + phase2)
        val axisX = cos(a)
        val axisY = sin(a)
        val bendX = cos(b)
        val bendY = sin(b)
        val travelA = t * 0.102f
        val travelB = t * 0.079f
        val contrast = 1.25f + (2.40f - 1.25f) * mix

        val mainDirs = listOf(
            1.0f to 0.0f,
            -0.5f to 0.8660254f,
            -0.5f to -0.8660254f,
        )
        val nonAccentCount = sources.count { !it.isAccent }

        return points.map { point ->
            val px = (point.first - 0.5f) * 1.85f
            val py = (point.second - 0.5f) * 2.90f
            val u = px * axisX + py * axisY + travelA
            val v = px * bendX + py * bendY - travelB
            val wave = sin(1.55f * u + 0.52f * sin(1.42f * v))
            val second = cos(1.48f * v - 0.50f * sin(1.35f * u))

            var totalW = 0f
            var labL = 0f
            var labA = 0f
            var labB = 0f
            var mainIndex = 0
            var accentSource: Source? = null

            for (source in sources) {
                if (source.isAccent) {
                    accentSource = source
                    continue
                }
                val dir = mainDirs[min(mainIndex, 2)]
                mainIndex += 1
                val projection = if (nonAccentCount == 2 && mainIndex == 2) {
                    -wave
                } else {
                    wave * dir.first + second * dir.second
                }
                val w = source.weight * exp(contrast * projection)
                labL += source.l * w
                labA += source.a * w
                labB += source.b * w
                totalW += w
            }

            if (totalW > 1e-6f) {
                labL /= totalW
                labA /= totalW
                labB /= totalW
            } else {
                labL = first.l
                labA = first.a
                labB = first.b
            }

            accentSource?.let { accent ->
                val lobe = 0.58f * sin(1.05f * u - 0.85f * v + phase2) +
                    0.42f * cos(1.15f * v + 0.65f * u - phase)
                val pocket = smoothstep(0.46f, 0.93f, lobe) *
                    min(accent.weight * 8.5f, 0.38f) * (0.72f + 0.28f * mix)
                if (pocket > 0.001f) {
                    labL = labL * (1f - pocket) + accent.l * pocket
                    labA = labA * (1f - pocket) + accent.a * pocket
                    labB = labB * (1f - pocket) + accent.b * pocket
                }
            }

            val bottomRamp = smoothstep(0.44f, 1f, point.second)
            val topSoften = 1f - 0.03f * (1f - smoothstep(0f, 0.22f, point.second))
            val lShade = topSoften * (1f - 0.26f * bottomRamp) + 0.012f * second
            val cShade = 1f - 0.24f * bottomRamp
            val finalL = (labL * lShade).coerceIn(0.14f, maxAllowedL)
            val rgb = oklabToGamutSrgb(finalL, labA * cShade, labB * cShade)
            Swatch(rgb.r, rgb.g, rgb.b)
        }
    }

    companion object {
        const val columns = 3
        const val rows = 3
        const val meshWidth = 7
        const val meshHeight = 11

        val points: List<Pair<Float, Float>> = (0 until meshWidth * meshHeight).map {
            (it % meshWidth).toFloat() / (meshWidth - 1) to (it / meshWidth).toFloat() / (meshHeight - 1)
        }

        val fallback: NowPlayingBackdropPalette = NowPlayingBackdropPalette(
            swatches = listOf(0.20f, 0.16f, 0.11f).flatMap { level ->
                List(columns) { Swatch(level, level, level * 1.04f) }
            },
            seed = 0uL,
        )

        // WHY: pure-Kotlin entry point with no Android types so JVM tests need no Robolectric
        fun extractFromArgb(pixels: IntArray, width: Int, height: Int): NowPlayingBackdropPalette {
            if (width < columns || height < rows || pixels.size < width.toLong() * height) return fallback

            var seed: ULong = 0xcbf29ce484222325uL
            for (y in 0 until height step 8) {
                for (x in 0 until width step 8) {
                    val px = pixels[y * width + x]
                    seed = (seed xor ((px shr 16) and 0xff).toULong()) * 0x100000001b3uL
                    seed = (seed xor ((px shr 8) and 0xff).toULong()) * 0x100000001b3uL
                    seed = (seed xor (px and 0xff).toULong()) * 0x100000001b3uL
                }
            }

            // WHY: 32x32 linear-light grid plus one separable diffusion pass, matching the Swift extractor
            val lut = FloatArray(256) { srgbToLinear(it / 255f) }
            val gridW = min(32, width)
            val gridH = min(32, height)
            val rawLinear = FloatArray(gridW * gridH * 3)
            for (gy in 0 until gridH) {
                val y0 = gy * height / gridH
                val y1 = max(y0 + 1, (gy + 1) * height / gridH)
                for (gx in 0 until gridW) {
                    val x0 = gx * width / gridW
                    val x1 = max(x0 + 1, (gx + 1) * width / gridW)
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    var count = 0f
                    for (y in y0 until y1) {
                        for (x in x0 until x1) {
                            val px = pixels[y * width + x]
                            sumR += lut[(px shr 16) and 0xff]
                            sumG += lut[(px shr 8) and 0xff]
                            sumB += lut[px and 0xff]
                            count += 1f
                        }
                    }
                    val i = (gy * gridW + gx) * 3
                    val inv = 1f / max(count, 1f)
                    rawLinear[i] = sumR * inv
                    rawLinear[i + 1] = sumG * inv
                    rawLinear[i + 2] = sumB * inv
                }
            }

            val diffusedLinear = rawLinear.copyOf()
            if (width >= 48 && height >= 48) {
                val horizontal = diffusedLinear.copyOf()
                for (y in 0 until gridH) {
                    for (x in 0 until gridW) {
                        val xm = max(0, x - 1)
                        val xp = min(gridW - 1, x + 1)
                        for (c in 0..2) {
                            val i = (y * gridW + x) * 3 + c
                            horizontal[i] = (diffusedLinear[(y * gridW + xm) * 3 + c] +
                                diffusedLinear[i] * 2f + diffusedLinear[(y * gridW + xp) * 3 + c]) * 0.25f
                        }
                    }
                }
                for (y in 0 until gridH) {
                    val ym = max(0, y - 1)
                    val yp = min(gridH - 1, y + 1)
                    for (x in 0 until gridW) {
                        for (c in 0..2) {
                            val i = (y * gridW + x) * 3 + c
                            diffusedLinear[i] = (horizontal[(ym * gridW + x) * 3 + c] +
                                horizontal[i] * 2f + horizontal[(yp * gridW + x) * 3 + c]) * 0.25f
                        }
                    }
                }
            }

            fun toSamples(linear: FloatArray): List<Oklab> = List(gridW * gridH) { index ->
                val i = index * 3
                linearToOklab(linear[i], linear[i + 1], linear[i + 2])
            }
            val colorSamples = toSamples(diffusedLinear)
            val rawSamples = toSamples(rawLinear)

            var dominant = dominantColors(colorSamples)
            if (dominant.isEmpty()) return fallback

            val sampleCount = colorSamples.size
            val sortedL = colorSamples.map { it.l }.sorted()
            val p10L = sortedL[min(sampleCount - 1, ((sampleCount - 1) * 0.10f).toInt())]
            val p90L = sortedL[min(sampleCount - 1, ((sampleCount - 1) * 0.90f).toInt())]
            val rangeL = max(p90L - p10L, 0.14f)

            var sumL = 0f
            var sumA = 0f
            var sumB = 0f
            var sumPointChroma = 0f
            for (sample in colorSamples) {
                sumL += sample.l
                sumA += sample.a
                sumB += sample.b
                sumPointChroma += hypot(sample.a, sample.b)
            }
            val invCount = 1f / max(sampleCount, 1)
            val meanL = sumL * invCount
            val meanA = sumA * invCount
            val meanB = sumB * invCount
            val meanChroma = hypot(meanA, meanB)
            val chromaGate = smoothstep(0.012f, 0.055f, max(meanChroma, sumPointChroma * invCount))

            // WHY: single-tone chromatic covers get highlight/shadow companions so the field still breathes (Swift parity)
            if (dominant.size == 1 && chromaGate > 0.25f) {
                val base = dominant[0]
                dominant = listOf(
                    ColorCluster(base.l, base.a, base.b, 0.52f),
                    ColorCluster(min(base.l + 0.14f, 0.92f), base.a * 0.95f, base.b * 0.95f, 0.28f),
                    ColorCluster(max(base.l - 0.16f, 0.08f), base.a * 0.85f, base.b * 0.85f, 0.20f),
                )
            }

            salientAccent(rawSamples, colorSamples, dominant)?.let { dominant += it }

            val highKey = max(meanL - 0.50f, 0f) / 0.50f
            val maxCenter = 0.465f + 0.120f * chromaGate
            val rawCenter = 0.170f + meanL * (0.43f + 0.095f * chromaGate) +
                highKey.pow(1.2f) * 0.075f * chromaGate
            val centerL = min(rawCenter, maxCenter)
            val spreadScale = min(max(0.27f / rangeL, 0.62f), 0.92f)
            val maxClusterL = 0.480f + 0.122f * chromaGate

            val sources = dominant.map { cluster ->
                val deltaL = (cluster.l - meanL) * spreadScale
                val targetL = (centerL + deltaL).coerceIn(0.16f, maxClusterL)

                val rawC = hypot(cluster.a, cluster.b)
                var a = cluster.a
                var b = cluster.b
                if (rawC > 1e-5f) {
                    val boost = if (cluster.isAccent) 0.88f else 1.15f
                    val cap = if (cluster.isAccent) 0.082f else 0.122f
                    val targetC = cap * tanh((rawC * boost) / cap)
                    a *= targetC / rawC
                    b *= targetC / rawC
                }
                if (!cluster.isAccent && meanChroma > 0.015f) {
                    val shadowWash = 0.30f * (1f - smoothstep(0.14f, 0.44f, cluster.l))
                    a += (meanA * 1.10f - a) * shadowWash
                    b += (meanB * 1.10f - b) * shadowWash
                }
                val weight = if (cluster.isAccent) cluster.weight else cluster.weight.pow(0.54f)
                Source(targetL, a, b, weight, cluster.isAccent)
            }

            val provisional = NowPlayingBackdropPalette(emptyList(), seed, sources, maxClusterL)
            val frame = provisional.frame(elapsed = 0f, lyricsMix = 0f)
            val swatches = listOf(0, meshHeight / 2, meshHeight - 1).flatMap { row ->
                listOf(0, meshWidth / 2, meshWidth - 1).map { col -> frame[row * meshWidth + col] }
            }
            return NowPlayingBackdropPalette(swatches, seed, sources, maxClusterL)
        }

        private fun salientAccent(
            rawSamples: List<Oklab>,
            diffusedSamples: List<Oklab>,
            excluding: List<ColorCluster>,
        ): ColorCluster? {
            if (rawSamples.size != diffusedSamples.size || rawSamples.isEmpty() || excluding.isEmpty()) return null
            var sumL = 0f
            var sumA = 0f
            var sumB = 0f
            var weightSum = 0f
            var count = 0
            for (index in rawSamples.indices) {
                val raw = rawSamples[index]
                val diffused = diffusedSamples[index]
                val chroma = hypot(raw.a, raw.b)
                if (chroma <= 0.085f || raw.l <= 0.16f) continue
                var minRawDistSq = Float.MAX_VALUE
                for (cluster in excluding) {
                    val da = raw.a - cluster.a
                    val db = raw.b - cluster.b
                    minRawDistSq = min(minRawDistSq, da * da + db * db)
                }
                if (minRawDistSq <= 0.0055f) continue

                val blendedL = diffused.l * 0.62f + raw.l * 0.38f
                val blendedA = diffused.a * 0.62f + raw.a * 0.38f
                val blendedB = diffused.b * 0.62f + raw.b * 0.38f
                var minBlendedDistSq = Float.MAX_VALUE
                for (cluster in excluding) {
                    val da = blendedA - cluster.a
                    val db = blendedB - cluster.b
                    minBlendedDistSq = min(minBlendedDistSq, da * da + db * db)
                }
                if (minBlendedDistSq > 0.0012f) {
                    val w = chroma * chroma
                    sumL += blendedL * w
                    sumA += blendedA * w
                    sumB += blendedB * w
                    weightSum += w
                    count += 1
                }
            }
            val fraction = count.toFloat() / rawSamples.size
            if (count < 2 || fraction < 0.002f || fraction > 0.08f || weightSum <= 0f) return null
            val effectiveWeight = (fraction * 5.0f).coerceIn(0.035f, 0.12f)
            return ColorCluster(
                sumL / weightSum, sumA / weightSum, sumB / weightSum, effectiveWeight, isAccent = true,
            )
        }

        private fun oklabToGamutSrgb(l: Float, a: Float, b: Float): LinearRgb {
            var linear = oklabToLinear(l, a, b)
            val lo = minOf(linear.r, linear.g, linear.b)
            val hi = maxOf(linear.r, linear.g, linear.b)
            if (lo < 0f || hi > 1f) {
                var low = 0f
                var high = 1f
                repeat(8) {
                    val mid = 0.5f * (low + high)
                    val candidate = oklabToLinear(l, a * mid, b * mid)
                    val cLo = minOf(candidate.r, candidate.g, candidate.b)
                    val cHi = maxOf(candidate.r, candidate.g, candidate.b)
                    if (cLo >= -0.001f && cHi <= 1.001f) low = mid else high = mid
                }
                linear = oklabToLinear(l, a * low, b * low)
            }
            return LinearRgb(linearToSrgb(linear.r), linearToSrgb(linear.g), linearToSrgb(linear.b))
        }

        private fun dominantColors(samples: List<Oklab>): List<ColorCluster> {
            if (samples.isEmpty()) return emptyList()

            fun squaredDistance(lhs: Oklab, rhs: Oklab): Float {
                val dl = lhs.l - rhs.l
                val da = lhs.a - rhs.a
                val db = lhs.b - rhs.b
                return dl * dl + da * da + db * db
            }

            val mean = samples.reduce { acc, s -> Oklab(acc.l + s.l, acc.a + s.a, acc.b + s.b) }
                .let { Oklab(it.l / samples.size, it.a / samples.size, it.b / samples.size) }
            val centers = mutableListOf(mean)
            samples.maxByOrNull { squaredDistance(it, mean) }?.let { farthest ->
                centers += farthest
                samples.maxByOrNull { sample ->
                    min(squaredDistance(sample, centers[0]), squaredDistance(sample, centers[1]))
                }?.let { third ->
                    if (squaredDistance(third, mean) > 0.0004f) centers += third
                }
            }

            val clusters = centers.map { ColorCluster(it.l, it.a, it.b, 0f) }.toMutableList()
            repeat(8) {
                val labSums = MutableList(centers.size) { Oklab(0f, 0f, 0f) }
                val counts = MutableList(centers.size) { 0f }
                for (sample in samples) {
                    var bestIndex = 0
                    var bestDistance = Float.MAX_VALUE
                    for ((index, center) in centers.withIndex()) {
                        val distance = squaredDistance(sample, center)
                        if (distance < bestDistance) {
                            bestDistance = distance
                            bestIndex = index
                        }
                    }
                    val sum = labSums[bestIndex]
                    labSums[bestIndex] = Oklab(sum.l + sample.l, sum.a + sample.a, sum.b + sample.b)
                    counts[bestIndex] += 1f
                }
                for (index in centers.indices) {
                    if (counts[index] > 0f) {
                        val count = counts[index]
                        val center = Oklab(
                            labSums[index].l / count, labSums[index].a / count, labSums[index].b / count,
                        )
                        centers[index] = center
                        clusters[index].l = center.l
                        clusters[index].a = center.a
                        clusters[index].b = center.b
                        clusters[index].weight = count / samples.size
                    }
                }
            }

            val result = mutableListOf<ColorCluster>()
            for (cluster in clusters.filter { it.weight > 0.03f }.sortedByDescending { it.weight }) {
                val duplicate = result.any { existing ->
                    val dl = existing.l - cluster.l
                    val da = existing.a - cluster.a
                    val db = existing.b - cluster.b
                    dl * dl + da * da + db * db < 0.0009f
                }
                if (!duplicate) result += cluster
            }
            return result
        }

        private const val PI = 3.1415927f
    }
}
