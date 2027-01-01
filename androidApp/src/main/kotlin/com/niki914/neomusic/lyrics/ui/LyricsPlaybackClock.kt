package com.niki914.neomusic.lyrics.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlaybackState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun rememberLyricsPosition(connection: PlaybackConnection): LyricsPlaybackClock {
    val position =
        remember(connection) {
            LyricsPlaybackClock(
                connection.state.value.positionMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            )
        }
    LaunchedEffect(connection) {
        val cursor = LyricsPositionCursor()
        var frames: Job? = null
        connection.state.collect { sample ->
            val current = cursor.advance(sample, SystemClock.uptimeMillis())
            Snapshot.withMutableSnapshot {
                position.revision.longValue = sample.discontinuity
                position.position.intValue = current
            }
            if (!sample.isPlaying || cursor.atEnd) {
                frames?.cancel()
                frames = null
            } else if (frames?.isActive != true) {
                frames = launch {
                    while (!cursor.atEnd) {
                        withFrameNanos {
                            position.position.intValue = cursor.positionAt(SystemClock.uptimeMillis())
                        }
                    }
                }
            }
        }
    }
    return position
}

internal class LyricsPlaybackClock(initialPosition: Int) : IntState {
    val position = mutableIntStateOf(initialPosition)
    val revision = mutableLongStateOf(0L)
    val discontinuity: Long get() = revision.longValue
    override val intValue: Int get() = position.intValue
}

internal class LyricsPositionCursor {
    private var sample: PlaybackState? = null
    private var anchorTime = 0L
    private var anchorPosition = 0.0
    private var error = 0.0
    private var correctionMillis = 1.0
    private var previous = 0
    private var end = Int.MAX_VALUE
    val atEnd: Boolean get() = previous >= end

    fun advance(sample: PlaybackState, nowMillis: Long): Int {
        val old = this.sample
        val nextEnd = sample.durationMs.takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())
            ?.toInt() ?: Int.MAX_VALUE
        val elapsed = if (sample.isPlaying) {
            (nowMillis - sample.sampledAtMillis).coerceAtLeast(0L)
        } else {
            0L
        }
        val speed = sample.playbackSpeed.toDouble()
        val advance = elapsed * speed
        val reported = (sample.positionMs + advance).coerceIn(0.0, nextEnd.toDouble())
        val predicted = (if (sample.isPlaying && old != null &&
            (!old.isPlaying || old.playbackSpeed != sample.playbackSpeed)
        ) {
            estimate(nowMillis - elapsed) + advance
        } else {
            estimate(nowMillis)
        }).coerceAtLeast(previous.toDouble()).coerceAtMost(nextEnd.toDouble())

        // WHY: a loop or track change can publish its event before its first position sample, which looks like an illegal rewind unless the end-to-start case is allowed through
        val window = minOf(1_000L, sample.durationMs / 4)
        val restarted =
            sample.durationMs > 0L &&
                window > 0L &&
                previous.toLong() >= sample.durationMs - window &&
                reported <= window

        val jump = old == null || old.discontinuity != sample.discontinuity || restarted ||
            reported - predicted > 1000.0
        this.sample = sample
        end = nextEnd
        anchorTime = nowMillis
        anchorPosition = when {
            jump -> reported
            !sample.isPlaying -> maxOf(previous.toDouble(), reported).coerceAtMost(end.toDouble())
            else -> predicted
        }
        if (jump) previous = anchorPosition.toInt()
        error = if (sample.isPlaying) reported - anchorPosition else 0.0
        // WHY: paying down jitter over at least 500ms keeps the sweep continuous instead of jumping to each sample
        val maxCorrectionPerMillis = speed.coerceAtLeast(0.01) * 0.12
        correctionMillis = maxOf(500.0, abs(error) / maxCorrectionPerMillis)
        return positionAt(nowMillis)
    }

    fun positionAt(nowMillis: Long): Int {
        previous = maxOf(previous, estimate(nowMillis).toInt()).coerceAtMost(end)
        return previous
    }

    private fun estimate(nowMillis: Long): Double {
        val current = sample ?: return anchorPosition
        if (!current.isPlaying) return anchorPosition
        val elapsed = (nowMillis - anchorTime).coerceAtLeast(0L)
        val correction = error * (elapsed / correctionMillis).coerceAtMost(1.0)
        return anchorPosition + elapsed * current.playbackSpeed.toDouble() + correction
    }
}
