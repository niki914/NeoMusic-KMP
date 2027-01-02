package com.niki914.neomusic.home.hero

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object HeartCornerWaveEngine {
    private val laminarRest = doubleArrayOf(0.72, 0.51, 0.32, 0.16)
    private val laminarOut = arrayOf(92.0 to 172.0, 100.0 to 196.0, 106.0 to 222.0, 112.0 to 248.0)
    private val laminarIn = arrayOf(200.0 to 274.0, 216.0 to 288.0, 232.0 to 302.0, 248.0 to 314.0)

    @Volatile
    var cachedStops: DoubleArray? = null

    private fun clamp01(x: Double): Double = when {
        x < 0 -> 0.0
        x > 1 -> 1.0
        else -> x
    }

    private fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t

    private fun appleGlide(startFrame: Double, endFrame: Double, phase: Double): Double {
        val t = clamp01((phase - startFrame) / (endFrame - startFrame))
        val s3 = t * t * (3 - 2 * t)
        val s5 = t * t * t * (t * (t * 6 - 15) + 10)
        return 0.45 * s3 + 0.55 * s5
    }

    private fun laminarExtent(layer: Int, phase: Double): Double {
        if (layer == 0) return 1.0
        if (layer <= 4) {
            val i = layer - 1
            val span = laminarOut[i]
            return lerp(laminarRest[i], 1.0, appleGlide(span.first, span.second, phase))
        }
        val i = layer - 5
        val span = laminarIn[i]
        return laminarRest[i] * appleGlide(span.first, span.second, phase)
    }

    fun smooth(rawInput: DoubleArray): DoubleArray {
        if (rawInput.size != 80 * 9 * 9 * 3) return DoubleArray(0)
        val raw = rawInput
        val out = raw.copyOf()

        fun readLayer(sample: Int, layer: Int): DoubleArray {
            val base = (sample * 9 + layer) * 27
            return raw.copyOfRange(base, base + 27)
        }

        fun writeLayer(sample: Int, layer: Int, values: DoubleArray) {
            val base = (sample * 9 + layer) * 27
            values.copyInto(out, base)
        }

        fun lerpStops(a: DoubleArray, b: DoubleArray, t: Double): DoubleArray =
            DoubleArray(27) { lerp(a[it], b[it], t) }

        val cleanCutoffs = arrayOf(
            intArrayOf(15, 17, 16, 18),
            intArrayOf(15, 16, 16, 18),
        )

        for (act in 0..1) {
            val base = act * 40
            val nextBase = (1 - act) * 40

            for (lyr in 0..3) {
                val hk = cleanCutoffs[act][lyr]
                var seq = Array(40) { k -> readLayer(base + min(k, hk), lyr) }
                val passes = if (lyr == 3) 6 else 3
                repeat(passes) {
                    val nextSeq = Array(40) { seq[it].copyOf() }
                    for (k in 1..38) {
                        for (c in 0..26) {
                            nextSeq[k][c] = 0.25 * seq[k - 1][c] + 0.5 * seq[k][c] + 0.25 * seq[k + 1][c]
                        }
                    }
                    seq = nextSeq
                }
                for (k in 0..39) writeLayer(base + k, lyr, seq[k])
            }

            var l4Pre = Array(15) { k -> readLayer(base + k, 4) }
            repeat(2) {
                val nextPre = Array(15) { l4Pre[it].copyOf() }
                for (k in 1..13) {
                    for (c in 0..26) {
                        nextPre[k][c] = 0.25 * l4Pre[k - 1][c] + 0.5 * l4Pre[k][c] + 0.25 * l4Pre[k + 1][c]
                    }
                }
                l4Pre = nextPre
            }
            val targetBg = readLayer(nextBase, 0)
            for (k in 0..39) {
                if (k <= 14) {
                    writeLayer(base + k, 4, l4Pre[k])
                } else {
                    writeLayer(base + k, 4, lerpStops(l4Pre[14], targetBg, appleGlide(112.0, 256.0, (k * 8).toDouble())))
                }
            }

            for (idxIn in 0..3) {
                val lyr = 5 + idxIn
                val span = laminarIn[idxIn]
                val flatEntry = readLayer(base, lyr)
                val targetRest = readLayer(nextBase, idxIn + 1)
                for (k in 0..39) {
                    writeLayer(base + k, lyr, lerpStops(flatEntry, targetRest, appleGlide(span.first, span.second, (k * 8).toDouble())))
                }
            }
        }
        return out
    }

    fun draw(scope: DrawScope, stops: DoubleArray, time: Double) {
        val width = scope.size.width.toDouble()
        val height = scope.size.height.toDouble()
        if (width <= 0 || height <= 0) return
        val frame = (time * 60) % 640
        val phase = frame % 320
        val sample = min(79, max(0, (frame / 8).toInt()))
        val blend = frame / 8 - sample
        val oy = height * 0.78
        val maxR = hypot(width, oy) + 4.0

        for (layer in 0..8) {
            val w = laminarExtent(layer, phase)
            if (layer > 0 && w <= 0.0005) continue

            val offset = (sample * 9 + layer) * 27
            val nextSample = (sample + 1) % 80
            val nextOffset = if (sample % 40 == 39) {
                when {
                    layer >= 5 -> (nextSample * 9 + (layer - 4)) * 27
                    layer == 4 -> (nextSample * 9) * 27
                    else -> offset
                }
            } else {
                (nextSample * 9 + layer) * 27
            }

            val colors = List(9) { stop ->
                val c0 = stop * 3
                Color(
                    red = lerp(stops[offset + c0], stops[nextOffset + c0], blend).toFloat().coerceIn(0f, 1f),
                    green = lerp(stops[offset + c0 + 1], stops[nextOffset + c0 + 1], blend).toFloat().coerceIn(0f, 1f),
                    blue = lerp(stops[offset + c0 + 2], stops[nextOffset + c0 + 2], blend).toFloat().coerceIn(0f, 1f),
                )
            }

            val k = clamp01(max(0.005, w))
            val brush = Brush.linearGradient(
                colors = colors,
                start = Offset(0f, oy.toFloat()),
                end = Offset((k * width).toFloat(), lerp(oy, 0.0, k).toFloat()),
            )
            if (layer == 0 || w >= 0.9995) {
                scope.drawRect(brush)
            } else {
                val r = (w * maxR).toFloat()
                val oyF = oy.toFloat()
                val path = Path().apply {
                    addOval(Rect(left = -r, top = oyF - r, right = r, bottom = oyF + r))
                }
                with(scope) {
                    clipPath(path) { drawRect(brush) }
                }
            }
        }
    }
    internal fun decodeNormalizedRgb(bytes: ByteArray): DoubleArray =
        DoubleArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255.0 }
}

@Composable
fun PrivateRadarBackdrop(isActive: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var stops by remember { mutableStateOf(HeartCornerWaveEngine.cachedStops) }
    LaunchedEffect(Unit) {
        if (stops == null) {
            val loaded = withContext(Dispatchers.Default) {
                try {
                    val bytes = context.assets.open("home/RadarLightStops.rgb").use { it.readBytes() }
                    if (bytes.size == 80 * 9 * 9 * 3) {
                        HeartCornerWaveEngine.smooth(HeartCornerWaveEngine.decodeNormalizedRgb(bytes))
                    } else {
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { // githooks:ignore bare-catch
                    null
                }
            }
            stops = loaded
            HeartCornerWaveEngine.cachedStops = loaded
        }
    }
    val elapsedState = rememberBackdropElapsed(isActive)
    Canvas(modifier) {
        val data = stops
        if (data == null || data.isEmpty()) {
            drawRect(Color(0xFFFF6B35))
        } else {
            HeartCornerWaveEngine.draw(this, data, elapsedState.value.toDouble() * PLAYBACK_RATE)
        }
    }
}

private const val PLAYBACK_RATE = 0.58
