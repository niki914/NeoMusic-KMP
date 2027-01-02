package com.niki914.neomusic.home.hero

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.lerp
import com.niki914.neomusic.domain.model.HomeQuickAction
import kotlin.math.abs
import kotlin.random.Random

class HomeMeshSpeedTrack(
    initialPhase: Double,
    private val randomUnit: () -> Double = { Random.nextDouble() },
) {
    var currentPhase: Double = initialPhase
        private set

    private var lastElapsed: Double? = null
    private var fromSpeed: Double
    private var targetSpeed: Double
    private var segmentElapsed: Double = 0.0
    private var segmentDuration: Double

    init {
        val initial = sampleSpeed(randomUnit)
        fromSpeed = initial
        targetSpeed = nextTargetSpeed(initial, randomUnit)
        segmentDuration = sampleDuration(randomUnit)
    }

    val currentSpeedMultiplier: Double
        get() {
            val u = (segmentElapsed / maxOf(segmentDuration, 0.001)).coerceIn(0.0, 1.0)
            val eased = u * u * (3 - 2 * u)
            return fromSpeed + (targetSpeed - fromSpeed) * eased
        }

    fun phase(elapsed: Double): Double {
        val previous = lastElapsed
        if (previous == null) {
            lastElapsed = elapsed
            return currentPhase
        }
        val rawDelta = elapsed - previous
        if (rawDelta <= 0) return currentPhase
        lastElapsed = elapsed

        val dt = minOf(rawDelta, 0.1)
        segmentElapsed += dt
        while (segmentElapsed >= segmentDuration) {
            segmentElapsed -= segmentDuration
            fromSpeed = targetSpeed
            targetSpeed = nextTargetSpeed(fromSpeed, randomUnit)
            segmentDuration = sampleDuration(randomUnit)
        }

        currentPhase += dt * (currentSpeedMultiplier * BASE_SHADER_SPEED)
        return currentPhase
    }

    companion object {
        const val BASE_SHADER_SPEED = 0.85
        const val MIN_MULTIPLIER = 0.90
        const val MAX_MULTIPLIER = 1.45
        const val MIN_SEGMENT_DURATION = 3.5
        const val MAX_SEGMENT_DURATION = 7.5

        private fun sampleSpeed(randomUnit: () -> Double): Double {
            val u = randomUnit().coerceIn(0.0, 1.0)
            return MIN_MULTIPLIER + (MAX_MULTIPLIER - MIN_MULTIPLIER) * u
        }

        private fun nextTargetSpeed(current: Double, randomUnit: () -> Double): Double {
            val candidate = sampleSpeed(randomUnit)
            if (abs(candidate - current) >= 0.14) return candidate
            val midpoint = (MIN_MULTIPLIER + MAX_MULTIPLIER) * 0.5
            val u = randomUnit().coerceIn(0.0, 1.0)
            return if (current >= midpoint) {
                MIN_MULTIPLIER + (midpoint - MIN_MULTIPLIER) * u
            } else {
                midpoint + (MAX_MULTIPLIER - midpoint) * u
            }
        }

        private fun sampleDuration(randomUnit: () -> Double): Double {
            val u = randomUnit().coerceIn(0.0, 1.0)
            return MIN_SEGMENT_DURATION + (MAX_SEGMENT_DURATION - MIN_SEGMENT_DURATION) * u
        }
    }
}

@Composable
internal fun rememberBackdropElapsed(isActive: Boolean): State<Float> {
    val state = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isActive) {
        if (!isActive) return@LaunchedEffect
        var accumulated = state.floatValue
        var lastFrameNanos = -1L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos < 0L) {
                    lastFrameNanos = frameNanos
                } else {
                    accumulated += (frameNanos - lastFrameNanos) / 1_000_000_000f
                    lastFrameNanos = frameNanos
                    state.floatValue = accumulated
                }
            }
        }
    }
    return state
}

private val RibbonEaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

private fun blendStops(from: HomeMeshStops, to: HomeMeshStops, t: Float): HomeMeshStops {
    val clamped = t.coerceIn(0f, 1f)
    if (clamped <= 0f) return from
    if (clamped >= 1f) return to
    return HomeMeshStops(
        lerp(from.color0, to.color0, clamped),
        lerp(from.color1, to.color1, clamped),
        lerp(from.color2, to.color2, clamped),
        lerp(from.color3, to.color3, clamped),
        lerp(from.veil, to.veil, clamped),
    )
}

