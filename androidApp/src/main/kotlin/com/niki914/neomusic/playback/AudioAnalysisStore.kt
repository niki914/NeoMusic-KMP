package com.niki914.neomusic.playback

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class AudioAnalysisStore {
    private data class Sample(
        val powerLanes: FloatArray,
        val timestampNanos: Long,
        val spectrum: AudioSpectrum,
        val generation: Long,
    )

    private val listener = AtomicReference<((FloatArray, Long) -> Unit)?>(null)
    private val samples = ConcurrentLinkedQueue<Sample>()

    // WHY: lazy so unit tests can construct the store without a Looper; the ticker is the only consumer
    private val handler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private val spectrumListeners = mutableSetOf<(AudioSpectrum) -> Unit>()
    private val spectrumGeneration = AtomicLong()
    private var renderedGeneration = 0L
    private var previousSpectrum = AudioSpectrum.Silence
    private var nextSpectrum = AudioSpectrum.Silence
    private var renderedSpectrum = AudioSpectrum.Silence
    private val spectrumSmoother = AudioSpectrumSmoother()
    private var ticking = false
    private var previous = FloatArray(PowerLaneCount)
    private var next = FloatArray(PowerLaneCount)
    private var hasNext = false
    private var phaseNanos = 0L
    private var lastTickNanos = 0L

    private val ticker = object : Runnable {
        override fun run() {
            val callback = listener.get()
            if (callback == null && spectrumListeners.isEmpty()) {
                ticking = false
                lastTickNanos = 0L
                return
            }
            val generation = spectrumGeneration.get()
            if (renderedGeneration != generation) {
                renderedGeneration = generation
                previousSpectrum = AudioSpectrum.Silence
                nextSpectrum = AudioSpectrum.Silence
                renderedSpectrum = AudioSpectrum.Silence
                spectrumSmoother.reset()
                hasNext = false
                phaseNanos = 0L
            }
            val now = System.nanoTime()
            val elapsed = if (lastTickNanos == 0L) {
                TickIntervalNanos
            } else {
                (now - lastTickNanos).coerceIn(1_000_000L, 100_000_000L)
            }
            lastTickNanos = now

            if (!hasNext) {
                val first = pollCurrentSample()
                if (first != null) {
                    previous = first.powerLanes
                    next = first.powerLanes
                    previousSpectrum = first.spectrum
                    nextSpectrum = first.spectrum
                    hasNext = true
                    phaseNanos = 0L
                }
            }
            // WHY: an empty queue after a PCM flush is a pause in samples, not a silent beat, so the last frame holds
            if (hasNext) {
                phaseNanos += elapsed
                while (phaseNanos >= WindowIntervalNanos) {
                    phaseNanos -= WindowIntervalNanos
                    previous = next
                    previousSpectrum = nextSpectrum
                    val sample = pollCurrentSample()
                    if (sample == null) {
                        next = previous
                        break
                    }
                    next = sample.powerLanes
                    nextSpectrum = sample.spectrum
                }
                val mix = (phaseNanos.toFloat() / WindowIntervalNanos).coerceIn(0f, 1f)
                callback?.invoke(
                    FloatArray(PowerLaneCount) { previous[it] + (next[it] - previous[it]) * mix },
                    renderedGeneration,
                )
                renderedSpectrum = spectrumSmoother.update(
                    previousSpectrum.interpolate(nextSpectrum, mix),
                    elapsed,
                )
            }
            spectrumListeners.toList().forEach { it(renderedSpectrum) }
            handler.postDelayed(this, TickMs)
        }
    }

    fun setListener(callback: ((FloatArray, Long) -> Unit)?) {
        listener.set(callback)
        updateTicker()
    }

    internal fun addSpectrumListener(callback: (AudioSpectrum) -> Unit) {
        spectrumListeners.add(callback)
        callback(
            if (renderedGeneration == spectrumGeneration.get()) {
                renderedSpectrum
            } else {
                AudioSpectrum.Silence
            },
        )
        updateTicker()
    }

    internal fun removeSpectrumListener(callback: (AudioSpectrum) -> Unit) {
        spectrumListeners.remove(callback)
        updateTicker()
    }

    fun resetSpectrum() {
        samples.clear()
        spectrumGeneration.incrementAndGet()
    }

    fun publish(
        powerLanes: FloatArray,
        timestampNanos: Long = System.nanoTime(),
        spectrum: AudioSpectrum = AudioSpectrum.Silence,
    ) {
        val lanes = FloatArray(PowerLaneCount) {
            powerLanes.getOrElse(it) { 0f }.coerceIn(0f, 1f)
        }
        samples.add(Sample(lanes, timestampNanos, spectrum, spectrumGeneration.get()))
        // WHY: dropping only the oldest samples bounds latency when the render clock stalls
        while (samples.size > MaxBufferedSamples) samples.poll()
    }

    private fun pollCurrentSample(): Sample? {
        while (true) {
            val sample = samples.poll() ?: return null
            if (sample.generation == renderedGeneration) return sample
        }
    }

    private fun updateTicker() {
        val active = listener.get() != null || spectrumListeners.isNotEmpty()
        if (active == ticking) return
        ticking = active
        handler.removeCallbacks(ticker)
        samples.clear()
        previous = FloatArray(PowerLaneCount)
        next = FloatArray(PowerLaneCount)
        hasNext = false
        phaseNanos = 0L
        lastTickNanos = 0L
        previousSpectrum = AudioSpectrum.Silence
        nextSpectrum = AudioSpectrum.Silence
        renderedSpectrum = AudioSpectrum.Silence
        spectrumSmoother.reset()
        if (active) handler.post(ticker)
    }

    private companion object {
        const val PowerLaneCount = 4
        const val TickMs = 16L
        const val TickIntervalNanos = 16_000_000L
        const val WindowIntervalNanos = 16_666_667L
        const val MaxBufferedSamples = 96
    }
}
