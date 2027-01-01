package com.niki914.neomusic.lyrics.ui.profile

import com.niki914.neomusic.lyrics.ui.internal.text.*

data class ProfileGroupEffects(
    val scale: Boolean = false,
    val glow: Boolean = false,
    val lift: Boolean = true,
)

data class ProfileAnimationUnit(val start: Int, val end: Int)
