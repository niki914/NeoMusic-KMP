package com.niki914.neomusic.lyrics.core.model.karaoke.mapper

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeAlignment
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeLine
import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.core.model.synced.SyncedLine

fun SyncedLine.toKaraokeLine(): KaraokeLine {
    return KaraokeLine.MainKaraokeLine(
        syllables = listOf(
            KaraokeSyllable(
                this.content,
                this.start,
                this.end
            )
        ),
        translation = this.translation,
        alignment = KaraokeAlignment.Unspecified,
        start = this.start,
        end = this.end
    )
}
