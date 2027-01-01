package com.niki914.neomusic.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@UnstableApi
class PcmBeatAudioProcessor(
    private val output: AudioAnalysisStore,
) : BaseAudioProcessor() {
    private val ring = FloatArray(FftSize)
    private val window = DoubleArray(FftSize) { index ->
        // WHY: periodic Hann matches the iOS reference; the symmetric form shifts every band edge calibration
        0.5 - 0.5 * cos(2.0 * PI * index / FftSize)
    }
    private val real = DoubleArray(FftSize)
    private val imaginary = DoubleArray(FftSize)
    private val history = DoubleArray(3 * InternalBands)
    private val slow = DoubleArray(InternalBands)

    private var beatPeak = BeatPeakFloor
    private var prevBeatEnergy = 0.0
    private var beatEnvelope = 0.0
    private var writeIndex = 0
    private var totalFilled = 0
    private var sinceHop = 0
    private var hop = 735
    private var stepDt = 1.0 / 60.0
    private var sampleRate = 44_100
    private var channels = 1
    private var encoding = C.ENCODING_PCM_16BIT
    private var channelIndex = 0
    private var channelSum = 0f

    internal var lastSpectrum: AudioSpectrum = AudioSpectrum.Silence
        private set
    internal var lastPowerLanes: FloatArray = FloatArray(4)
        private set

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> Unit
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(1)
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        encoding = inputAudioFormat.encoding
        configureRate()
        resetAnalysisState()
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val source = inputBuffer.duplicate().order(inputBuffer.order())
        analyzePcm(source)
        replaceOutputBuffer(size).put(inputBuffer).flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        resetAnalysisState()
        output.resetSpectrum()
    }

    override fun onReset() {
        resetAnalysisState()
        output.resetSpectrum()
    }

    private fun configureRate() {
        hop = (sampleRate / 60.0).roundToInt().coerceIn(1, FftSize)
        stepDt = hop.toDouble() / sampleRate
    }

    private fun resetAnalysisState() {
        ring.fill(0f)
        history.fill(0.0)
        slow.fill(0.0)
        beatPeak = BeatPeakFloor
        prevBeatEnergy = 0.0
        beatEnvelope = 0.0
        writeIndex = 0
        totalFilled = 0
        sinceHop = 0
        channelIndex = 0
        channelSum = 0f
        lastSpectrum = AudioSpectrum.Silence
        lastPowerLanes = FloatArray(4)
    }

    private fun analyzePcm(buffer: ByteBuffer) {
        while (buffer.hasRemaining()) {
            val value = when (encoding) {
                C.ENCODING_PCM_16BIT -> buffer.short / 32768f
                C.ENCODING_PCM_FLOAT -> buffer.float.coerceIn(-1f, 1f)
                else -> return
            }
            channelSum += value
            channelIndex++
            if (channelIndex == channels) {
                pushMono(channelSum / channels)
                channelSum = 0f
                channelIndex = 0
            }
        }
    }

    private fun pushMono(mono: Float) {
        ring[writeIndex] = mono
        writeIndex++
        if (writeIndex == FftSize) writeIndex = 0
        if (totalFilled < FftSize) {
            totalFilled++
            if (totalFilled == FftSize) {
                analyzeWindow()
                sinceHop = 0
            }
        } else {
            sinceHop++
            if (sinceHop >= hop) {
                analyzeWindow()
                sinceHop -= hop
            }
        }
    }

    private fun analyzeWindow() {
        for (index in 0 until FftSize) {
            real[index] = ring[(writeIndex + index) % FftSize] * window[index]
            imaginary[index] = 0.0
        }
        fft(real, imaginary)
        imaginary[0] = 0.0

        val binWidth = sampleRate.toDouble() / FftSize
        val row = DoubleArray(InternalBands)
        var band = 0
        for (bin in 1 until HalfFft) {
            val frequency = bin * binWidth
            if (frequency < BandEdgesHz[0]) continue
            if (frequency > BandEdgesHz[InternalBands]) break
            while (band + 1 < InternalBands && frequency >= BandEdgesHz[band + 1]) band++
            val magnitude = sqrt(real[bin] * real[bin] + imaginary[bin] * imaginary[bin])
            row[band] += magnitude / HalfFft
        }

        val clampedDt = stepDt.coerceIn(0.001, 0.2)
        val slowAlpha = 1.0 - exp(-clampedDt / SlowTau)
        val calibrated = DoubleArray(InternalBands)
        for (index in 0 until InternalBands) {
            val coarse = row[index] * MagnitudeFactor / WindowCalibration[index]
            val value = clamp01((coarse * Gains[index]).coerceAtLeast(0.0).pow(Exponents[index]))
            slow[index] += (value - slow[index]) * slowAlpha

            val smoothed = ReferenceKernel[0] * history[index] +
                ReferenceKernel[1] * history[InternalBands + index] +
                ReferenceKernel[2] * history[2 * InternalBands + index]
            val rise = (value - smoothed).coerceAtLeast(0.0)
            val gate = clamp01(1.0 - slow[index] / GateLow)
            val amount = Punch[index] * gate + PunchBase
            val shape = clamp01((rise - DeadbandLow) / (DeadbandHigh - DeadbandLow))
            calibrated[index] = clamp01(value + amount * rise * shape)
            history[2 * InternalBands + index] = history[InternalBands + index]
            history[InternalBands + index] = history[index]
            history[index] = value
        }

        val spectrum = AudioSpectrum(
            FloatArray(AudioSpectrum.BAND_COUNT) { bandIndex ->
                val internal = when (bandIndex) {
                    0 -> maxOf(calibrated[0], calibrated[1])
                    else -> calibrated[bandIndex + 1]
                }
                internal.toFloat()
            },
        )
        val pulse = updateBeatPulse(calibrated, clampedDt)
        // WHY: PearMesh rotation shader scales solely by uImageScales.x and squares lanePower, so broadcast a unified beat pulse across all 4 lanes like Cirro
        val lanes = floatArrayOf(pulse, pulse, pulse, pulse)
        lastSpectrum = spectrum
        lastPowerLanes = lanes
        output.publish(lanes, spectrum = spectrum)
    }

    private fun updateBeatPulse(calibrated: DoubleArray, dt: Double): Float {
        val bass = maxOf(calibrated[0], calibrated[1])
        val rawEnergy = 0.55 * bass + 0.30 * calibrated[2] + 0.15 * calibrated[3]
        if (rawEnergy <= BeatSilenceFloor) {
            prevBeatEnergy = 0.0
            val decayAlpha = 1.0 - exp(-dt / BeatReleaseTau)
            beatEnvelope *= (1.0 - decayAlpha)
            if (beatEnvelope < 1e-4) beatEnvelope = 0.0
            return clamp01(beatEnvelope).toFloat()
        }
        val peakDecay = 1.0 - exp(-dt / BeatPeakDecayTau)
        beatPeak = if (rawEnergy > beatPeak) {
            beatPeak + (rawEnergy - beatPeak) * BeatPeakAttack
        } else {
            maxOf(BeatPeakFloor, beatPeak + (rawEnergy - beatPeak) * peakDecay)
        }
        val normalized = clamp01(rawEnergy / beatPeak).pow(BeatGamma)
        val onset = (rawEnergy - prevBeatEnergy).coerceAtLeast(0.0) * BeatOnsetBoost
        prevBeatEnergy = rawEnergy
        val target = clamp01(normalized * BeatBodyWeight + onset)
        val tau = if (target > beatEnvelope) BeatAttackTau else BeatReleaseTau
        val alpha = 1.0 - exp(-dt / tau)
        beatEnvelope += (target - beatEnvelope) * alpha
        return clamp01(beatEnvelope).toFloat()
    }

    private fun fft(real: DoubleArray, imaginary: DoubleArray) {
        val size = real.size
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tmpReal = real[i]
                real[i] = real[j]
                real[j] = tmpReal
                val tmpImaginary = imaginary[i]
                imaginary[i] = imaginary[j]
                imaginary[j] = tmpImaginary
            }
        }
        var length = 2
        while (length <= size) {
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImaginary = sin(angle)
            var currentReal = 1.0
            var currentImaginary = 0.0
            for (start in 0 until length / 2) {
                var i = start
                while (i < size) {
                    val pair = i + length / 2
                    val twiddleReal = currentReal * real[pair] - currentImaginary * imaginary[pair]
                    val twiddleImaginary = currentReal * imaginary[pair] + currentImaginary * real[pair]
                    real[pair] = real[i] - twiddleReal
                    imaginary[pair] = imaginary[i] - twiddleImaginary
                    real[i] += twiddleReal
                    imaginary[i] += twiddleImaginary
                    i += length
                }
                val nextReal = currentReal * stepReal - currentImaginary * stepImaginary
                currentImaginary = currentReal * stepImaginary + currentImaginary * stepReal
                currentReal = nextReal
            }
            length = length shl 1
        }
    }

    private fun clamp01(value: Double): Double =
        if (value.isNaN() || value.isInfinite()) 0.0 else value.coerceIn(0.0, 1.0)

    private companion object {
        const val FftSize = 2048
        const val HalfFft = FftSize / 2
        const val InternalBands = 6
        const val MagnitudeFactor = 3.2659863237109042
        const val PunchBase = 1.05
        const val GateLow = 0.35
        const val SlowTau = 0.8
        const val DeadbandLow = 0.01
        const val DeadbandHigh = 0.06
        const val BeatSilenceFloor = 1e-4
        const val BeatPeakFloor = 0.32
        const val BeatPeakAttack = 0.30
        const val BeatPeakDecayTau = 2.4
        const val BeatGamma = 0.72
        const val BeatBodyWeight = 0.82
        const val BeatOnsetBoost = 2.4
        const val BeatAttackTau = 0.032
        const val BeatReleaseTau = 0.14
        val BandEdgesHz = doubleArrayOf(20.0, 81.0, 170.0, 527.0, 1500.0, 4500.0, 10000.0)
        val WindowCalibration = doubleArrayOf(1.828, 1.765, 1.324, 1.351, 1.369, 1.424)
        val Gains = doubleArrayOf(0.706, 0.706, 0.433, 0.433, 0.339, 0.300)
        val Exponents = doubleArrayOf(1.15, 0.85, 0.75, 0.85, 0.70, 0.75)
        val Punch = doubleArrayOf(3.45, 2.07, 3.45, 11.5, 1.38, 1.38)
        val ReferenceKernel = doubleArrayOf(0.5, 0.3, 0.2)
    }
}
