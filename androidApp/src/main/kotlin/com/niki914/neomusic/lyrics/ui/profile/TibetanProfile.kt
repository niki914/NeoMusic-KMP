package com.niki914.neomusic.lyrics.ui.profile

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.ui.internal.text.*

object TibetanProfile : WordLevelLyricsProfile() {
    override fun matches(syllable: KaraokeSyllable): Boolean =
        syllable.content.any { it.code in 0x0F00..0x0FFF }
}
