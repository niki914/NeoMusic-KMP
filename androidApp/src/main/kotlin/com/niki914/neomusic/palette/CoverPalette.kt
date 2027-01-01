package com.niki914.neomusic.palette

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import coil3.BitmapImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import com.materialkolor.hct.Hct
import com.materialkolor.palettes.TonalPalette
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val SamplePx = 96

private const val MaxColors = 64

private const val Tag = "CoverPalette"

private const val SeedChromaCap = 45.0

private const val NeutralHue = 0.0
private const val NeutralChroma = 0.0

private const val DarkSeedTone = 40.0

class CoverSeed(
    val seed: Int,

    val dark: Boolean,
    private val primary: TonalPalette,

    val topLuminance: Double? = null,

    val quantizedColors: Map<Int, Int> = emptyMap(),
) {

    fun primaryTone(tone: Int): Int = primary.tone(tone)
}

class CoverPalette(
    private val context: Context,
    scope: CoroutineScope,
) {

    private val scheduler = CoverPaletteScheduler(scope, ::extract)

    fun cached(url: String): CoverSeed? = scheduler.cached(url)

    suspend fun seed(url: String): CoverSeed? = scheduler.seed(url)

    fun prefetch(url: String) = scheduler.prefetch(url)

    private suspend fun extract(url: String): CoverSeed? = withContext(Dispatchers.Default) {
        try {
            val request = ImageRequest.Builder(context)
                .data(url)
                .size(SamplePx)

                .allowHardware(false)
                .build()
            val result = context.imageLoader.execute(request)
            if (result !is SuccessResult) {
                return@withContext null
            }

            val bitmap = (result.image as? BitmapImage)?.bitmap
            if (bitmap == null) {
                return@withContext null
            }

            val resultSeed = coverSeedFromBitmap(bitmap) ?: return@withContext null
            resultSeed
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Exception) {
            null
        }
    }
}

internal fun coverSeedFromBitmap(bitmap: Bitmap): CoverSeed? {
    val scale = minOf(1f, SamplePx.toFloat() / maxOf(bitmap.width, bitmap.height))
    val sample = if (scale < 1f) bitmap.scale(
        (bitmap.width * scale).roundToInt().coerceAtLeast(1),
        (bitmap.height * scale).roundToInt().coerceAtLeast(1),
    ) else bitmap
    try {
        val pixels = IntArray(sample.width * sample.height)
        sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)

        val clusters = QuantizerCelebi.quantize(pixels, MaxColors)

        val coverTone = averageTone(clusters) ?: return null

        val scored = Score.score(clusters, fallbackColorArgb = null).firstOrNull()

        val seed = scored ?: Hct.from(NeutralHue, NeutralChroma, coverTone).toInt()

        val hct = Hct.fromInt(seed)
        return CoverSeed(
            seed = seed,

            dark = coverTone < DarkSeedTone,
            primary = TonalPalette.fromHueAndChroma(
                hue = hct.hue,
                chroma = minOf(hct.chroma, SeedChromaCap),
            ),
            topLuminance = coverTopLuminance(pixels, sample.width, sample.height),
            quantizedColors = clusters.toMap(),
        )
    } finally {
        if (sample !== bitmap) sample.recycle()
    }
}

private fun averageTone(clusters: Map<Int, Int>): Double? {
    var sum = 0.0
    var count = 0
    for ((color, n) in clusters) {
        sum += Hct.fromInt(color).tone * n
        count += n
    }
    return if (count == 0) null else sum / count
}
