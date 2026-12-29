package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta

object NeteaseBrandText {
    private val LEGACY_BRANDS = listOf("网易云音乐", "云音乐")
    private const val REPLACEMENT_BRAND = "NeoMusic"

    fun display(text: String): String {
        if (!text.contains("云音乐")) return text
        val result = StringBuilder(text.length + 8)
        var cursor = 0
        while (cursor < text.length) {
            var bestStart = -1
            var bestEnd = -1
            for (token in LEGACY_BRANDS) {
                val idx = text.indexOf(token, startIndex = cursor)
                if (idx >= 0) {
                    val end = idx + token.length
                    if (bestStart < 0 || idx < bestStart || (idx == bestStart && end > bestEnd)) {
                        bestStart = idx
                        bestEnd = end
                    }
                }
            }
            if (bestStart < 0) break
            result.append(text, cursor, bestStart)
            if (result.isNotEmpty() && result[result.length - 1].isLetterOrDigit()) {
                result.append(' ')
            }
            result.append(REPLACEMENT_BRAND)
            if (bestEnd < text.length && text[bestEnd].isLetterOrDigit()) {
                result.append(' ')
            }
            cursor = bestEnd
        }
        if (cursor < text.length) {
            result.append(text, cursor, text.length)
        }
        return result.toString()
    }
}

object NeteaseMemoryPlaylist {
    const val BLOCK_CODE = "PAGE_RECOMMEND_MONTH_YEAR_PLAYLIST"
    const val CREATOR_NAME = "云村听歌足迹"
    const val DEFAULT_EYEBROW = "你的足迹"

    sealed class Period {
        data class Monthly(val year: Int?, val month: Int) : Period()
        data class Annual(val year: Int) : Period()
        data object Footprint : Period()
    }

    data class Descriptor(
        val period: Period,
        val title: String,
        val eyebrow: String,
        val artistsText: String,
        val byline: String,
        val updateCaption: String?,
    ) {
        val year: Int?
            get() = when (period) {
                is Period.Monthly -> period.year
                is Period.Annual -> period.year
                Period.Footprint -> null
            }

        val month: Int?
            get() = when (period) {
                is Period.Monthly -> period.month
                is Period.Annual, Period.Footprint -> null
            }

        val isAnnual: Boolean get() = period is Period.Annual

        val primaryBadge: String?
            get() = when (period) {
                is Period.Monthly -> period.month.toString().padStart(2, '0')
                is Period.Annual -> period.year.toString()
                Period.Footprint -> null
            }

        val monthAbbreviation: String?
            get() = month?.let(::englishMonthAbbreviation)

        val secondaryBadge: String?
            get() = when (period) {
                is Period.Monthly -> period.year?.toString()
                is Period.Annual -> "年度报告"
                Period.Footprint -> null
            }
    }

    private val CHINESE_MONTHS = listOf(
        "十二" to 12, "十一" to 11, "十" to 10,
        "九" to 9, "八" to 8, "七" to 7, "六" to 6,
        "五" to 5, "四" to 4, "三" to 3, "二" to 2, "一" to 1,
    )

    private val ENGLISH_MONTHS = listOf(
        "january" to 1, "february" to 2, "march" to 3, "april" to 4,
        "may" to 5, "june" to 6, "july" to 7, "august" to 8,
        "september" to 9, "october" to 10, "november" to 11, "december" to 12,
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4,
        "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9,
        "oct" to 10, "nov" to 11, "dec" to 12,
    )

    private val SHORT_YEAR_PREV_BLOCKED = setOf('歌', '伴', '道', '立', '满', '逾', '超', '近', '达')
    private val SHORT_YEAR_NEXT_BLOCKED = setOf('代', '龄', '华', '纪', '轻', '少', '前', '内', '后', '间', '来')
    private val BOILERPLATE_MARKERS = listOf(
        "，基于你的月度听歌数据",
        ",基于你的月度听歌数据",
        "，基于你的听歌数据",
        ",基于你的听歌数据",
    )

    fun chineseMonthName(month: Int): String? = when (month) {
        1 -> "一月"
        2 -> "二月"
        3 -> "三月"
        4 -> "四月"
        5 -> "五月"
        6 -> "六月"
        7 -> "七月"
        8 -> "八月"
        9 -> "九月"
        10 -> "十月"
        11 -> "十一月"
        12 -> "十二月"
        else -> null
    }

