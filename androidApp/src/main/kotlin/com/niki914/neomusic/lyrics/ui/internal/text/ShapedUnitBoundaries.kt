package com.niki914.neomusic.lyrics.ui.internal.text

import com.niki914.neomusic.lyrics.ui.profile.*

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.LayoutDirection
import java.lang.ref.SoftReference
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal fun graphemeBoundaries(text: String): BooleanArray {
    val result = BooleanArray(text.length + 1)
    if (android.os.Build.VERSION.SDK_INT >= 24) {
        val iterator = android.icu.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
        iterator.setText(text)
        var boundary = iterator.first()
        while (boundary != android.icu.text.BreakIterator.DONE) {
            result[boundary] = true
            boundary = iterator.next()
        }
    } else {

        result[0] = true
        result[text.length] = true
    }
    return result
}

internal fun protectShapedUnits(
    units: List<ProfileTextUnit>,
    adjustInkCuts: Boolean = false,
): List<ProfileTextUnit> {
    if (units.size < 2) return units
    val result = ArrayList<ProfileTextUnit>(units.size)
    var begin = 0
    while (begin < units.size) {
        val layout = units[begin].layout
        var end = begin + 1
        while (end < units.size && units[end].layout === layout) end++
        if (end == begin + 1) {
            result.add(units[begin])
        } else {
            val boundaries = graphemeBoundaries(layout.layoutInput.text.text)
            val cuts =
                FloatArray(end - begin - 1) { index ->
                    val a = units[begin + index]
                    val b = units[begin + index + 1]
                    when {
                        a.sourceRange == null || b.sourceRange == null -> Float.NaN
                        a.sourceRange.max != b.sourceRange.min || !boundaries[a.sourceRange.max] ->
                            Float.NaN
                        a.width <= 0f || b.width <= 0f -> Float.NaN
                        a.right <= b.left -> a.right
                        b.right <= a.left -> a.left
                        else -> Float.NaN
                    }
                }
            val lower = if (adjustInkCuts) FloatArray(cuts.size) { i ->
                val a = units[begin + i]; val b = units[begin + i + 1]
                minOf((a.left + a.right) / 2f, (b.left + b.right) / 2f)
            } else null
            val upper = if (adjustInkCuts) FloatArray(cuts.size) { i ->
                val a = units[begin + i]; val b = units[begin + i + 1]
                maxOf((a.left + a.right) / 2f, (b.left + b.right) / 2f)
            } else null
            val clear = clearInkCuts(layout, cuts, lower, upper)
            val slices = units.subList(begin, end).toMutableList()
            if (adjustInkCuts) for (i in clear.indices) {
                val cut = clear[i]
                if (!cut.isFinite()) continue
                val a = slices[i]; val b = slices[i + 1]
                if (a.left < b.left) {
                    slices[i] = a.withInkRange(a.left, cut)
                    slices[i + 1] = b.withInkRange(cut, b.right)
                } else {
                    slices[i] = a.withInkRange(cut, a.right)
                    slices[i + 1] = b.withInkRange(b.left, cut)
                }
            }
            var first = 0
            for (index in begin until end - 1) {
                val a = units[index].sourceRange
                val b = units[index + 1].sourceRange
                val safeSource = a != null && b != null && a.max == b.min && boundaries[a.max]
                if (safeSource && clear[index - begin].isFinite()) {
                    result.add(mergeShapedUnits(slices, first, index - begin + 1))
                    first = index - begin + 1
                }
            }
            result.add(mergeShapedUnits(slices, first, slices.size))
        }
        begin = end
    }
    return result
}

private fun ProfileTextUnit.withInkRange(left: Float, right: Float): ProfileTextUnit = copy(
    left = left,
    right = right,
    timing = if (left == this.left) timing else timing.map {
        it.copy(left = it.left + this.left - left, right = it.right + this.left - left)
    },
)

