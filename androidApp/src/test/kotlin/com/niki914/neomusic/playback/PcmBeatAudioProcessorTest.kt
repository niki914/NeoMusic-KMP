package com.niki914.neomusic.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmBeatAudioProcessorTest {

    private fun processor(sampleRate: Int, encoding: Int = C.ENCODING_PCM_FLOAT): PcmBeatAudioProcessor {
        val processor = PcmBeatAudioProcessor(AudioAnalysisStore())
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 1, encoding))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        return processor
    }

    private fun feedFloat(processor: PcmBeatAudioProcessor, samples: FloatArray) {
        val buffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.nativeOrder())
        samples.forEach { buffer.putFloat(it) }
        buffer.flip()
        processor.queueInput(buffer)
    }

    private fun feedPcm16(processor: PcmBeatAudioProcessor, samples: FloatArray) {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { buffer.putShort((it * 32767f).toInt().toShort()) }
        buffer.flip()
        processor.queueInput(buffer)
    }

    private fun sine(sampleRate: Int, frequencyHz: Double, count: Int = 8192): FloatArray =
        FloatArray(count) { index ->
            (0.9 * sin(2.0 * PI * frequencyHz * index / sampleRate)).toFloat()
        }

    @Test
    fun silenceProducesZeroBands() {
        for (sampleRate in listOf(44_100, 48_000)) {
            val processor = processor(sampleRate)
            feedFloat(processor, FloatArray(4096))
            assertEquals(AudioSpectrum.Silence, processor.lastSpectrum)
            assertTrue(processor.lastPowerLanes.all { it == 0f })
        }
    }

    @Test
    fun bassSinePeaksInBandZero() {
        for (sampleRate in listOf(44_100, 48_000)) {
            val processor = processor(sampleRate)
            feedFloat(processor, sine(sampleRate, 100.0))
            val bands = processor.lastSpectrum.bands
            assertTrue("rate=$sampleRate bands=${bands.toList()}", bands[0] > 0.1f)
            assertEquals("rate=$sampleRate", 0, bands.indices.maxByOrNull { bands[it] })
            assertEquals(4, processor.lastPowerLanes.size)
            assertTrue(processor.lastPowerLanes.all { it in 0f..1f })
        }
    }

    @Test
    fun midHighSinePeaksInBandThree() {
        for (sampleRate in listOf(44_100, 48_000)) {
            val processor = processor(sampleRate)
            feedFloat(processor, sine(sampleRate, 2_000.0))
            val bands = processor.lastSpectrum.bands
            assertEquals("rate=$sampleRate bands=${bands.toList()}", 3, bands.indices.maxByOrNull { bands[it] })
            assertTrue(bands[3] > 0.1f)
        }
    }

    @Test
    fun pcm16BassSinePeaksInBandZero() {
        val processor = processor(44_100, C.ENCODING_PCM_16BIT)
        feedPcm16(processor, sine(44_100, 100.0))
        val bands = processor.lastSpectrum.bands
        assertEquals(0, bands.indices.maxByOrNull { bands[it] })
    }

    @Test
    fun resetClearsSpectrumState() {
        val processor = processor(44_100)
        feedFloat(processor, sine(44_100, 100.0))
        assertTrue(processor.lastSpectrum != AudioSpectrum.Silence)
        processor.reset()
        assertEquals(AudioSpectrum.Silence, processor.lastSpectrum)
        assertTrue(processor.lastPowerLanes.all { it == 0f })
        feedFloat(processor, FloatArray(4096))
        assertEquals(AudioSpectrum.Silence, processor.lastSpectrum)
    }

    @Test
    fun outputPassesInputThroughUnmodified() {
        val processor = processor(48_000)
        val samples = sine(48_000, 440.0, count = 1024)
        feedFloat(processor, samples)
        val output = processor.getOutput()
        val floats = FloatArray(samples.size) { output.float }
        assertTrue(samples.contentEquals(floats))
    }

    @Test
    fun moderateBassProducesStrongUnifiedBeatPulseLanes() {
        val processor = processor(48_000)
        val moderateBass = FloatArray(8192) { index ->
            (0.35 * sin(2.0 * PI * 90.0 * index / 48_000)).toFloat()
        }
        feedFloat(processor, moderateBass)
        val lanes = processor.lastPowerLanes
        assertEquals(4, lanes.size)
        assertTrue("expected unified strong beat pulse, got ${lanes.toList()}", lanes[0] > 0.5f)
        assertTrue(lanes.all { it == lanes[0] })
    }
}
