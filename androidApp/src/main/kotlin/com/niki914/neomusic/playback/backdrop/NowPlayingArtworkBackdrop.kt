package com.niki914.neomusic.playback.backdrop

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val UpsampledWidth = 56
private const val UpsampledHeight = 88
// WHY: match iOS NowPlayingRotationTransition.backdropRotationBleed (128pt) so the 7x11 mesh spans a (maxSide + 256dp) square and portrait crops the same soft ~35% horizontal slice instead of compressing full wave frequency into phone width
private val BackdropRotationBleed = 128.dp
private const val LyricsMixTransitionMs = 550
private const val LyricsMixDelayMs = 240

// WHY: Compose port of FrontAM NowPlayingArtworkBackdrop — 7x11 OKLab mesh bicubically upsampled on a ~30fps timeline like SwiftUI TimelineView(1/30), 600ms track crossfade
@Composable
fun NowPlayingArtworkBackdrop(
    bitmap: Bitmap?,
    displayedPaletteState: MutableState<NowPlayingBackdropPalette>,
    elapsedState: MutableState<Float>,
    modifier: Modifier = Modifier,
    lyricsMix: Float = 0f,
    animates: Boolean = true,
    onFrameReady: (Boolean) -> Unit = {},
) {
    // WHY: displayedPalette only swaps after extraction finishes, so a track change crossfades old -> new instead of dipping through the grey fallback; state is hoisted by caller so it survives overlay disposal (player close/reopen)
    var displayedPalette by displayedPaletteState
    val currentOnFrameReady by rememberUpdatedState(onFrameReady)
    LaunchedEffect(bitmap) {
        if (bitmap == null) {
            currentOnFrameReady(true)
        } else {
            displayedPalette = withContext(Dispatchers.Default) { extractPalette(bitmap) }
            currentOnFrameReady(true)
        }
    }

    // WHY: mirror iOS freezing lyricsMix during pageChange and then easing over 550ms smoothstep, so tapping Lyrics does not abruptly pop contrast while the cover is flying to the corner
    val animatedLyricsMixState = animateFloatAsState(
        targetValue = lyricsMix.coerceIn(0f, 1f),
        animationSpec = tween(
            durationMillis = LyricsMixTransitionMs,
            delayMillis = LyricsMixDelayMs,
            easing = EaseInOut,
        ),
        label = "BackdropLyricsMix",
    )

    // WHY: mirror iOS PausableAnimationClock + scenePhase == .active — keep flowing across play/pause, freeze phase when backgrounded so resume never jumps, and publish at ~30fps
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(animates, lifecycleOwner) {
        if (!animates) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var accumulated = elapsedState.value
            var lastFrameNanos = -1L
            var lastEmitNanos = -1L
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastFrameNanos < 0L) {
                        lastFrameNanos = frameNanos
                        lastEmitNanos = frameNanos
                    } else {
                        accumulated += (frameNanos - lastFrameNanos).coerceAtLeast(0L) / 1_000_000_000f
                        lastFrameNanos = frameNanos
                        if (frameNanos - lastEmitNanos >= 33_000_000L) {
                            elapsedState.value = accumulated
                            lastEmitNanos = frameNanos
                        }
                    }
                }
            }
        }
    }

    Crossfade(
        targetState = displayedPalette,
        animationSpec = tween(durationMillis = 600),
        modifier = modifier,
        label = "BackdropPalette",
    ) { current ->
        BackdropGrid(
            palette = current,
            lyricsMixState = animatedLyricsMixState,
            elapsedState = elapsedState,
        )
    }
}

private fun extractPalette(bitmap: Bitmap): NowPlayingBackdropPalette {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return NowPlayingBackdropPalette.fallback
    val pixels = IntArray(width * height)
    return try {
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        NowPlayingBackdropPalette.extractFromArgb(pixels, width, height)
    } catch (_: IllegalArgumentException) {
        NowPlayingBackdropPalette.fallback
    } catch (_: IllegalStateException) {
        NowPlayingBackdropPalette.fallback
    }
}

private class BackdropRenderCache {
    var palette: NowPlayingBackdropPalette? = null
    var lyricsMix: Float = Float.NaN
    var elapsed: Float = Float.NaN
}

