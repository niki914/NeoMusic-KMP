package com.niki914.neomusic.playback

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

// WHY: NetEase gain reaches +14.75 dB while peak often sits at 1.0, so BaseGain 1f leaves clipping headroom
private const val BaseGain = 1f

// WHY: Media3 GainProcessor accepts only 0f..1f, which cannot express positive NetEase gain
@UnstableApi
class LoudnessAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = true

    private val tracks = ConcurrentHashMap<String, Float>()

    private var gain = BaseGain
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    fun rememberTrack(key: String, gainDb: Double?, peak: Double?) {
        tracks[key] = linearGain(gainDb, peak)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val timeline = streamMetadata.timeline
        val periodUid = streamMetadata.periodUid
        val key = if (periodUid != null && timeline.getIndexOfPeriod(periodUid) != C.INDEX_UNSET) {
            timeline.getPeriodByUid(periodUid, period)
            val item = timeline.getWindow(period.windowIndex, window).mediaItem
            item.localConfiguration?.customCacheKey ?: item.mediaId
        } else {
            null
        }
        gain = key?.let { tracks[it] } ?: BaseGain
    }

    override fun onReset() {
        gain = BaseGain
    }

    // WHY: BaseAudioProcessor.isActive reflects configured output format and gates chain rebuilds in Media3
    override fun isActive(): Boolean = super.isActive()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> Unit
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val current = if (enabled) gain else 1f
        if (current == 1f) {
            replaceOutputBuffer(size).put(inputBuffer).flip()
            return
        }
        val output = replaceOutputBuffer(size)
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> while (inputBuffer.hasRemaining()) {
                val scaled = (inputBuffer.short * current).toInt()
                output.putShort(scaled.coerceIn(-32768, 32767).toShort())
            }

            C.ENCODING_PCM_FLOAT -> while (inputBuffer.hasRemaining()) {
                output.putFloat(inputBuffer.float * current)
            }
        }
        output.flip()
    }

    private companion object {
        fun linearGain(gainDb: Double?, peak: Double?): Float {
            var value = BaseGain * if (gainDb == null) 1.0 else 10.0.pow(gainDb / 20.0)
            if (peak != null && peak > 0.0) {
                // WHY: total gain beyond 1/peak pushes the output peak past 1.0 and clips
                value = minOf(value, 1.0 / peak)
            }
            return value.toFloat()
        }
    }
}
