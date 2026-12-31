package com.niki914.neomusic.lyrics.ui.composable.lyrics

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
sealed interface LyricsAnchor {

    data class Fixed(val offset: Dp) : LyricsAnchor {
        init {
            require(offset.value.isFinite() && offset >= 0.dp)
        }
    }

    data class Fraction(val fraction: Float) : LyricsAnchor {
        init {
            require(fraction.isFinite() && fraction in 0f..1f)
        }
    }
}
