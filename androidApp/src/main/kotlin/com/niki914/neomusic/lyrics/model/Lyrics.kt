package com.niki914.neomusic.lyrics.model

import kotlinx.serialization.Serializable

enum class LyricsSource {

    APPLE_MUSIC,

    QQ,

    AMLL_TTML_DB,

    NETEASE,
}

enum class SyncLevel {

    SYLLABLE,

    LINE,

    PLAIN,
}

@Serializable
data class LyricSyllable(
    val text: String,
    val startMs: Long,
    val endMs: Long,

    val ruby: List<LyricRuby> = emptyList(),

    val obscene: Boolean = false,
)

@Serializable
data class LyricRuby(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

@Serializable
data class LyricTranslatedText(
    val text: String,
    val language: String? = null,
)

@Serializable
data class LyricBackground(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val syllables: List<LyricSyllable> = emptyList(),
    val translations: List<LyricTranslatedText> = emptyList(),
    val romanizations: List<LyricTranslatedText> = emptyList(),
)

@Serializable
data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,

    val syllables: List<LyricSyllable> = emptyList(),
    val translations: List<LyricTranslatedText> = emptyList(),
    val romanizations: List<LyricTranslatedText> = emptyList(),
    val background: LyricBackground? = null,

    val isDuet: Boolean = false,

    val isBackground: Boolean = false,
)

@Serializable
data class LyricMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val isrc: String? = null,
    val durationMs: Long? = null,
    val language: String? = null,
    val songwriters: List<String> = emptyList(),

    val platformIds: Map<String, List<String>> = emptyMap(),

    val extra: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class Lyrics(
    val source: LyricsSource,
    val lines: List<LyricLine>,
    val syncLevel: SyncLevel,
    val metadata: LyricMetadata = LyricMetadata(),

    val instrumental: Boolean = false,
) {
    companion object {

        const val MAX_TIMESTAMP_MS: Long = 999L * 60_000 + 59_000 + 999
    }
}
