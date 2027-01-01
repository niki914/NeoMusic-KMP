package com.niki914.neomusic.lyrics.ui.profile

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.ui.internal.text.*

object HebrewProfile : WordLevelLyricsProfile() {
    override fun matches(syllable: KaraokeSyllable): Boolean =
        syllable.content.any { it.code in 0x0590..0x05FF || it.code in 0xFB1D..0xFB4F }
}
