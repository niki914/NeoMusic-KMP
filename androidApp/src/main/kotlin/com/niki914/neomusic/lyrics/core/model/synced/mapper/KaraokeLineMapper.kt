package com.niki914.neomusic.lyrics.core.model.synced.mapper

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeLine
import com.niki914.neomusic.lyrics.core.model.karaoke.mapper.contentToString
import com.niki914.neomusic.lyrics.core.model.synced.SyncedLine

fun KaraokeLine.toSyncedLine(): SyncedLine {
    return SyncedLine(
        content = this.syllables.contentToString().trim(),
        translation = this.translation,
        start = this.start,
        end = this.end
    )
}