    fun englishMonthAbbreviation(month: Int): String? = when (month) {
        1 -> "Jan"
        2 -> "Feb"
        3 -> "Mar"
        4 -> "Apr"
        5 -> "May"
        6 -> "Jun"
        7 -> "Jul"
        8 -> "Aug"
        9 -> "Sep"
        10 -> "Oct"
        11 -> "Nov"
        12 -> "Dec"
        else -> null
    }

    fun isMemoryCreator(creator: String): Boolean = creator.trim() == CREATOR_NAME

    fun conciseTitle(rawTitle: String, creator: String): String? =
        parseDescriptor(rawTitle = rawTitle, creator = creator)?.title

    fun parseDescriptor(
        rawTitle: String,
        creator: String,
        blockCode: String? = null,
        meta: MemoryPlaylistMeta? = null,
        description: String? = null,
        updateFrequency: String? = null,
        artistsFallback: List<String> = emptyList(),
    ): Descriptor? {
        val trimmedTitle = rawTitle.trim()
        val trimmedCreator = creator.trim()
        val matchesBlock = blockCode == BLOCK_CODE
        val matchesCreator = isMemoryCreator(trimmedCreator)
        val matchesTitlePattern = matchesMemoryTitlePattern(trimmedTitle)
        if (!matchesBlock && !matchesCreator && meta == null && !matchesTitlePattern) {
            return null
        }

        val sourceCandidates = listOf(trimmedTitle, meta?.rawTitle.orEmpty())
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        var parsedYear: Int? = null
        var parsedMonth: Int? = null
        var parsedAnnual = false

        for (candidate in sourceCandidates) {
            if (candidate.contains("年度") || candidate.contains("年报")) parsedAnnual = true
            if (parsedYear == null) parsedYear = extractYear(candidate)
        }
        if (!parsedAnnual) {
            for (candidate in sourceCandidates) {
                if (parsedMonth == null) parsedMonth = extractMonth(candidate)
            }
        }

        if (parsedYear == null) parsedYear = meta?.year
        if (!parsedAnnual && parsedMonth == null && meta?.isAnnual == true) parsedAnnual = true
        if (!parsedAnnual && parsedMonth == null) parsedMonth = meta?.month

        val trimmedDescription = description.orEmpty()
            .replace("\r\n", " ")
            .replace("\n", " ")
            .trim()
        if (parsedYear == null && trimmedDescription.isNotEmpty()) {
            parsedYear = extractYear(trimmedDescription)
        }
        if (!parsedAnnual && parsedMonth == null && trimmedDescription.isNotEmpty() &&
            (trimmedDescription.contains("年度") || trimmedDescription.contains("年报"))
        ) {
            parsedAnnual = true
        }
        if (!parsedAnnual && parsedMonth == null && trimmedDescription.isNotEmpty()) {
            parsedMonth = extractMonth(trimmedDescription, allowEnglish = false)
        }

        val period = when {
            parsedAnnual && parsedYear != null -> Period.Annual(parsedYear)
            parsedMonth != null && parsedMonth in 1..12 -> Period.Monthly(parsedYear, parsedMonth)
            parsedYear != null && (matchesBlock || matchesCreator || matchesTitlePattern) -> Period.Annual(parsedYear)
            else -> Period.Footprint
        }

        val title = when (period) {
            is Period.Monthly -> (chineseMonthName(period.month) ?: "${period.month}月") + "歌单"
            is Period.Annual -> {
                val cleanedAnnual = cleanedBarSuffix(trimmedTitle)
                when {
                    cleanedAnnual.contains(period.year.toString()) &&
                        (cleanedAnnual.contains("年度") || cleanedAnnual.contains("年报")) -> cleanedAnnual
                    cleanedAnnual.contains("年度") || cleanedAnnual.contains("年报") -> "${period.year}$cleanedAnnual"
                    else -> "${period.year}年度报告歌单"
                }
            }
            Period.Footprint -> cleanedBarSuffix(trimmedTitle).ifEmpty { DEFAULT_EYEBROW }
        }

        val eyebrow = meta?.eyebrow?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_EYEBROW
        val artistsText = meta?.artistsText?.trim()?.takeIf { it.isNotEmpty() }
            ?: artistsFallback.map { it.trim() }.filter { it.isNotEmpty() }.take(4).joinToString("、")
        val byline = when (period) {
            is Period.Monthly -> period.year?.let { "${it}年 · $CREATOR_NAME" } ?: CREATOR_NAME
            is Period.Annual, Period.Footprint -> CREATOR_NAME
        }
        val cadence = updateFrequency?.trim()?.takeIf { it.isNotEmpty() }
        val updateCaption = buildUpdateCaption(period, trimmedDescription, cadence)

        return Descriptor(
            period = period,
            title = title,
            eyebrow = eyebrow,
            artistsText = artistsText,
            byline = byline,
            updateCaption = updateCaption,
        )
    }

