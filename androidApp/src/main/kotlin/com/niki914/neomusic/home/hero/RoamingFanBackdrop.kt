package com.niki914.neomusic.home.hero

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush

@Composable
fun RoamingFanBackdrop(isActive: Boolean, modifier: Modifier = Modifier) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        RoamingFanShaderBackdrop(isActive, modifier)
    } else {
        Box(
            modifier.background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF399D89), Color(0xFF2C69B2), Color(0xFF502695)),
                    start = Offset.Zero,
                    end = Offset.Infinite,
                ),
            ),
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun RoamingFanShaderBackdrop(isActive: Boolean, modifier: Modifier) {
    val elapsedState = rememberBackdropElapsed(isActive)
    val shader = remember { RuntimeShader(RoamingFanShader) }
    val brush = remember(shader) { ShaderBrush(shader) }
    Canvas(modifier.fillMaxSize()) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        shader.setFloatUniform("uResolution", size.width, size.height)
        val phase = (elapsedState.value.toDouble() * PLAYBACK_RATE) % PERIOD_SECONDS
        shader.setFloatUniform("uTime", phase.toFloat())
        drawRect(brush = brush)
    }
}

private const val PLAYBACK_RATE = 0.58
private const val PERIOD_SECONDS = 11.06

// WHY: AGSL RuntimeShader has no fwidth; circleCoverage uses a 1.0 reference-space AA band, and ink colors are unrolled branches because AGSL constant arrays reject dynamic indexing
private const val RoamingFanShader = """
uniform float uTime;
uniform float2 uResolution;

float3 ink(int palette, int layer, int sub) {
    if (palette == 0 && layer == 0) return sub == 0 ? float3(57.0/255.0, 157.0/255.0, 137.0/255.0) : float3(44.0/255.0, 105.0/255.0, 178.0/255.0);
    if (palette == 0 && layer == 1) return sub == 0 ? float3(33.0/255.0, 151.0/255.0, 121.0/255.0) : float3(40.0/255.0, 98.0/255.0, 174.0/255.0);
    if (palette == 0 && layer == 2) return sub == 0 ? float3(46.0/255.0, 25.0/255.0, 121.0/255.0) : float3(43.0/255.0, 76.0/255.0, 164.0/255.0);
    if (palette == 0 && layer == 3) return sub == 0 ? float3(43.0/255.0, 81.0/255.0, 170.0/255.0) : float3(46.0/255.0, 38.0/255.0, 126.0/255.0);
    if (palette == 0 && layer == 4) return sub == 0 ? float3(80.0/255.0, 38.0/255.0, 149.0/255.0) : float3(48.0/255.0, 19.0/255.0, 108.0/255.0);
    if (palette == 1 && layer == 0) return sub == 0 ? float3(85.0/255.0, 38.0/255.0, 154.0/255.0) : float3(43.0/255.0, 18.0/255.0, 103.0/255.0);
    if (palette == 1 && layer == 1) return sub == 0 ? float3(66.0/255.0, 22.0/255.0, 152.0/255.0) : float3(41.0/255.0, 85.0/255.0, 180.0/255.0);
    if (palette == 1 && layer == 2) return sub == 0 ? float3(48.0/255.0, 25.0/255.0, 128.0/255.0) : float3(42.0/255.0, 88.0/255.0, 176.0/255.0);
    if (palette == 1 && layer == 3) return sub == 0 ? float3(31.0/255.0, 151.0/255.0, 124.0/255.0) : float3(40.0/255.0, 100.0/255.0, 170.0/255.0);
    if (palette == 1 && layer == 4) return sub == 0 ? float3(57.0/255.0, 155.0/255.0, 133.0/255.0) : float3(45.0/255.0, 108.0/255.0, 173.0/255.0);
    return float3(0.0);
}

float restY(int i) {
    if (i == 0) return 56.0;
    if (i == 1) return 112.0;
    if (i == 2) return 168.0;
    return 224.0;
}

float tilt(int i) {
    if (i == 0) return 56.0;
    if (i == 1) return -50.0;
    if (i == 2) return 44.0;
    return -36.0;
}

float3 leafColor(int palette, int layer, float coord, float time) {
    float weight = 0.5 - 0.48 * cos(6.2831853 * (1.1 * coord - time / 2.765) + float(layer) * 0.87);
    return mix(ink(palette, layer, 0), ink(palette, layer, 1), weight);
}

float appleGlide(float startT, float endT, float t) {
    float u = clamp((t - startT) / (endT - startT), 0.0, 1.0);
    float s3 = u * u * (3.0 - 2.0 * u);
    float s5 = u * u * u * (u * (u * 6.0 - 15.0) + 10.0);
    return 0.45 * s3 + 0.55 * s5;
}

float circleCoverage(float2 p, float2 center, float radius) {
    float dist = length(p - center) - radius;
    return 1.0 - smoothstep(-0.5, 0.5, dist);
}

half4 main(float2 fragCoord) {
    float2 uv = clamp(fragCoord / max(uResolution, float2(1.0)), float2(0.0), float2(1.0));
    float2 p = float2(uv.x * 248.0, uv.y * 330.0);
    float ux = 0.9612617;
    float uy = 0.2756374;
    float span = ux * 248.0 + uy * 330.0;
    float coord = clamp(0.5 + ((p.x - 124.0) * ux + (p.y - 165.0) * uy) / span, 0.0, 1.0);
    int side = uTime >= 5.53 ? 1 : 0;
    int other = 1 - side;
    float t = uTime - float(side) * 5.53;
    float pol = side == 0 ? 1.0 : -1.0;
    float nextPol = -pol;
    float R = 390.0;
    float3 color = leafColor(side, 4, coord, uTime);
    for (int i = 0; i < 4; i++) {
        int lyr = 3 - i;
        float sOut = 1.68 + float(i) * 0.22;
        float surge = appleGlide(sOut, sOut + 1.72, t);
        float tiltX = mix(tilt(i) * pol, 0.0, surge);
        float topY = mix(restY(i), -80.0, surge);
        float cov = surge >= 0.9995 ? 1.0 : circleCoverage(p, float2(124.0 + tiltX, topY + R), R);
        float3 planeCol;
        if (i == 3) {
            float ripen = appleGlide(1.95, 3.98, t);
            planeCol = mix(leafColor(side, 0, coord, uTime), leafColor(other, 4, coord, uTime), ripen);
        } else {
            planeCol = leafColor(side, lyr, coord, uTime);
        }
        color = mix(color, planeCol, cov);
    }
    for (int i = 0; i < 4; i++) {
        int lyr = 3 - i;
        float sIn = 2.96 + float(i) * 0.22;
        if (t <= sIn) continue;
        float crest = appleGlide(sIn, sIn + 1.82, t);
        if (crest <= 0.0005) continue;
        float targetTiltX = tilt(i) * nextPol;
        float tiltX = mix(targetTiltX * 1.3, targetTiltX, crest);
        float topY = mix(344.0, restY(i), crest);
        float cov = circleCoverage(p, float2(124.0 + tiltX, topY + R), R);
        color = mix(color, leafColor(other, lyr, coord, uTime), cov);
    }
    return half4(float4(clamp(color, float3(0.0), float3(1.0)), 1.0));
}
"""
