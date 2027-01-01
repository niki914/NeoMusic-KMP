package com.niki914.neomusic.lyrics.ui.profile

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.ui.internal.text.*

data class ProfileTiming(
    val start: Int,
    val end: Int,
    val left: Float,
    val right: Float,
    val sourceRange: TextRange? = null,
    val syllable: KaraokeSyllable? = null,
)

data class ProfileTextUnit(
    val layout: TextLayoutResult,
    val left: Float,
    val right: Float,
    val start: Int,
    val end: Int,
    val phonetic: String? = null,
    val timing: List<ProfileTiming> = listOf(ProfileTiming(start, end, 0f, right - left)),
    val sourceStart: Int = start,
    val breakBefore: Boolean = false,
    val animation: ProfileAnimationUnit = ProfileAnimationUnit(sourceStart, end),

    val sourceRange: TextRange? = null,
) {
    val width = right - left
    val height = layout.size.height.toFloat()
    val baseline = layout.firstBaseline
}