    fun extractYear(text: String): Int? {
        if (text.isEmpty()) return null
        for (i in 0..text.length - 4) {
            if (text[i] == '2' && text[i + 1] == '0' && text[i + 2] in '1'..'9' && text[i + 3].isDigit()) {
                val prevDigit = i > 0 && text[i - 1].isDigit()
                val nextDigit = i + 4 < text.length && text[i + 4].isDigit()
                if (!prevDigit && !nextDigit) {
                    return text.substring(i, i + 4).toIntOrNull()
                }
            }
        }
        for (i in 0..text.length - 3) {
            val first = text[i]
            val second = text[i + 1]
            val isValidShort = (first == '1' && second in '3'..'9') || ((first == '2' || first == '3') && second.isDigit())
            if (!isValidShort) continue
            if (i > 0 && (text[i - 1].isDigit() || text[i - 1] in SHORT_YEAR_PREV_BLOCKED)) continue
            var end = i + 2
            while (end < text.length && text[end].isWhitespace()) end++
            if (end >= text.length || text[end] != '年') continue
            if (end + 1 < text.length && text[end + 1] in SHORT_YEAR_NEXT_BLOCKED) continue
            return 2000 + (first - '0') * 10 + (second - '0')
        }
        return null
    }

    fun extractMonth(text: String, allowEnglish: Boolean = true): Int? {
        if (text.isEmpty()) return null
        for ((token, number) in CHINESE_MONTHS) {
            if (text.contains("${token}月")) return number
        }
        extractNumericChineseMonth(text)?.let { return it }
        extractIsoYearMonth(text)?.let { return it }
        if (!allowEnglish || text.contains("://")) return null
        val words = text.lowercase().splitToSequence { !it.isLetterOrDigit() }.filter { it.isNotEmpty() }.toList()
        for (word in words) {
            if (word == "may" && words.size > 1 && extractYear(text) == null) continue
            ENGLISH_MONTHS.firstOrNull { it.first == word }?.let { return it.second }
        }
        return null
    }

    private fun buildUpdateCaption(period: Period, description: String, cadence: String?): String? {
        if (description.isNotEmpty()) {
            for (marker in BOILERPLATE_MARKERS) {
                val idx = description.indexOf(marker)
                if (idx >= 0) {
                    val prefix = description.substring(0, idx).trim()
                    if (prefix.isNotEmpty()) {
                        return cadence?.let { "$prefix · $it" } ?: prefix
                    }
                }
            }
            if (cadence != null && !description.contains(cadence) && description.length + cadence.length <= 26) {
                return "$description · $cadence"
            }
            return description
        }
        if (cadence != null) return cadence
        return when (period) {
            is Period.Monthly -> period.year?.let { "${it}年${period.month}月听歌足迹" } ?: "月度听歌足迹"
            is Period.Annual -> "${period.year}年度听歌足迹"
            Period.Footprint -> null
        }
    }

    private fun matchesMemoryTitlePattern(title: String): Boolean {
        if (title.isEmpty()) return false
        if (title.contains("年度报告歌单")) return true
        val (left, right) = splitBar(title) ?: return false
        if (extractYear(left) == null) return false
        return right.endsWith("月歌单") || right.contains("年度报告")
    }

    private fun cleanedBarSuffix(title: String): String {
        val (left, right) = splitBar(title) ?: return title
        return right.ifEmpty { left }
    }

    private fun extractNumericChineseMonth(text: String): Int? {
        for (i in text.indices) {
            if (i > 0 && text[i - 1].isDigit()) continue
            val value = matchMonthNumberAt(text, i) ?: continue
            val digitsLen = value.second
            var cursor = i + digitsLen
            while (cursor < text.length && text[cursor].isWhitespace()) cursor++
            if (cursor < text.length && text[cursor] == '月') {
                return value.first
            }
        }
        return null
    }

    private fun extractIsoYearMonth(text: String): Int? {
        for (i in 0..text.length - 6) {
            if (i > 0 && text[i - 1].isDigit()) continue
            if (text[i] != '2' || text[i + 1] != '0' || text[i + 2] !in '1'..'9' || !text[i + 3].isDigit()) continue
            val sep = text[i + 4]
            if (sep != '-' && sep != '/' && sep != '.') continue
            val value = matchMonthNumberAt(text, i + 5) ?: continue
            val end = i + 5 + value.second
            if (end < text.length && text[end].isDigit()) continue
            return value.first
        }
        return null
    }

