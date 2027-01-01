package com.niki914.neomusic.lyrics.ui.internal.scene

import com.niki914.neomusic.lyrics.core.model.SyncedLyrics
import com.niki914.neomusic.lyrics.ui.internal.playback.LyricsPlaybackTimeline
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLyrics

internal class LyricsSession(
    source: SyncedLyrics,
    val lyrics: PreparedLyrics
) {
    val timeline = LyricsPlaybackTimeline(source, lyrics)
    val items = LyricsItemMapping(lyrics)
}
