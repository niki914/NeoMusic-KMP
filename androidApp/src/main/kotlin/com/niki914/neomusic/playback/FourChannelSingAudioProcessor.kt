package com.niki914.neomusic.playback

import android.util.Log // githooks:ignore log-api
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

// WHY: accompaniment streams carry accL/accR/vocL/vocR; normal 2ch streams bypass via NOT_SET so the chain pays nothing
@UnstableApi
class FourChannelSingAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var targetVocalLevel: Float = 1f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(0f, 1f) else 1f
        }

    private var smoothedVocalLevel = 1f
    private var sampleRate = 44_100

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate
        smoothedVocalLevel = targetVocalLevel
        val active = inputAudioFormat.channelCount == 4 &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
        Log.i("FourChannelSing", "onConfigure channels=${inputAudioFormat.channelCount} sampleRate=$sampleRate encoding=${inputAudioFormat.encoding} active=$active") // githooks:ignore log-api
        return if (active) {
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding)
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        smoothedVocalLevel = targetVocalLevel
    }

    override fun onReset() {
        smoothedVocalLevel = targetVocalLevel
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val source = inputBuffer.duplicate().order(inputBuffer.order())
        if (outputAudioFormat == AudioProcessor.AudioFormat.NOT_SET) {
            replaceOutputBuffer(size).put(inputBuffer).flip()
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val encoding = inputAudioFormat.encoding
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> {
                replaceOutputBuffer(size).put(inputBuffer).flip()
                inputBuffer.position(inputBuffer.limit())
                return
            }
        }
        val frames = size / (4 * bytesPerSample)
        // WHY: 0.003/frame at 44.1kHz (~7.5ms tau, zipper-free) scaled by rate keeps the same time constant
        val alpha = if (sampleRate > 0) {
            (0.003f * 44_100f / sampleRate).coerceIn(0.0005f, 0.05f)
        } else {
            0.003f
        }
        val target = targetVocalLevel
        when (encoding) {
            C.ENCODING_PCM_FLOAT -> {
                val output = replaceOutputBuffer(frames * 2 * bytesPerSample).order(ByteOrder.nativeOrder())
                repeat(frames) {
                    val accL = source.float
                    val accR = source.float
                    val vocL = source.float
                    val vocR = source.float
                    smoothedVocalLevel += (target - smoothedVocalLevel) * alpha
                    output.putFloat((accL + smoothedVocalLevel * vocL).coerceIn(-1f, 1f))
                    output.putFloat((accR + smoothedVocalLevel * vocR).coerceIn(-1f, 1f))
                }
                output.flip()
            }
            C.ENCODING_PCM_16BIT -> {
                val output = replaceOutputBuffer(frames * 2 * bytesPerSample).order(ByteOrder.nativeOrder())
                repeat(frames) {
                    val accL = source.short.toInt()
                    val accR = source.short.toInt()
                    val vocL = source.short.toInt()
                    val vocR = source.short.toInt()
                    smoothedVocalLevel += (target - smoothedVocalLevel) * alpha
                    val outL = (accL + smoothedVocalLevel * vocL).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    val outR = (accR + smoothedVocalLevel * vocR).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    output.putShort(outL.toShort())
                    output.putShort(outR.toShort())
                }
                output.flip()
            }
            C.ENCODING_PCM_24BIT -> {
                val output = replaceOutputBuffer(frames * 2 * bytesPerSample).order(ByteOrder.nativeOrder())
                // WHY: 24-bit has no ByteBuffer accessor; assemble LE bytes and sign-extend bit 23
                fun readPcm24(): Int {
                    val raw = (source.get().toInt() and 0xff) or
                        ((source.get().toInt() and 0xff) shl 8) or
                        ((source.get().toInt() and 0xff) shl 16)
                    return if (raw and 0x800000 != 0) raw - 0x1000000 else raw
                }
                fun putPcm24(value: Int) {
                    output.put((value and 0xff).toByte())
                    output.put(((value shr 8) and 0xff).toByte())
                    output.put(((value shr 16) and 0xff).toByte())
                }
                repeat(frames) {
                    val accL = readPcm24()
                    val accR = readPcm24()
                    val vocL = readPcm24()
                    val vocR = readPcm24()
                    smoothedVocalLevel += (target - smoothedVocalLevel) * alpha
                    putPcm24((accL + smoothedVocalLevel * vocL).toInt().coerceIn(-8388608, 8388607))
                    putPcm24((accR + smoothedVocalLevel * vocR).toInt().coerceIn(-8388608, 8388607))
                }
                output.flip()
            }
            C.ENCODING_PCM_32BIT -> {
                val output = replaceOutputBuffer(frames * 2 * bytesPerSample).order(ByteOrder.nativeOrder())
                repeat(frames) {
                    val accL = source.int
                    val accR = source.int
                    val vocL = source.int
                    val vocR = source.int
                    smoothedVocalLevel += (target - smoothedVocalLevel) * alpha
                    // WHY: Double avoids Float's 24-bit mantissa rounding large 32-bit samples before clamping
                    val outL = (accL.toDouble() + smoothedVocalLevel.toDouble() * vocL.toDouble())
                        .toLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                    val outR = (accR.toDouble() + smoothedVocalLevel.toDouble() * vocR.toDouble())
                        .toLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                    output.putInt(outL)
                    output.putInt(outR)
                }
                output.flip()
            }
            else -> Unit
        }
        // WHY: Media3 treats unadvanced input as unconsumed and re-feeds it, corrupting the stream into noise
        inputBuffer.position(inputBuffer.position() + frames * 4 * bytesPerSample)
    }
}
