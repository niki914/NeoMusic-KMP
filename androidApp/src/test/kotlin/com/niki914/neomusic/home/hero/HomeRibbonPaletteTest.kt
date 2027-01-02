package com.niki914.neomusic.home.hero

import com.niki914.neomusic.domain.model.HomeQuickAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRibbonPaletteTest {

    @Test
    fun matchesAllCuratedFamiliesAndMonochrome() {
        assertEquals(HomeRibbonPalette.SAKURA_PINK, HomeRibbonPalette.matchRgb(1.0, 0.30, 0.55))
        assertEquals(HomeRibbonPalette.CRIMSON_ROSE, HomeRibbonPalette.matchRgb(0.90, 0.14, 0.22))
        assertEquals(HomeRibbonPalette.CORAL_ORANGE, HomeRibbonPalette.matchRgb(0.95, 0.38, 0.14))
        assertEquals(HomeRibbonPalette.AMBER_GOLD, HomeRibbonPalette.matchRgb(0.88, 0.62, 0.12))
        assertEquals(HomeRibbonPalette.FOREST_GREEN, HomeRibbonPalette.matchRgb(0.12, 0.68, 0.40))
        assertEquals(HomeRibbonPalette.LAKE_TEAL, HomeRibbonPalette.matchRgb(0.08, 0.65, 0.68))
        assertEquals(HomeRibbonPalette.SKY_BLUE, HomeRibbonPalette.matchRgb(0.15, 0.55, 0.96))
        assertEquals(HomeRibbonPalette.DEEP_INDIGO, HomeRibbonPalette.matchRgb(0.15, 0.26, 0.82))
        assertEquals(HomeRibbonPalette.IRIS_PURPLE, HomeRibbonPalette.matchRgb(0.50, 0.28, 0.98))
        assertEquals(HomeRibbonPalette.PLUM_MAGENTA, HomeRibbonPalette.matchRgb(0.78, 0.20, 0.72))
        assertEquals(HomeRibbonPalette.GRAPHITE_SILVER, HomeRibbonPalette.matchRgb(0.95, 0.95, 0.95))
        assertEquals(HomeRibbonPalette.GRAPHITE_SILVER, HomeRibbonPalette.matchRgb(0.50, 0.50, 0.52))
        assertEquals(HomeRibbonPalette.GRAPHITE_SILVER, HomeRibbonPalette.matchRgb(0.05, 0.06, 0.07))
    }

    @Test
    fun defaultPalettesFollowAction() {
        assertEquals(HomeRibbonPalette.SAKURA_PINK, HomeRibbonPalette.defaultPalette(HomeQuickAction.DAILY_SONGS))
        assertEquals(HomeRibbonPalette.IRIS_PURPLE, HomeRibbonPalette.defaultPalette(HomeQuickAction.STYLE_DAILY_SONGS))
        assertEquals(HomeRibbonPalette.IRIS_PURPLE, HomeRibbonPalette.defaultPalette(HomeQuickAction.HOT_SONGS))
        assertEquals(HomeRibbonPalette.GRAPHITE_SILVER, HomeRibbonPalette.defaultPalette(HomeQuickAction.HEART_MODE))
        assertEquals(HomeRibbonPalette.GRAPHITE_SILVER, HomeRibbonPalette.defaultPalette(HomeQuickAction.PRIVATE_ROAMING))
    }

    @Test
    fun matchFromArgbResolvesSolidArtwork() {
        val pink = IntArray(64 * 64) { 0xFFFF4D8D.toInt() }
        assertEquals(HomeRibbonPalette.SAKURA_PINK, HomeRibbonPalette.matchFromArgb(pink, 64, 64))

        val gray = IntArray(64 * 64) { 0xFF808080.toInt() }
        assertEquals(HomeRibbonPalette.GRAPHITE_SILVER, HomeRibbonPalette.matchFromArgb(gray, 64, 64))

        assertEquals(HomeRibbonPalette.GRAPHITE_SILVER, HomeRibbonPalette.matchFromArgb(IntArray(0), 0, 0))
    }

    @Test
    fun speedTrackStaysWithinBoundsAndMonotonic() {
        val sequence = doubleArrayOf(0.1, 0.9, 0.3, 0.8, 0.2, 0.7, 0.4, 0.95)
        var cursor = 0
        val track = HomeMeshSpeedTrack(initialPhase = 1.5) {
            val value = sequence[cursor % sequence.size]
            cursor += 1
            value
        }

        val dt = 0.05
        var previousPhase = track.phase(elapsed = 0.0)
        var minObservedRate = Double.MAX_VALUE
        var maxObservedRate = 0.0

        for (step in 1..400) {
            val elapsed = step * dt
            val nextPhase = track.phase(elapsed = elapsed)
            val rate = (nextPhase - previousPhase) / dt
            assertTrue(nextPhase > previousPhase)
            minObservedRate = minOf(minObservedRate, rate)
            maxObservedRate = maxOf(maxObservedRate, rate)
            previousPhase = nextPhase
        }

        val minAllowed = HomeMeshSpeedTrack.MIN_MULTIPLIER * HomeMeshSpeedTrack.BASE_SHADER_SPEED - 1e-6
        val maxAllowed = HomeMeshSpeedTrack.MAX_MULTIPLIER * HomeMeshSpeedTrack.BASE_SHADER_SPEED + 1e-6
        assertTrue(minObservedRate >= minAllowed)
        assertTrue(maxObservedRate <= maxAllowed)
        assertTrue(maxObservedRate - minObservedRate > 0.15)
        assertEquals(previousPhase, track.phase(elapsed = 20.0), 1e-9)
    }
}