private fun mergeShapedUnits(units: List<ProfileTextUnit>, begin: Int, end: Int): ProfileTextUnit {
    if (end == begin + 1) return units[begin]
    val first = units[begin]
    var left = first.left
    var right = first.right
    var start = first.start
    var finish = first.end
    var animationStart = first.animation.start
    var animationEnd = first.animation.end
    for (index in begin + 1 until end) {
        val unit = units[index]
        left = minOf(left, unit.left)
        right = maxOf(right, unit.right)
        start = minOf(start, unit.start)
        finish = maxOf(finish, unit.end)
        animationStart = minOf(animationStart, unit.animation.start)
        animationEnd = maxOf(animationEnd, unit.animation.end)
    }
    val timing = ArrayList<ProfileTiming>()
    val phonetics = ArrayList<String>()
    for (index in begin until end) {
        val unit = units[index]
        for (part in unit.timing) timing.add(
            part.copy(left = part.left + unit.left - left, right = part.right + unit.left - left)
        )
        unit.phonetic?.let(phonetics::add)
    }
    return first.copy(
        left = left,
        right = right,
        start = start,
        end = finish,
        timing = timing,
        phonetic = phonetics.joinToString(" ").ifEmpty { null },
        animation = ProfileAnimationUnit(animationStart, animationEnd),
        sourceRange =
            first.sourceRange?.let { range ->
                units[end - 1].sourceRange?.let { TextRange(range.min, it.max) }
            },
    )
}

private data class InkCutCacheKey(
    val text: String,
    val style: TextStyle,
    val density: Float,
    val fontScale: Float,
    val adjustInkCuts: Boolean,
    val cutCount: Int,
)

private class InkCutCacheEntry(
    val cuts: FloatArray,
    val lower: FloatArray?,
    val upper: FloatArray?,
    val result: FloatArray,
)

private object InkCutCache {
    private const val MaxEntries = 512
    private val map = object : LinkedHashMap<InkCutCacheKey, InkCutCacheEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<InkCutCacheKey, InkCutCacheEntry>,
        ) = size > MaxEntries
    }

    @Synchronized // githooks:ignore monitor-lock
    fun get(
        key: InkCutCacheKey,
        cuts: FloatArray,
        lower: FloatArray?,
        upper: FloatArray?,
    ): FloatArray? {
        val entry = map[key] ?: return null
        val boundsMatch = if (key.adjustInkCuts) {
            entry.lower != null && entry.upper != null &&
                lower != null && upper != null &&
                entry.lower.contentEquals(lower) && entry.upper.contentEquals(upper)
        } else true
        return if (boundsMatch && entry.cuts.contentEquals(cuts)) entry.result.copyOf() else null
    }

    @Synchronized // githooks:ignore monitor-lock
    fun put(
        key: InkCutCacheKey,
        cuts: FloatArray,
        lower: FloatArray?,
        upper: FloatArray?,
        result: FloatArray,
    ) {
        map[key] = InkCutCacheEntry(
            cuts = cuts.copyOf(),
            lower = lower?.copyOf(),
            upper = upper?.copyOf(),
            result = result.copyOf(),
        )
    }
}

private const val MaxRetainedScratchWidth = 1536
private const val MaxRetainedScratchHeight = 320

private class InkCutScratch {
    var pixels = IntArray(0)
    var columns = ByteArray(0)
    var bitmap: ImageBitmap? = null
    var canvas: Canvas? = null
    val drawScope = CanvasDrawScope()
}

private val inkCutScratch = ThreadLocal<SoftReference<InkCutScratch>?>()

private fun acquireInkCutScratch(): InkCutScratch =
    inkCutScratch.get()?.get() ?: InkCutScratch().also { inkCutScratch.set(SoftReference(it)) }

