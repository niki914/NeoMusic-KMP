package com.niki914.neomusic.lyrics.ui.profile

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.ui.internal.text.*

object ArabicProfile : WordLevelLyricsProfile() {
    override fun matches(syllable: KaraokeSyllable): Boolean =
        syllable.content.any {
            it.code in 0x0600..0x06FF ||
                it.code in 0x0750..0x077F ||
                it.code in 0x0870..0x089F ||
                it.code in 0x08A0..0x08FF ||
                it.code in 0xFB50..0xFDFF ||
                it.code in 0xFE70..0xFEFF
        }
}
