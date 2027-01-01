package com.niki914.neomusic.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.roundToInt

class ReflectionTransformation(

    private val context: Context,

    private val squareDp: Float = 192f,

    private val riseDp: Float = 64f,

    private val stripDp: Float = 16f,

    private val blurDp: Float = 32f,

    private val bleedDp: Float = 8f,
) : Transformation() {

    override val cacheKey: String = "reflection($squareDp,$riseDp,$stripDp,$blurDp,$bleedDp)"

    override fun equals(other: Any?): Boolean = other is ReflectionTransformation &&
            other.squareDp == squareDp &&
            other.riseDp == riseDp &&
            other.stripDp == stripDp &&
            other.blurDp == blurDp &&
            other.bleedDp == bleedDp

    override fun hashCode(): Int = cacheKey.hashCode()

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        if (input.width == 0 || input.height == 0) return input

        if (squareDp > 0f) {
            GlReflection.render(
                context = context,
                input = input,
                riseRatio = riseDp / squareDp,

                bleedRatio = if (riseDp > 0f) bleedDp / riseDp else 0.5f,
            )?.let { return it }
        }

        return transformOnCpu(input)
    }

    private fun transformOnCpu(input: Bitmap): Bitmap {
        val source = input.asSoftware()
        val width = source.width
        val rise = (width * riseDp / squareDp).roundToInt().coerceAtLeast(1)
        val strip = (width * stripDp / squareDp).roundToInt().coerceIn(1, width)
        val bleed = (width * bleedDp / squareDp).roundToInt().coerceIn(0, width)

        val side = minOf(source.width, source.height)
        val crop = Rect(
            (source.width - side) / 2,
            (source.height - side) / 2,
            (source.width + side) / 2,
            (source.height + side) / 2,
        )

        val output = createBitmap(width, width + rise)
        val canvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        canvas.drawBitmap(source, crop, RectF(0f, 0f, width.toFloat(), width.toFloat()), paint)

        canvas.withTranslation(0f, (width + rise).toFloat()) {
            canvas.scale(1f, -1f)
            canvas.drawBitmap(
                source,
                Rect(crop.left, crop.bottom - strip, crop.right, crop.bottom),
                RectF(0f, 0f, width.toFloat(), rise.toFloat()),
                paint,
            )
        }

        blurReflection(
            output,
            top = width - bleed,
            height = rise + bleed,
            maxRadius = width * blurDp / squareDp
        )

        if (source !== input) source.recycle()
        return output
    }
}

private fun Bitmap.asSoftware(): Bitmap =
    if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this

private fun blurReflection(bitmap: Bitmap, top: Int, height: Int, maxRadius: Float) {
    val width = bitmap.width
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, top, width, height)

    val radius = IntArray(height) { row ->
        val t = if (height > 1) row.toFloat() / (height - 1) else 1f
        (maxRadius * t / 2f).roundToInt()
    }

    val scratch = IntArray(pixels.size)
    repeat(2) {
        boxBlur(pixels, scratch, width, height, radius, horizontal = true)
        boxBlur(scratch, pixels, width, height, radius, horizontal = false)
    }

    bitmap.setPixels(pixels, 0, width, 0, top, width, height)
}

private fun boxBlur(
    src: IntArray,
    dst: IntArray,
    width: Int,
    height: Int,
    radius: IntArray,
    horizontal: Boolean,
) {
    val line = if (horizontal) width else height
    val lines = if (horizontal) height else width
    val stride = if (horizontal) 1 else width

    val alpha = IntArray(line + 1)
    val red = IntArray(line + 1)
    val green = IntArray(line + 1)
    val blue = IntArray(line + 1)

    for (index in 0 until lines) {
        val base = if (horizontal) index * width else index

        for (i in 0 until line) {
            val pixel = src[base + i * stride]
            alpha[i + 1] = alpha[i] + ((pixel ushr 24) and 0xFF)
            red[i + 1] = red[i] + ((pixel ushr 16) and 0xFF)
            green[i + 1] = green[i] + ((pixel ushr 8) and 0xFF)
            blue[i + 1] = blue[i] + (pixel and 0xFF)
        }

        for (i in 0 until line) {
            val k = if (horizontal) radius[index] else radius[i]
            val from = maxOf(0, i - k)
            val to = minOf(line - 1, i + k)
            val count = to - from + 1
            val half = count shr 1

            dst[base + i * stride] =
                (((alpha[to + 1] - alpha[from] + half) / count) shl 24) or
                        (((red[to + 1] - red[from] + half) / count) shl 16) or
                        (((green[to + 1] - green[from] + half) / count) shl 8) or
                        ((blue[to + 1] - blue[from] + half) / count)
        }
    }
}
