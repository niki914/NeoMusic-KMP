package com.niki914.neomusic.feature.infra

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FeatureClockAndUuidTest {

    @Test
    fun asiaShanghaiCalendarHandlesUtcPlusEightBoundary() {
        val justBeforeMidnightUtcPlus8 = 1_767_283_199_000L
        val exactMidnightUtcPlus8 = 1_767_283_200_000L

        assertEquals("2026-01-01", AsiaShanghaiCalendar.todayString(justBeforeMidnightUtcPlus8))
        assertEquals("2026-01-02", AsiaShanghaiCalendar.todayString(exactMidnightUtcPlus8))
        assertEquals(
            exactMidnightUtcPlus8,
            AsiaShanghaiCalendar.nextMidnightEpochMillis(justBeforeMidnightUtcPlus8),
        )
        assertEquals(
            exactMidnightUtcPlus8 + 86_400_000L,
            AsiaShanghaiCalendar.nextMidnightEpochMillis(exactMidnightUtcPlus8),
        )
    }

    @Test
    fun asiaShanghaiCalendarHandlesLeapYears() {
        val leapDayUtc = 1_709_164_800_000L
        assertEquals("2024-02-29", AsiaShanghaiCalendar.todayString(leapDayUtc))
        assertEquals("2024-03-01", AsiaShanghaiCalendar.todayString(leapDayUtc + 86_400_000L))
    }

    @Test
    fun dailySnapshotKeyValidatesUuidAndGregorianDates() {
        assertTrue(AsiaShanghaiCalendar.isValidDailySnapshotKey("2026-12-30"))
        assertTrue(AsiaShanghaiCalendar.isValidDailySnapshotKey("2024-02-29"))
        assertTrue(AsiaShanghaiCalendar.isValidDailySnapshotKey("550e8400-e29b-41d4-a716-446655440000"))
        assertTrue(AsiaShanghaiCalendar.isValidDailySnapshotKey("550E8400-E29B-41D4-A716-446655440000"))

        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("2023-02-29"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("2100-02-29"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("2026-13-01"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("2026-00-10"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("2026-04-31"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("2026-1-1"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("not-a-key"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey("../escape"))
        assertFalse(AsiaShanghaiCalendar.isValidDailySnapshotKey(""))
    }

    @Test
    fun randomUuidGeneratorProducesValidLowercaseV4Uuids() {
        val first = RandomUuidGenerator.nextUuid()
        val second = RandomUuidGenerator.nextUuid()

        assertNotEquals(first, second)
        assertEquals(36, first.length)
        assertEquals(first.lowercase(), first)
        assertEquals('4', first[14])
        assertTrue(first[19] in setOf('8', '9', 'a', 'b'))
        assertTrue(AsiaShanghaiCalendar.isValidDailySnapshotKey(first))
    }

    @Test
    fun systemFeatureClockReturnsPositiveEpochMillis() {
        assertTrue(SystemFeatureClock.nowEpochMillis() > 0L)
    }
}