@Composable
fun HomeRibbonBackdrop(
    action: HomeQuickAction,
    palette: HomeRibbonPalette?,
    isActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val resolved = palette ?: HomeRibbonPalette.defaultPalette(action)
    var fromStops by remember { mutableStateOf(resolved.meshStops) }
    var lastResolved by remember { mutableStateOf(resolved) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(resolved) {
        if (resolved != lastResolved) {
            fromStops = blendStops(fromStops, lastResolved.meshStops, progress.value)
            lastResolved = resolved
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 450, easing = RibbonEaseInOut))
        }
    }
    val displayed = blendStops(fromStops, resolved.meshStops, progress.value)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        HomeRibbonShaderBackdrop(action, displayed, isActive, modifier)
    } else {
        Box(
            modifier.background(
                Brush.linearGradient(
                    colors = listOf(displayed.color0, displayed.veil),
                    start = Offset.Zero,
                    end = Offset.Infinite,
                ),
            ),
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun HomeRibbonShaderBackdrop(
    action: HomeQuickAction,
    displayed: HomeMeshStops,
    isActive: Boolean,
    modifier: Modifier,
) {
    val elapsedState = rememberBackdropElapsed(isActive)
    val track = remember(action == HomeQuickAction.DAILY_SONGS) {
        HomeMeshSpeedTrack(initialPhase = if (action == HomeQuickAction.DAILY_SONGS) 0.0 else 6.5)
    }
    val shader = remember { RuntimeShader(HomeSilkShader) }
    val brush = remember(shader) { ShaderBrush(shader) }
    Canvas(modifier.fillMaxSize()) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        shader.setFloatUniform("uResolution", size.width, size.height)
        shader.setFloatUniform("uTime", track.phase(elapsedState.value.toDouble()).toFloat())
        shader.setFloatUniform("uDistortion", 0.62f)
        shader.setFloatUniform("uSwirl", 0.30f)
        shader.setFloatUniform("uScale", 1.0f)
        shader.setFloatUniform("uRotation", 0.0f)
        shader.setFloatUniform("uColor0", displayed.color0.red, displayed.color0.green, displayed.color0.blue, 1f)
        shader.setFloatUniform("uColor1", displayed.color1.red, displayed.color1.green, displayed.color1.blue, 1f)
        shader.setFloatUniform("uColor2", displayed.color2.red, displayed.color2.green, displayed.color2.blue, 1f)
        shader.setFloatUniform("uColor3", displayed.color3.red, displayed.color3.green, displayed.color3.blue, 1f)
        drawRect(brush = brush)
    }
}

private const val HomeSilkShader = """
uniform float2 uResolution;
uniform float uTime;
uniform float uDistortion;
uniform float uSwirl;
uniform float uScale;
uniform float uRotation;
uniform float4 uColor0;
uniform float4 uColor1;
uniform float4 uColor2;
uniform float4 uColor3;

float2 meshRotate(float2 uv, float th) {
    return float2x2(float2(cos(th), sin(th)), float2(-sin(th), cos(th))) * uv;
}

float2 meshColorPosition(int i, float t) {
    float a = float(i) * 0.37;
    float b = 0.6 + fract(float(i) / 3.0) * 0.9;
    float c = 0.8 + fract(float(i + 1) / 4.0);
    float x = sin(t * b + a);
    float y = cos(t * c + a * 1.5);
    return float2(0.5) + float2(x, y) * 0.5;
}

float4 colorAt(int i) {
    if (i == 0) return uColor0;
    if (i == 1) return uColor1;
    if (i == 2) return uColor2;
    return uColor3;
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 normalized = fragCoord / res;
    float2 centered = float2(normalized.x - 0.5, 0.5 - normalized.y);
    float coverBox = max(res.x, res.y);
    float2 objectUV = centered * (res / coverBox);
    objectUV /= max(uScale, 0.001);
    if (uRotation != 0.0) {
        objectUV = meshRotate(objectUV, uRotation * 3.14159265 / 180.0);
    }
    float2 uv = objectUV + float2(0.5);
    float t = 0.5 * (uTime + 41.5);
    float radius = smoothstep(0.0, 1.0, length(uv - float2(0.5)));
    float center = 1.0 - radius;
    for (float i = 1.0; i <= 2.0; i += 1.0) {
        uv.x += uDistortion * center / i
            * sin(t + i * 0.4 * smoothstep(0.0, 1.0, uv.y))
            * cos(0.2 * t + i * 2.4 * smoothstep(0.0, 1.0, uv.y));
        uv.y += uDistortion * center / i
            * cos(t + i * 2.0 * smoothstep(0.0, 1.0, uv.x));
    }
    float2 uvRotated = uv - float2(0.5);
    float angle = 3.0 * uSwirl * radius;
    uvRotated = meshRotate(uvRotated, -angle);
    uvRotated += float2(0.5);
    float3 color = float3(0.0);
    float opacity = 0.0;
    float totalWeight = 0.0;
    for (int i = 0; i < 4; i++) {
        float2 pos = meshColorPosition(i, t);
        float4 stop = colorAt(i);
        float dist = pow(length(uvRotated - pos), 3.5);
        float weight = 1.0 / (dist + 0.001);
        color += stop.rgb * (stop.a * weight);
        opacity += stop.a * weight;
        totalWeight += weight;
    }
    color /= max(0.0001, totalWeight);
    opacity /= max(0.0001, totalWeight);
    return half4(float4(color, clamp(opacity, 0.0, 1.0)));
}
"""
