package com.niki914.neomusic.playback

import kotlin.math.abs
import kotlin.math.exp

class AudioSpectrumSmoother(initial: AudioSpectrum = AudioSpectrum.Silence) {
    private var current = initial

    fun update(target: AudioSpectrum, elapsedNanos: Long): AudioSpectrum {
        if (elapsedNanos <= 0L) return current
        val elapsedSeconds = elapsedNanos / 1_000_000_000.0
        // WHY: coefficients derive from real elapsed time so refresh rate and main-thread scheduling cannot change smoothing strength
        val attack = (1.0 - exp(-elapsedSeconds / AttackSeconds)).toFloat()
        val release = (1.0 - exp(-elapsedSeconds / ReleaseSeconds)).toFloat()
        fun smooth(previous: Float, next: Float): Float {
            val fraction = if (next > previous) attack else release
            val value = previous + (next - previous) * fraction
            return if (abs(next - value) < 0.0001f) next else value
        }
        current = AudioSpectrum(
            FloatArray(AudioSpectrum.BAND_COUNT) { smooth(current.bands[it], target.bands[it]) },
        )
        return current
    }

    fun reset() {
        current = AudioSpectrum.Silence
    }

    private companion object {
        const val AttackSeconds = 0.065
        const val ReleaseSeconds = 0.180
    }
}
