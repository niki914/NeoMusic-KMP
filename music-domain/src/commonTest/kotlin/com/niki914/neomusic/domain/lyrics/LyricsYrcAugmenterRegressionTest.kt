package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.LyricAugmentedClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LyricsYrcAugmenterRegressionTest {

    @Test
    fun bakeOffsetKeepsLineWithBothOffsetAndTimestamp() {
        val lrc = listOf(
            "[offset:1000][00:10.00]第一句歌词",
            "[00:12.00]第二句歌词",
            "[00:14.00]第三句歌词",
            "[00:16.00]第四句歌词",
        ).joinToString("\n")
        val yrc = listOf(
            "[9000,1000](9000,500,0)第一句(9500,500,0)歌词",
            "[11000,1000](11000,500,0)第二句(11500,500,0)歌词",
            "[13000,1000](13000,500,0)第三句(13500,500,0)歌词",
            "[15000,1000](15000,500,0)第四句(15500,500,0)歌词",
        ).joinToString("\n")

        val result = LyricsYrcAugmenter.augmentWithClock(lrc, yrc)
        assertEquals(LyricAugmentedClock.ORIGINAL_LRC, result.clock)
        assertTrue(
            result.text.contains("第一句") && result.text.contains("歌词"),
            "Expected offset+timestamp line to keep lyrics text: ${result.text}",
        )
    }

    @Test
    fun creditRowOutOfOrderDoesNotForceStandaloneYrc() {
        val lrc = listOf(
            "[00:05.00]作词：张三",
            "[00:02.00]作曲：李四",
            "[00:10.00]甲乙丙丁",
            "[00:12.00]戊己庚辛",
            "[00:14.00]壬癸子丑",
            "[00:16.00]寅卯辰巳",
        ).joinToString("\n")
        val yrc = listOf(
            "[10000,1000](10000,500,0)甲乙(10500,500,0)丙丁",
            "[12000,1000](12000,500,0)戊己(12500,500,0)庚辛",
            "[14000,1000](14000,500,0)壬癸(14500,500,0)子丑",
            "[16000,1000](16000,500,0)寅卯(16500,500,0)辰巳",
        ).joinToString("\n")

        val result = LyricsYrcAugmenter.augmentWithClock(lrc, yrc)
        assertEquals(LyricAugmentedClock.ORIGINAL_LRC, result.clock)
    }

    @Test
    fun hybridClockDriftBoundaryAt200ms() {
        val lrc = listOf(
            "[00:10.00]甲乙丙丁",
            "[00:12.00]戊己庚辛",
            "[00:14.00]壬癸子丑",
            "[00:16.00]寅卯辰巳",
        ).joinToString("\n")
        val yrc200 = listOf(
            "[10200,1000](10200,500,0)甲乙(10700,500,0)丙丁",
            "[12000,1000](12000,500,0)戊己(12500,500,0)庚辛",
            "[14000,1000](14000,500,0)壬癸(14500,500,0)子丑",
            "[16000,1000](16000,500,0)寅卯(16500,500,0)辰巳",
        ).joinToString("\n")
        val yrc201 = listOf(
            "[10201,1000](10201,500,0)甲乙(10701,500,0)丙丁",
            "[12000,1000](12000,500,0)戊己(12500,500,0)庚辛",
            "[14000,1000](14000,500,0)壬癸(14500,500,0)子丑",
            "[16000,1000](16000,500,0)寅卯(16500,500,0)辰巳",
        ).joinToString("\n")

        assertEquals(LyricAugmentedClock.ORIGINAL_LRC, LyricsYrcAugmenter.augmentWithClock(lrc, yrc200).clock)
        assertEquals(LyricAugmentedClock.STANDALONE_YRC, LyricsYrcAugmenter.augmentWithClock(lrc, yrc201).clock)
    }

    @Test
    fun resolveServerLevelMatrix() {
        assertEquals(AudioQuality.HIGH, AudioQuality.resolveServerLevel("lossless", "mp3", AudioQuality.LOSSLESS))
        assertEquals(AudioQuality.LOSSLESS, AudioQuality.resolveServerLevel("lossless", "flac", AudioQuality.LOSSLESS))
        assertEquals(AudioQuality.STANDARD, AudioQuality.resolveServerLevel("higher", "mp3", AudioQuality.HIGH))
        assertEquals(AudioQuality.HI_RES, AudioQuality.resolveServerLevel("hires", "xyz", AudioQuality.HI_RES))
        assertEquals(AudioQuality.HIGH, AudioQuality.resolveServerLevel(null, "mp3", AudioQuality.HIGH))
    }
}
