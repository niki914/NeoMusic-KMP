package com.niki914.neomusic.data.model

enum class PreviousTrackBehavior(
    val displayName: String,
    internal val maxSeekToPreviousPositionMs: Long,
) {
    // WHY: 3000L mirrors Media3 C.DEFAULT_MAX_SEEK_TO_PREVIOUS_POSITION_MS while keeping the model free of Android/Media3 types
    RestartCurrent("优先重播当前歌曲", 3_000L),

    // WHY: Media3 switches to the previous track while position <= threshold; zero forces restart after playback starts
    PreviousTrack("直接切换", Long.MAX_VALUE),
}
