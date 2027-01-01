package com.niki914.neomusic.lyrics.ui.composable.list

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.sqrt

@Immutable
data class LyricsScrollChain(
    val stiffness: Float = 400f,
    val damping: Float = 20f,
    val coupling: Float = 0.35f,
    val distanceFalloff: Float = 0.05f,
    val minResponse: Float = 0.35f,
) {
    init {
        require(stiffness.isFinite() && stiffness in 1f..1000f)
        require(damping.isFinite() && damping in 1f..100f)
        require(coupling.isFinite() && coupling in 0f..0.95f)
        require(distanceFalloff.isFinite() && distanceFalloff in 0f..1f)
        require(minResponse.isFinite() && minResponse in 0.05f..1f)
    }

    companion object {

        const val MinDurationMillis = 198.7f

        const val MaxDurationMillis = 6280f

        fun of(durationMillis: Float, bounce: Float = 0f): LyricsScrollChain {
            require(durationMillis.isFinite() && durationMillis > 0f) {
                "Duration must be positive, was $durationMillis"
            }
            val stiffness =
                ((2.0 * PI / (durationMillis / 1000.0)).let { it * it }).toFloat()
            require(stiffness in 1f..1000f) {
                "durationMillis=$durationMillis 换算出的 stiffness=$stiffness 超出 init 的 " +
                        "1f..1000f，可用范围约 $MinDurationMillis..$MaxDurationMillis"
            }

            val ratio =
                (if (bounce >= 0f) 1f - bounce else 1f / (1f + bounce))
                    .coerceIn(1f / (2f * sqrt(stiffness)), 100f / (2f * sqrt(stiffness)))
            return LyricsScrollChain(
                stiffness = stiffness,
                damping = 2f * ratio * sqrt(stiffness),
            )
        }
    }
}
