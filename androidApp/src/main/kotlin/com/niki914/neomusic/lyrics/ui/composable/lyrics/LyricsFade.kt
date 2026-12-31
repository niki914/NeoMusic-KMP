package com.niki914.neomusic.lyrics.ui.composable.lyrics

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
sealed interface LyricsFade {
    data class Fixed(val length: Dp) : LyricsFade {
        init { require(length.value.isFinite() && length >= 0.dp) }
    }

    data class Fraction(val fraction: Float) : LyricsFade {
        init { require(fraction.isFinite() && fraction in 0f..1f) }
    }

    data class ToAnchor(val inset: Dp = 0.dp) : LyricsFade {
        init { require(inset.value.isFinite() && inset >= 0.dp) }
    }
}
