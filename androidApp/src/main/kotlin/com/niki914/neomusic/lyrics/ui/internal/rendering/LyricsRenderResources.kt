package com.niki914.neomusic.lyrics.ui.internal.rendering

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLine
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import com.niki914.neomusic.lyrics.ui.preparation.PreparedRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

internal class LyricsRenderResources(
    prepared: PreparedLyrics,
    val color: Color,
    private val density: Density,
    private val direction: LayoutDirection,
) {
    val paints = RowPaints(color, density.density)
    private val rasters = ConcurrentHashMap<PreparedLine, PreparedLineRaster>()
    private val rows = prepared.allLines.flatMap { it.rows }.associateWith { RowRenderState(it) }
    private val _rasterRevision = mutableIntStateOf(0)

    val rasterRevision: Int
        get() = _rasterRevision.intValue

    fun peekRaster(line: PreparedLine): PreparedLineRaster? = rasters[line]

    fun ensureRaster(line: PreparedLine): PreparedLineRaster =
        rasters.computeIfAbsent(line) { prepareLineRaster(line, color, density, direction, paints) }

    fun ensureLineTree(line: PreparedLine): Int {
        var builtCount = 0
        fun ensureRecursive(target: PreparedLine) {
            var built = false
            rasters.computeIfAbsent(target) {
                built = true
                prepareLineRaster(target, color, density, direction, paints)
            }
            if (built) builtCount++
            target.before.forEach(::ensureRecursive)
            target.after.forEach(::ensureRecursive)
        }
        ensureRecursive(line)
        return builtCount
    }

    suspend fun prewarmWindowAsync(
        lines: List<PreparedLine?>,
        centerIndex: Int,
        radiusBefore: Int = 2,
        radiusAfter: Int = 8,
    ): Int {
        if (lines.isEmpty()) return 0
        val clamped = centerIndex.coerceIn(0, lines.lastIndex)
        val from = (clamped - radiusBefore).coerceAtLeast(0)
        val to = (clamped + radiusAfter).coerceAtMost(lines.lastIndex)
        val targets = buildList {
            for (i in from..to) {
                val line = lines[i] ?: continue
                if (rasters[line] == null || line.before.any { rasters[it] == null } || line.after.any { rasters[it] == null }) {
                    add(line)
                }
            }
        }
        if (targets.isEmpty()) return 0
        if (targets.size <= 2) {
            return targets.sumOf { ensureLineTree(it) }
        }
        val workers = minOf(4, targets.size, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        return coroutineScope {
            val chunkSize = (targets.size + workers - 1) / workers
            (0 until workers).map { worker ->
                val start = worker * chunkSize
                val end = minOf(targets.size, start + chunkSize)
                async(Dispatchers.Default) {
                    var count = 0
                    for (idx in start until end) {
                        count += ensureLineTree(targets[idx])
                    }
                    count
                }
            }.awaitAll().sum()
        }
    }

    fun notifyRastersUpdated() {
        _rasterRevision.intValue++
    }

    fun raster(line: PreparedLine): PreparedLineRaster = ensureRaster(line)
    fun row(row: PreparedRow): RowRenderState = rows.getValue(row)
}
