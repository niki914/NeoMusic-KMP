package com.niki914.neomusic.lyrics.ui.profile

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.ui.internal.text.*

object GreekProfile : WordLevelLyricsProfile() {
    override fun matches(syllable: KaraokeSyllable): Boolean =
        syllable.content.any { it.code in 0x0370..0x03FF || it.code in 0x1F00..0x1FFF }
}