@Composable
private fun BackdropGrid(
    palette: NowPlayingBackdropPalette,
    lyricsMixState: State<Float>,
    elapsedState: State<Float>,
) {
    // WHY: one reusable bitmap + pixel array for every frame — no per-frame bitmap allocation while animating
    val bitmap = remember { Bitmap.createBitmap(UpsampledWidth, UpsampledHeight, Bitmap.Config.ARGB_8888) }
    val pixels = remember { IntArray(UpsampledWidth * UpsampledHeight) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val rendered = remember { BackdropRenderCache() }
    // WHY: read elapsed/lyricsMix inside drawBehind so Compose invalidates the draw phase on every tick instead of skipping an unchanged image-only lambda under Strong Skipping
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .drawBehind {
                val lyricsMix = lyricsMixState.value
                val elapsed = elapsedState.value
                if (rendered.palette != palette || rendered.lyricsMix != lyricsMix || rendered.elapsed != elapsed) {
                    upsampleBicubic(palette.frame(elapsed = elapsed, lyricsMix = lyricsMix), pixels)
                    bitmap.setPixels(pixels, 0, UpsampledWidth, 0, 0, UpsampledWidth, UpsampledHeight)
                    rendered.palette = palette
                    rendered.lyricsMix = lyricsMix
                    rendered.elapsed = elapsed
                }
                val bleedPx = BackdropRotationBleed.toPx()
                val sidePx = (maxOf(size.width, size.height) + bleedPx * 2f).roundToInt().coerceAtLeast(1)
                val offsetPx = (-bleedPx).roundToInt()
                drawImage(
                    image = image,
                    dstOffset = IntOffset(offsetPx, offsetPx),
                    dstSize = IntSize(sidePx, sidePx),
                    filterQuality = FilterQuality.High,
                )
            },
    )
}

// WHY: Catmull-Rom bicubic (a = -0.5) gives MeshGradient-like silkiness; plain 7x11 bilinear scaling looks blocky
private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
    val t2 = t * t
    val t3 = t2 * t
    return 0.5f * ((2f * p1) + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
        (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
}

private fun upsampleBicubic(frame: List<NowPlayingBackdropPalette.Swatch>, outPixels: IntArray) {
    val meshWidth = NowPlayingBackdropPalette.meshWidth
    val meshHeight = NowPlayingBackdropPalette.meshHeight
    for (outY in 0 until UpsampledHeight) {
        val srcY = (outY + 0.5f) / UpsampledHeight * (meshHeight - 1)
        val baseY = floor(srcY).toInt()
        val tY = srcY - baseY
        val y0 = (baseY - 1).coerceAtLeast(0)
        val y1 = baseY.coerceIn(0, meshHeight - 1)
        val y2 = (baseY + 1).coerceAtMost(meshHeight - 1)
        val y3 = (baseY + 2).coerceAtMost(meshHeight - 1)
        for (outX in 0 until UpsampledWidth) {
            val srcX = (outX + 0.5f) / UpsampledWidth * (meshWidth - 1)
            val baseX = floor(srcX).toInt()
            val tX = srcX - baseX
            val x0 = (baseX - 1).coerceAtLeast(0)
            val x1 = baseX.coerceIn(0, meshWidth - 1)
            val x2 = (baseX + 1).coerceAtMost(meshWidth - 1)
            val x3 = (baseX + 2).coerceAtMost(meshWidth - 1)

            val s00 = frame[y0 * meshWidth + x0]
            val s01 = frame[y0 * meshWidth + x1]
            val s02 = frame[y0 * meshWidth + x2]
            val s03 = frame[y0 * meshWidth + x3]
            val s10 = frame[y1 * meshWidth + x0]
            val s11 = frame[y1 * meshWidth + x1]
            val s12 = frame[y1 * meshWidth + x2]
            val s13 = frame[y1 * meshWidth + x3]
            val s20 = frame[y2 * meshWidth + x0]
            val s21 = frame[y2 * meshWidth + x1]
            val s22 = frame[y2 * meshWidth + x2]
            val s23 = frame[y2 * meshWidth + x3]
            val s30 = frame[y3 * meshWidth + x0]
            val s31 = frame[y3 * meshWidth + x1]
            val s32 = frame[y3 * meshWidth + x2]
            val s33 = frame[y3 * meshWidth + x3]

            val r = catmullRom(
                catmullRom(s00.red, s01.red, s02.red, s03.red, tX),
                catmullRom(s10.red, s11.red, s12.red, s13.red, tX),
                catmullRom(s20.red, s21.red, s22.red, s23.red, tX),
                catmullRom(s30.red, s31.red, s32.red, s33.red, tX),
                tY,
            )
            val g = catmullRom(
                catmullRom(s00.green, s01.green, s02.green, s03.green, tX),
                catmullRom(s10.green, s11.green, s12.green, s13.green, tX),
                catmullRom(s20.green, s21.green, s22.green, s23.green, tX),
                catmullRom(s30.green, s31.green, s32.green, s33.green, tX),
                tY,
            )
            val b = catmullRom(
                catmullRom(s00.blue, s01.blue, s02.blue, s03.blue, tX),
                catmullRom(s10.blue, s11.blue, s12.blue, s13.blue, tX),
                catmullRom(s20.blue, s21.blue, s22.blue, s23.blue, tX),
                catmullRom(s30.blue, s31.blue, s32.blue, s33.blue, tX),
                tY,
            )
            val r8 = (r.coerceIn(0f, 1f) * 255f).roundToInt()
            val g8 = (g.coerceIn(0f, 1f) * 255f).roundToInt()
            val b8 = (b.coerceIn(0f, 1f) * 255f).roundToInt()
            outPixels[outY * UpsampledWidth + outX] =
                (0xff shl 24) or (r8 shl 16) or (g8 shl 8) or b8
        }
    }
}
