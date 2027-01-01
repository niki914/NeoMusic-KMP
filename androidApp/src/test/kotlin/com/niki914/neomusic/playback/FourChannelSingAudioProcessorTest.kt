package com.niki914.neomusic.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FourChannelSingAudioProcessorTest {

    private fun configured(
        encoding: Int = C.ENCODING_PCM_FLOAT,
        channels: Int = 4,
        target: Float = 1f,
        sampleRate: Int = 44_100,
    ): FourChannelSingAudioProcessor = FourChannelSingAudioProcessor().also { processor ->
        processor.targetVocalLevel = target
        processor.configure(AudioProcessor.AudioFormat(sampleRate, channels, encoding))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun feedFloat(processor: FourChannelSingAudioProcessor, samples: FloatArray): ByteBuffer {
        val buffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.nativeOrder())
        samples.forEach { buffer.putFloat(it) }
        buffer.flip()
        processor.queueInput(buffer)
        return buffer
    }

    private fun feedShorts(processor: FourChannelSingAudioProcessor, samples: ShortArray): ByteBuffer {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { buffer.putShort(it) }
        buffer.flip()
        processor.queueInput(buffer)
        return buffer
    }

    private fun feedInts(processor: FourChannelSingAudioProcessor, samples: IntArray): ByteBuffer {
        val buffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.nativeOrder())
        samples.forEach { buffer.putInt(it) }
        buffer.flip()
        processor.queueInput(buffer)
        return buffer
    }

    private fun feedPcm24(processor: FourChannelSingAudioProcessor, samples: IntArray): ByteBuffer {
        val buffer = ByteBuffer.allocate(samples.size * 3).order(ByteOrder.nativeOrder())
        samples.forEach { sample ->
            buffer.put((sample and 0xff).toByte())
            buffer.put(((sample shr 8) and 0xff).toByte())
            buffer.put(((sample shr 16) and 0xff).toByte())
        }
        buffer.flip()
        processor.queueInput(buffer)
        return buffer
    }

    private fun readPcm24(buffer: ByteBuffer): Int {
        val raw = (buffer.get().toInt() and 0xff) or
            ((buffer.get().toInt() and 0xff) shl 8) or
            ((buffer.get().toInt() and 0xff) shl 16)
        return if (raw and 0x800000 != 0) raw - 0x1000000 else raw
    }

    private fun outputFloats(processor: FourChannelSingAudioProcessor, count: Int): FloatArray {
        val buffer = processor.getOutput()
        return FloatArray(count) { buffer.float }
    }

    private fun frame(accL: Float, accR: Float, vocL: Float, vocR: Float) =
        floatArrayOf(accL, accR, vocL, vocR)

    @Test
    fun twoChannelReturnsNotSetAndPassesThrough() {
        val processor = FourChannelSingAudioProcessor()
        val outputFormat = processor.configure(
            AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT),
        )
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, outputFormat)
        assertFalse(processor.isActive)
        val samples = floatArrayOf(0.25f, -0.5f, 0.75f, 0f)
        val input = feedFloat(processor, samples)
        assertEquals(0, input.remaining())
        assertTrue(samples.contentEquals(outputFloats(processor, samples.size)))
    }

    @Test
    fun fourChannelConfiguredToTwoChannels() {
        val processor = FourChannelSingAudioProcessor()
        for (encoding in listOf(C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT)) {
            val outputFormat = processor.configure(AudioProcessor.AudioFormat(48_000, 4, encoding))
            assertEquals(48_000, outputFormat.sampleRate)
            assertEquals(2, outputFormat.channelCount)
            assertEquals(encoding, outputFormat.encoding)
            assertTrue(processor.isActive)
        }
    }

    @Test
    fun floatMixingAtVocalLevels() {
        for (level in listOf(0f, 0.5f, 1f)) {
            val processor = configured(target = level)
            val input = feedFloat(processor, frame(0.2f, -0.1f, 0.4f, 0.3f))
            assertEquals(0, input.remaining())
            val out = outputFloats(processor, 2)
            assertEquals("level=$level L", 0.2f + level * 0.4f, out[0], 1e-6f)
            assertEquals("level=$level R", -0.1f + level * 0.3f, out[1], 1e-6f)
        }
    }

    @Test
    fun pcm16MixingAtVocalLevels() {
        for (level in listOf(0f, 0.5f, 1f)) {
            val processor = configured(encoding = C.ENCODING_PCM_16BIT, target = level)
            val input = feedShorts(processor, shortArrayOf(10_000, -5_000, 10_000, 20_000))
            assertEquals(0, input.remaining())
            val out = processor.getOutput()
            assertEquals("level=$level L", (10_000 + level * 10_000).toInt(), out.short.toInt())
            assertEquals("level=$level R", (-5_000 + level * 20_000).toInt(), out.short.toInt())
        }
    }

    @Test
    fun floatOutputClipsToUnitRange() {
        val processor = configured(target = 1f)
        val input = feedFloat(processor, frame(0.8f, -0.9f, 0.8f, -0.9f))
        assertEquals(0, input.remaining())
        val out = outputFloats(processor, 2)
        assertEquals(1f, out[0], 1e-6f)
        assertEquals(-1f, out[1], 1e-6f)
    }

    @Test
    fun pcm16OutputClipsToShortRange() {
        val processor = configured(encoding = C.ENCODING_PCM_16BIT, target = 1f)
        val input = feedShorts(processor, shortArrayOf(30_000, -30_000, 30_000, -30_000))
        assertEquals(0, input.remaining())
        val out = processor.getOutput()
        assertEquals(Short.MAX_VALUE.toInt(), out.short.toInt())
        assertEquals(Short.MIN_VALUE.toInt(), out.short.toInt())
    }

    @Test
    fun smoothingConvergesWithoutZipperJump() {
        val processor = configured(target = 1f)
        processor.targetVocalLevel = 0f
        val frames = 2_000
        val samples = FloatArray(frames * 4) { index -> if (index % 4 >= 2) 1f else 0f }
        val input = feedFloat(processor, samples)
        assertEquals(0, input.remaining())
        val out = outputFloats(processor, frames * 2)
        assertTrue("first frame should start near full vocal, was ${out[0]}", out[0] > 0.99f)
        assertTrue("last frame should converge to silence, was ${out[out.lastIndex]}", out[out.lastIndex] < 0.01f)
    }

    @Test
    fun flushResetsSmoothedLevelToTarget() {
        val processor = configured(target = 1f)
        processor.targetVocalLevel = 0f
        val priming = feedFloat(processor, FloatArray(10 * 4) { index -> if (index % 4 >= 2) 1f else 0f })
        assertEquals(0, priming.remaining())
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val input = feedFloat(processor, frame(0f, 0f, 1f, 1f))
        assertEquals(0, input.remaining())
        val out = outputFloats(processor, 2)
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(0f, out[1], 1e-6f)
    }

    @Test
    fun pcm24MixingAtVocalLevels() {
        for (level in listOf(0f, 0.5f, 1f)) {
            val processor = configured(encoding = C.ENCODING_PCM_24BIT, target = level)
            val input = feedPcm24(processor, intArrayOf(2_000_000, -2_000_000, 2_000_000, -1_000_000))
            assertEquals(0, input.remaining())
            val out = processor.getOutput()
            assertEquals("level=$level L", (2_000_000 + level * 2_000_000).toInt(), readPcm24(out))
            assertEquals("level=$level R", (-2_000_000 + level * -1_000_000).toInt(), readPcm24(out))
        }
    }

    @Test
    fun pcm24OutputClipsTo24BitRange() {
        val processor = configured(encoding = C.ENCODING_PCM_24BIT, target = 1f)
        val input = feedPcm24(processor, intArrayOf(8_000_000, -8_000_000, 8_000_000, -8_000_000))
        assertEquals(0, input.remaining())
        val out = processor.getOutput()
        assertEquals(8388607, readPcm24(out))
        assertEquals(-8388608, readPcm24(out))
    }

    @Test
    fun pcm32MixingAtVocalLevels() {
        for (level in listOf(0f, 0.5f, 1f)) {
            val processor = configured(encoding = C.ENCODING_PCM_32BIT, target = level)
            val input = feedInts(processor, intArrayOf(1_000_000_000, -1_000_000_000, 500_000_000, 250_000_000))
            assertEquals(0, input.remaining())
            val out = processor.getOutput()
            assertEquals("level=$level L", (1_000_000_000 + level * 500_000_000).toLong(), out.int.toLong())
            assertEquals("level=$level R", (-1_000_000_000 + level * 250_000_000).toLong(), out.int.toLong())
        }
    }

    @Test
    fun pcm32OutputClipsToIntRange() {
        val processor = configured(encoding = C.ENCODING_PCM_32BIT, target = 1f)
        val input = feedInts(processor, intArrayOf(2_000_000_000, -2_000_000_000, 2_000_000_000, -2_000_000_000))
        assertEquals(0, input.remaining())
        val out = processor.getOutput()
        assertEquals(Int.MAX_VALUE, out.int)
        assertEquals(Int.MIN_VALUE, out.int)
    }

    @Test
    fun targetVocalLevelIsClamped() {
        val processor = FourChannelSingAudioProcessor()
        processor.targetVocalLevel = 2f
        assertEquals(1f, processor.targetVocalLevel, 0f)
        processor.targetVocalLevel = -1f
        assertEquals(0f, processor.targetVocalLevel, 0f)
        processor.targetVocalLevel = Float.NaN
        assertEquals(1f, processor.targetVocalLevel, 0f)
    }
}