    private fun matchMonthNumberAt(text: String, start: Int): Pair<Int, Int>? {
        if (start >= text.length || !text[start].isDigit()) return null
        if (start + 1 < text.length && text[start + 1].isDigit()) {
            val two = (text[start] - '0') * 10 + (text[start + 1] - '0')
            if (two in 1..12) return two to 2
        }
        val one = text[start] - '0'
        return if (one in 1..9) one to 1 else null
    }

    private fun splitBar(title: String): Pair<String, String>? {
        val first = title.indexOfFirst { it == '|' || it == '｜' }
        if (first < 0) return null
        val last = title.indexOfLast { it == '|' || it == '｜' }
        return title.substring(0, first).trim() to title.substring(last + 1).trim()
    }
}

object NeteasePlaylistTitle {
    private val EDITORIAL_CREATORS = setOf(
        "网易云音乐",
        "云音乐官方歌单", "云音乐私人雷达", "云音乐VIP", "云音乐游戏酱",
        "云音乐电音星球", "云音乐运动星球", "云音乐古典星球", "云音乐KPOP星球",
        "NeoMusic", "NeoMusic 官方歌单", "NeoMusic 私人雷达", "NeoMusic VIP",
        NeteaseMemoryPlaylist.CREATOR_NAME,
    )
    private val LISTENING_VERBS = setOf('听', '聽')
    private val MIDDLE_DOTS = setOf('·', '・', '•', '∙', '･', '⋅')

    fun isEditorialCreator(creator: String): Boolean {
        val trimmed = creator.trim()
        return trimmed in EDITORIAL_CREATORS ||
            trimmed.startsWith("云音乐") ||
            trimmed.startsWith("NeoMusic ") ||
            trimmed == "NeoMusic"
    }

    fun stripListeningDotPrefix(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed[0] !in LISTENING_VERBS) return raw
        var cursor = 1
        while (cursor < trimmed.length && trimmed[cursor].isWhitespace()) cursor++
        if (cursor >= trimmed.length || trimmed[cursor] !in MIDDLE_DOTS) return raw
        while (cursor < trimmed.length && (trimmed[cursor] in MIDDLE_DOTS || trimmed[cursor].isWhitespace())) {
            cursor++
        }
        val remainder = trimmed.substring(cursor).trim()
        return remainder.ifEmpty { raw }
    }

    fun hasListeningDotPrefix(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.isNotEmpty() && stripListeningDotPrefix(trimmed) != trimmed
    }

    fun display(title: String, creator: String, category: HomeCategory? = null): String =
        display(title, creator) { category }

    fun display(title: String, creator: String, category: () -> HomeCategory?): String {
        NeteaseMemoryPlaylist.conciseTitle(rawTitle = title, creator = creator)?.let {
            return NeteaseBrandText.display(it)
        }
        val first = title.indexOfFirst { it == '|' || it == '｜' }
        if (first < 0) return NeteaseBrandText.display(stripListeningDotPrefix(title))
        val last = title.indexOfLast { it == '|' || it == '｜' }
        val left = title.substring(0, first).trim()
        val right = title.substring(last + 1).trim()
        val leftHasPrefix = hasListeningDotPrefix(left)
        val rightHasPrefix = hasListeningDotPrefix(right)
        val source = category()
        val shouldSplit = source == HomeCategory.RADAR_PLAYLISTS ||
            source == HomeCategory.SCENE_PLAYLISTS ||
            isEditorialCreator(creator) ||
            leftHasPrefix ||
            rightHasPrefix
        if (!shouldSplit) return NeteaseBrandText.display(stripListeningDotPrefix(title))
        val resolved = when {
            left.isEmpty() -> if (right.isEmpty()) stripListeningDotPrefix(title) else stripListeningDotPrefix(right)
            right.isEmpty() -> stripListeningDotPrefix(left)
            right.endsWith("雷达") || right == "每日推荐" -> stripListeningDotPrefix(right)
            source == HomeCategory.RADAR_PLAYLISTS && !left.endsWith("雷达") -> stripListeningDotPrefix(right)
            !leftHasPrefix && rightHasPrefix -> stripListeningDotPrefix(right)
            else -> stripListeningDotPrefix(left)
        }
        return NeteaseBrandText.display(resolved)
    }
}

private fun String.splitToSequence(predicate: (Char) -> Boolean): Sequence<String> = sequence {
    var start = 0
    for (i in indices) {
        if (predicate(this@splitToSequence[i])) {
            if (i > start) yield(substring(start, i))
            start = i + 1
        }
    }
    if (start < length) yield(substring(start))
}
