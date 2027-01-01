package com.niki914.neomusic.playback

class AudioSpectrum(val bands: FloatArray) {
    init {
        require(bands.size == BAND_COUNT) { "AudioSpectrum requires $BAND_COUNT bands" }
    }

    constructor(
        low: Float,
        lowMid: Float,
        mid: Float,
        highMid: Float,
        high: Float,
    ) : this(floatArrayOf(low, lowMid, mid, highMid, high))

    val low: Float get() = bands[0]
    val lowMid: Float get() = bands[1]
    val mid: Float get() = bands[2]
    val highMid: Float get() = bands[3]
    val high: Float get() = bands[4]

    operator fun get(index: Int): Float = bands[index]

    fun interpolate(other: AudioSpectrum, fraction: Float): AudioSpectrum {
        if (fraction <= 0f) return this
        if (fraction >= 1f) return other
        return AudioSpectrum(
            FloatArray(BAND_COUNT) { bands[it] + (other.bands[it] - bands[it]) * fraction },
        )
    }

    override fun equals(other: Any?): Boolean =
        other is AudioSpectrum && bands.contentEquals(other.bands)

    override fun hashCode(): Int = bands.contentHashCode()

    override fun toString(): String = bands.joinToString(prefix = "AudioSpectrum(", postfix = ")")

    companion object {
        const val BAND_COUNT = 5
        const val BandCount = 5
        val Silence = AudioSpectrum(FloatArray(BAND_COUNT))
    }
}
