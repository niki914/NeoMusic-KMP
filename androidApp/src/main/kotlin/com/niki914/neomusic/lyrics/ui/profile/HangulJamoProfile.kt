package com.niki914.neomusic.lyrics.ui.profile

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.ui.internal.text.*

object HangulJamoProfile : WordLevelLyricsProfile() {
    override fun matches(syllable: KaraokeSyllable): Boolean =
        syllable.content.any {
            it.code in 0x1100..0x11FF || it.code in 0xA960..0xA97F || it.code in 0xD7B0..0xD7FF
        }
}
