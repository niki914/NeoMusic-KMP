package com.niki914.neomusic.lyrics.ui.internal.layout

import com.niki914.neomusic.lyrics.core.model.karaoke.KaraokeLine
import com.niki914.neomusic.lyrics.ui.preparation.PreparedLine

internal const val LineVerticalPaddingDp = 12f

internal fun PreparedLine.settledLeadingHeight(
    translationShown: Boolean,
    phoneticShown: Boolean,
    density: Float,
    ownerFocused: Boolean,
): Float = before.sumOf {
    it.settledHeight(translationShown, phoneticShown, density, ownerFocused, true).toDouble()
}.toFloat()

internal fun PreparedLine.settledHeight(
    translationShown: Boolean,
    phoneticShown: Boolean,
    density: Float,
    ownerFocused: Boolean,
    nested: Boolean = false,
): Float {

    if (!ownerFocused && (nested || source is KaraokeLine.AccompanimentKaraokeLine)) return 0f

    val padding = if (nested) 16f else 2f * LineVerticalPaddingDp
    var extent = height + padding * density
    if (!phoneticShown) for (row in rows) extent -= row.phoneticHeight
    if (translationShown) extent += translation?.size?.height ?: 0
    if (phoneticShown) extent += phonetic?.size?.height ?: 0
    if ((translationShown && translation != null) || (phoneticShown && phonetic != null))
        extent += 8f * density
    for (line in before)
        extent += line.settledHeight(translationShown, phoneticShown, density, ownerFocused, true)
    for (line in after)
        extent += line.settledHeight(translationShown, phoneticShown, density, ownerFocused, true)
    return extent
}