private fun clearInkCuts(
    layout: TextLayoutResult, cuts: FloatArray, lower: FloatArray?, upper: FloatArray?,
): FloatArray {
    val clear = cuts.copyOf()
    if (clear.none { it.isFinite() }) return clear

    val adjustInkCuts = lower != null && upper != null
    val cacheKey = InkCutCacheKey(
        text = layout.layoutInput.text.text,
        style = layout.layoutInput.style,
        density = layout.layoutInput.density.density,
        fontScale = layout.layoutInput.density.fontScale,
        adjustInkCuts = adjustInkCuts,
        cutCount = cuts.size,
    )
    InkCutCache.get(cacheKey, cuts, lower, upper)?.let { return it }

    val tileWidth = minOf(2048, layout.size.width.coerceAtLeast(1))
    val verticalPadding = ceil(layout.size.height * 0.25f).toInt().coerceAtLeast(4)
    val horizontalPadding = if (lower != null) ceil(layout.size.height * 0.5f).toInt().coerceAtLeast(4) else 0
    val scratchWidth = tileWidth + 2 * horizontalPadding
    val height = layout.size.height + verticalPadding * 2
    val neededPixels = scratchWidth * height
    val retainScratch = scratchWidth <= MaxRetainedScratchWidth && height <= MaxRetainedScratchHeight
    val scratch = if (retainScratch) acquireInkCutScratch() else InkCutScratch()
    if (scratch.pixels.size < neededPixels) {
        scratch.pixels = IntArray(neededPixels)
    }
    if (scratch.columns.size < scratchWidth) {
        scratch.columns = ByteArray(scratchWidth)
    }
    var bitmap = scratch.bitmap
    var canvas = scratch.canvas
    if (bitmap == null || bitmap.width < scratchWidth || bitmap.height < height) {
        val newWidth = if (retainScratch) maxOf(scratchWidth, bitmap?.width ?: 0) else scratchWidth
        val newHeight = if (retainScratch) maxOf(height, bitmap?.height ?: 0) else height
        bitmap = ImageBitmap(newWidth, newHeight)
        canvas = Canvas(bitmap)
        scratch.bitmap = bitmap
        scratch.canvas = canvas
    }
    val pixels = scratch.pixels
    val columns = scratch.columns
    val tiles = mutableMapOf<Int, MutableList<Int>>()
    for (index in cuts.indices) {
        if (!clear[index].isFinite()) continue
        val cut = cuts[index]
        if (cut <= 0f || cut >= layout.size.width) {
            clear[index] = Float.NaN
            continue
        }
        tiles.getOrPut(cut.toInt() / tileWidth) { mutableListOf() }.add(index)
    }
    for ((tile, indices) in tiles) {
        val origin = tile * tileWidth - horizontalPadding
        scratch.drawScope.draw(
            layout.layoutInput.density,
            LayoutDirection.Ltr,
            canvas!!,
            Size(scratchWidth.toFloat(), height.toFloat()),
        ) {
            drawRect(
                color = Color.Transparent,
                size = Size(scratchWidth.toFloat(), height.toFloat()),
                blendMode = BlendMode.Clear,
            )
            drawText(layout, Color.White, topLeft = Offset(-origin.toFloat(), verticalPadding.toFloat()))
        }
        bitmap.readPixels(
            buffer = pixels,
            startX = 0,
            startY = 0,
            width = scratchWidth,
            height = height,
            bufferOffset = 0,
            stride = scratchWidth,
        )
        columns.fill(0, 0, scratchWidth)
        fun emptyColumn(x: Int): Boolean {
            if (columns[x] == 0.toByte()) {
                columns[x] = 1
                var offset = x
                for (y in 0 until height) {
                    if (pixels[offset] ushr 24 != 0) {
                        columns[x] = 2
                        break
                    }
                    offset += scratchWidth
                }
            }
            return columns[x] == 1.toByte()
        }
        for (index in indices) {
            val cut = cuts[index]
            if (lower != null && upper != null) {
                clear[index] = nearestEmptyInkCut(
                    cut, maxOf(lower[index], origin.toFloat()),
                    minOf(upper[index], (origin + scratchWidth - 1).toFloat()),
                ) { emptyColumn(it - origin) }
                continue
            }
            val column = floor(cut).toInt() - origin
            for (x in maxOf(0, column - 1)..minOf(scratchWidth - 1, column + 1))
                if (!emptyColumn(x)) { clear[index] = Float.NaN; break }
        }
    }
    InkCutCache.put(cacheKey, cuts, lower, upper, clear)
    return clear
}

internal fun nearestEmptyInkCut(
    preferred: Float, lower: Float, upper: Float, emptyColumn: (Int) -> Boolean,
): Float {
    val first = ceil(lower).toInt()
    val last = floor(upper).toInt()
    if (first > last) return Float.NaN
    val center = preferred.roundToInt().coerceIn(first, last)
    if (emptyColumn(center)) return center.toFloat()
    for (distance in 1..maxOf(center - first, last - center)) {
        val nearer = if (preferred <= center) center - distance else center + distance
        if (nearer in first..last && emptyColumn(nearer)) return nearer.toFloat()
        val farther = 2 * center - nearer
        if (farther in first..last && emptyColumn(farther)) return farther.toFloat()
    }
    return Float.NaN
}
