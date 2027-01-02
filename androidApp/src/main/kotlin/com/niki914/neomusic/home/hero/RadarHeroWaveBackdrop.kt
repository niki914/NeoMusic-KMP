package com.niki914.neomusic.home.hero

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.max

data class RadarHeroWaveRing(val radius: Double, val opacity: Double)

object RadarHeroWaveGeometry {
    const val RING_SPACING_FRACTION = 0.1255
    const val STROKE_WIDTH_FRACTION = 0.0188
    const val CENTER_Y_FRACTION = 0.393
    const val CYCLE_SECONDS = 2.78
    const val RING_SLOTS = 4
    const val FADE_IN_END_FRACTION = 0.045
    const val FADE_OUT_START_FRACTION = 0.375
    const val FADE_OUT_END_FRACTION = 0.455

    fun opacity(radiusFraction: Double): Double {
        if (radiusFraction <= 0 || radiusFraction >= FADE_OUT_END_FRACTION) return 0.0
        if (radiusFraction < FADE_IN_END_FRACTION) {
            val t = radiusFraction / FADE_IN_END_FRACTION
            return t * t * (3 - 2 * t)
        }
        if (radiusFraction <= FADE_OUT_START_FRACTION) return 1.0
        val t = (radiusFraction - FADE_OUT_START_FRACTION) / (FADE_OUT_END_FRACTION - FADE_OUT_START_FRACTION)
        val smooth = t * t * (3 - 2 * t)
        return max(0.0, 1.0 - smooth)
    }

    fun rings(elapsed: Double, width: Double, reduceMotion: Boolean): List<RadarHeroWaveRing> {
        if (width <= 0) return emptyList()
        if (reduceMotion) {
            return listOf(0.112, 0.239, 0.363).map { frac ->
                RadarHeroWaveRing(radius = frac * width, opacity = 1.0)
            }
        }
        val normalized = (elapsed / CYCLE_SECONDS) % 1.0
        val phase = if (normalized < 0) normalized + 1.0 else normalized
        return (0 until RING_SLOTS).map { index ->
            val frac = (phase + index) * RING_SPACING_FRACTION
            RadarHeroWaveRing(radius = frac * width, opacity = opacity(frac))
        }
    }
}

@Composable
fun RadarHeroWaveBackdrop(
    theme: RadarPlaylistTheme,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    centerYFraction: Double = RadarHeroWaveGeometry.CENTER_Y_FRACTION,
) {
    val elapsedState = rememberBackdropElapsed(isActive)
    Canvas(modifier) {
        drawRect(theme.paperColor)
        val center = Offset(size.width * 0.5f, size.height * centerYFraction.toFloat())
        val lineWidth = max(1f, size.width * RadarHeroWaveGeometry.STROKE_WIDTH_FRACTION.toFloat())
        val rings = RadarHeroWaveGeometry.rings(
            elapsed = elapsedState.value.toDouble(),
            width = size.width.toDouble(),
            reduceMotion = false,
        )
        for (ring in rings) {
            if (ring.opacity > 0.002 && ring.radius > 0.5) {
                drawCircle(
                    color = theme.strokeColor.copy(alpha = ring.opacity.toFloat()),
                    radius = ring.radius.toFloat(),
                    center = center,
                    style = Stroke(width = lineWidth),
                )
            }
        }
    }
}
