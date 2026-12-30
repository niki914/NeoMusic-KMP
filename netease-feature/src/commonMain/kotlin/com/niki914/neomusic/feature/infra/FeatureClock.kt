package com.niki914.neomusic.feature.infra

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

interface FeatureClock {
    fun nowEpochMillis(): Long
}

object SystemFeatureClock : FeatureClock {
    @OptIn(ExperimentalTime::class)
    override fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()
}

object AsiaShanghaiCalendar {
    private const val UTC_OFFSET_MILLIS = 8L * 60L * 60L * 1000L
    private const val MILLIS_PER_DAY = 86_400_000L

    fun todayString(epochMillis: Long): String {
        val dayIndex = floorDiv(epochMillis + UTC_OFFSET_MILLIS, MILLIS_PER_DAY)
        val (year, month, day) = civilFromDays(dayIndex)
        val yearText = year.toString().padStart(4, '0')
        val monthText = month.toString().padStart(2, '0')
        val dayText = day.toString().padStart(2, '0')
        return "$yearText-$monthText-$dayText"
    }

    fun nextMidnightEpochMillis(epochMillis: Long): Long {
        val nextDayIndex = floorDiv(epochMillis + UTC_OFFSET_MILLIS, MILLIS_PER_DAY) + 1L
        return nextDayIndex * MILLIS_PER_DAY - UTC_OFFSET_MILLIS
    }

    fun isValidDailySnapshotKey(key: String): Boolean =
        isCanonicalUuid(key) || isValidDateString(key)

    private fun isCanonicalUuid(value: String): Boolean {
        if (value.length != 36) return false
        for (i in value.indices) {
            val ch = value[i]
            if (i == 8 || i == 13 || i == 18 || i == 23) {
                if (ch != '-') return false
            } else if (!isHexDigit(ch)) {
                return false
            }
        }
        return true
    }

    private fun isValidDateString(value: String): Boolean {
        if (value.length != 10) return false
        if (value[4] != '-' || value[7] != '-') return false
        val year = parseDigits(value, 0, 4) ?: return false
        val month = parseDigits(value, 5, 7) ?: return false
        val day = parseDigits(value, 8, 10) ?: return false
        if (year < 1 || month !in 1..12) return false
        return day in 1..daysInMonth(year, month)
    }

    private fun parseDigits(text: String, start: Int, endExclusive: Int): Int? {
        var result = 0
        for (i in start until endExclusive) {
            val digit = text[i] - '0'
            if (digit !in 0..9) return null
            result = result * 10 + digit
        }
        return result
    }

    private fun isHexDigit(ch: Char): Boolean =
        ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

    private fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> 0
    }

    private fun floorDiv(value: Long, divisor: Long): Long {
        val quotient = value / divisor
        val remainder = value % divisor
        return if (remainder != 0L && (value xor divisor) < 0L) quotient - 1L else quotient
    }

    private fun civilFromDays(daysSinceEpoch: Long): Triple<Int, Int, Int> {
        val shifted = daysSinceEpoch + 719_468L
        val era = (if (shifted >= 0L) shifted else shifted - 146_096L) / 146_097L
        val dayOfEra = shifted - era * 146_097L
        val yearOfEra = (dayOfEra - dayOfEra / 1_460L + dayOfEra / 36_524L - dayOfEra / 146_096L) / 365L
        val rawYear = yearOfEra + era * 400L
        val dayOfYear = dayOfEra - (365L * yearOfEra + yearOfEra / 4L - yearOfEra / 100L)
        val monthPrime = (5L * dayOfYear + 2L) / 153L
        val day = dayOfYear - (153L * monthPrime + 2L) / 5L + 1L
        val month = monthPrime + if (monthPrime < 10L) 3L else -9L
        val year = rawYear + if (month <= 2L) 1L else 0L
        return Triple(year.toInt(), month.toInt(), day.toInt())
    }
}
