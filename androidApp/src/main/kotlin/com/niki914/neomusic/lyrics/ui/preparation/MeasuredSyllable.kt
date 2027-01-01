package com.niki914.neomusic.lyrics.ui.preparation

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeSyllable
import com.niki914.neomusic.lyrics.ui.profile.ProfileAnimationUnit

data class MeasuredSyllable(
    val source: KaraokeSyllable,
    val textStart: Int,
    val textEnd: Int,
    val animation: ProfileAnimationUnit,
)
