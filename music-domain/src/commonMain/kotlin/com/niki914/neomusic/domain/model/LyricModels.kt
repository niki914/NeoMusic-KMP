package com.niki914.neomusic.domain.model

data class RawLyrics(
    val original: String,
    val translation: String,
    val timingChecked: Boolean? = null,
    val timingVersion: Int? = null,
) {
    companion object {
        const val CURRENT_TIMING_VERSION = 3
    }
}

data class LyricWord(val text: String, val startSeconds: Double, val endSeconds: Double)

data class LyricLine(
    val id: Int,
    val timeSeconds: Double,
    val text: String,
    val translation: String = "",
    val words: List<LyricWord> = emptyList(),
)

enum class LyricAugmentedClock { ORIGINAL_LRC, STANDALONE_YRC }

data class AugmentedLyrics(val text: String, val clock: LyricAugmentedClock)

data class LyricDocument(
    val lines: List<LyricLine> = emptyList(),
    val plainText: String = "",
    val source: String = "",
) {
    val isEmpty: Boolean
        get() = if (lines.isEmpty()) plainText.isBlank()
        else lines.all { it.text.isBlank() && it.translation.isBlank() }
    val hasWordTimings: Boolean get() = lines.any { it.words.isNotEmpty() }
    val hasTranslation: Boolean get() = lines.any { it.translation.isNotBlank() }

    companion object {
        const val STORED_TRANSLATION_MARKER = "[neomusic:translation]"
    }
}
