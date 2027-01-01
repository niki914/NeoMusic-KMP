package com.niki914.neomusic.lyrics.ui.internal.scene

import com.niki914.neomusic.lyrics.ui.internal.playback.LyricsPlaybackTimeline
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics
import com.niki914.neomusic.lyrics.ui.internal.rendering.LyricsRenderResources

internal class LyricsScene(
    val lyrics: PreparedLyrics,
    val timeline: LyricsPlaybackTimeline,
    val resources: LyricsRenderResources,
    val items: LyricsItemMapping,
)
