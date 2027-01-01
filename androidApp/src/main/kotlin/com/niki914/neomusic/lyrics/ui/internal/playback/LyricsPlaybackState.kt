package com.niki914.neomusic.lyrics.ui.internal.playback

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLine
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import com.niki914.neomusic.lyrics.ui.preparation.PreparedRow
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeLine

internal class LyricsPlaybackState(prepared: PreparedLyrics, val predictiveTiming: Boolean = false) {
    val motionRevision = mutableIntStateOf(0)
    private val rows = prepared.allLines.flatMap { it.rows }.associateWith { RowPlaybackState() }
    private val lines = prepared.allLines.associateWith {
        LinePlaybackState(it.source !is KaraokeLine.AccompanimentKaraokeLine)
    }

    fun row(row: PreparedRow): RowPlaybackState = rows.getValue(row)
    fun line(line: PreparedLine): LinePlaybackState = lines.getValue(line)
}

internal class RowPlaybackState {
    val time = mutableIntStateOf(Int.MIN_VALUE)
    val finishAt = mutableStateOf<Int?>(null)

    val sweepSelectedAt = mutableIntStateOf(Int.MIN_VALUE)

    fun drawTime(animated: Boolean): Int = when {
        !animated -> Int.MAX_VALUE
        sweepSelectedAt.intValue == Int.MAX_VALUE && finishAt.value == null -> Int.MIN_VALUE
        else -> time.intValue
    }
}

internal class LinePlaybackState(visible: Boolean) {
    val visible = mutableStateOf(visible)
}
