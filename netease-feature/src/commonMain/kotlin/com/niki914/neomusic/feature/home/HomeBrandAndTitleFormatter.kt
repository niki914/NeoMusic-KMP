package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta

object HomeBrandText {
    private val legacyBrands = listOf("网易云音乐", "云音乐")
    private const val REPLACEMENT_BRAND = "NeoMusic"

    fun normalize(text: String): String {
        if (!text.contains("云音乐")) return text
        val result = StringBuilder(text.length + 8)
        var cursor = 0

        while (cursor < text.length) {
            var earliestStart = -1
            var earliestLength = 0
            for (token in legacyBrands) {
                val index = text.indexOf(token, startIndex = cursor)
                if (index >= 0) {
                    if (earliestStart < 0 || index < earliestStart || (index == earliestStart && token.length > earliestLength)) {
                        earliestStart = index
                        earliestLength = token.length
                    }
                }
            }
            if (earliestStart < 0) break

            result.append(text, cursor, earliestStart)

            if (result.isNotEmpty() && result[result.length - 1].isLetterOrDigit()) {
                result.append(' ')
            }
            result.append(REPLACEMENT_BRAND)
            val matchEnd = earliestStart + earliestLength
            if (matchEnd < text.length && text[matchEnd].isLetterOrDigit()) {
                result.append(' ')
            }
            cursor = matchEnd
        }

        if (cursor < text.length) {
            result.append(text, cursor, text.length)
        }
        return result.toString()
    }
}

object HomePlaylistTitle {
    private val editorialCreators = setOf(
        "网易云音乐",
        "云音乐官方歌单",
        "云音乐私人雷达",
        "云音乐VIP",
        "云音乐游戏酱",
        "云音乐电音星球",
        "云音乐运动星球",
        "云音乐古典星球",
        "云音乐KPOP星球",
        "NeoMusic",
        "NeoMusic 官方歌单",
        "NeoMusic 私人雷达",
        "NeoMusic VIP",
        HomeMemoryPlaylist.CREATOR_NAME,
    )

    private val listeningVerbs = setOf('听', '聽')
    private val middleDots = setOf('·', '・', '•', '∙', '･', '⋅')

    fun isEditorialCreator(creator: String): Boolean {
        val trimmed = creator.trim()
        if (trimmed in editorialCreators) return true
        return trimmed.startsWith("云音乐") || trimmed.startsWith("NeoMusic ") || trimmed == "NeoMusic"
    }

    fun stripListeningDotPrefix(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed[0] !in listeningVerbs) return raw
        var cursor = 1
        while (cursor < trimmed.length && trimmed[cursor].isWhitespace()) {
            cursor += 1
        }
        if (cursor >= trimmed.length || trimmed[cursor] !in middleDots) return raw
        while (cursor < trimmed.length && (trimmed[cursor] in middleDots || trimmed[cursor].isWhitespace())) {
            cursor += 1
        }
        val remainder = trimmed.substring(cursor).trim()
        return remainder.ifEmpty { raw }
    }

    fun hasListeningDotPrefix(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        return stripListeningDotPrefix(trimmed) != trimmed
    }

    fun display(title: String, creator: String, category: HomeCategory?): String =
        display(title, creator) { category }

    fun display(title: String, creator: String, category: () -> HomeCategory?): String {
        HomeMemoryPlaylist.conciseTitle(rawTitle = title, creator = creator)?.let { memoryTitle ->
            return HomeBrandText.normalize(memoryTitle)
        }
        val firstBar = title.indexOfFirst { it == '|' || it == '｜' }
        if (firstBar < 0) {
            return HomeBrandText.normalize(stripListeningDotPrefix(title))
        }
        val lastBar = title.indexOfLast { it == '|' || it == '｜' }
        val left = title.substring(0, firstBar).trim()
        val right = title.substring(lastBar + 1).trim()
        val leftHasPrefix = hasListeningDotPrefix(left)
        val rightHasPrefix = hasListeningDotPrefix(right)
        val source = category()
        val shouldResolve = source == HomeCategory.RADAR_PLAYLISTS ||
            source == HomeCategory.SCENE_PLAYLISTS ||
            isEditorialCreator(creator) ||
            leftHasPrefix ||
            rightHasPrefix
        if (!shouldResolve) {
            return HomeBrandText.normalize(stripListeningDotPrefix(title))
        }
        val resolved = when {
            left.isEmpty() -> if (right.isEmpty()) stripListeningDotPrefix(title) else stripListeningDotPrefix(right)
            right.isEmpty() -> stripListeningDotPrefix(left)
            right.endsWith("雷达") || right == "每日推荐" -> stripListeningDotPrefix(right)
            source == HomeCategory.RADAR_PLAYLISTS && !left.endsWith("雷达") -> stripListeningDotPrefix(right)
            !leftHasPrefix && rightHasPrefix -> stripListeningDotPrefix(right)
            else -> stripListeningDotPrefix(left)
        }
        return HomeBrandText.normalize(resolved)
    }
}

object HomeMemoryPlaylist {
    const val BLOCK_CODE = "PAGE_RECOMMEND_MONTH_YEAR_PLAYLIST"
    const val CREATOR_NAME = "云村听歌足迹"
    const val DEFAULT_EYEBROW = "你的足迹"

    sealed interface Period {
        data class Monthly(val year: Int?, val month: Int) : Period
        data class Annual(val year: Int) : Period
        data object Footprint : Period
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

        val isAnnual: Boolean
            get() = period is Period.Annual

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

    private val chineseMonths = listOf(
        "十二" to 12, "十一" to 11, "十" to 10,
        "九" to 9, "八" to 8, "七" to 7, "六" to 6,
        "五" to 5, "四" to 4, "三" to 3, "二" to 2, "一" to 1,
    )

    private val englishMonths = listOf(
        "january" to 1, "february" to 2, "march" to 3, "april" to 4,
        "may" to 5, "june" to 6, "july" to 7, "august" to 8,
        "september" to 9, "october" to 10, "november" to 11, "december" to 12,
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4,
        "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9,
        "oct" to 10, "nov" to 11, "dec" to 12,
    )

    private val shortYearExcludedPrev = setOf('歌', '伴', '道', '立', '满', '逾', '超', '近', '达')
    private val shortYearExcludedNext = setOf('代', '龄', '华', '纪', '轻', '少', '前', '内', '后', '间', '来')
    private val boilerplateMarkers = listOf(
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
            is Period.Monthly -> if (period.year != null) "${period.year}年 · $CREATOR_NAME" else CREATOR_NAME
            is Period.Annual, Period.Footprint -> CREATOR_NAME
        }
        val cadence = updateFrequency?.trim()?.takeIf { it.isNotEmpty() }
        val updateCaption = resolveUpdateCaption(trimmedDescription, cadence, period)

        return Descriptor(
            period = period,
            title = title,
            eyebrow = eyebrow,
            artistsText = artistsText,
            byline = byline,
            updateCaption = updateCaption,
        )
    }

    private fun resolveUpdateCaption(
        trimmedDescription: String,
        cadence: String?,
        period: Period,
    ): String? {
        if (trimmedDescription.isNotEmpty()) {
            for (marker in boilerplateMarkers) {
                val index = trimmedDescription.indexOf(marker)
                if (index >= 0) {
                    val prefix = trimmedDescription.substring(0, index).trim()
                    if (prefix.isNotEmpty()) {
                        return if (cadence != null) "$prefix · $cadence" else prefix
                    }
                }
            }
            if (cadence != null && !trimmedDescription.contains(cadence) && trimmedDescription.length + cadence.length <= 26) {
                return "$trimmedDescription · $cadence"
            }
            return trimmedDescription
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
        val firstBar = title.indexOfFirst { it == '|' || it == '｜' }
        if (firstBar < 0) return false
        val lastBar = title.indexOfLast { it == '|' || it == '｜' }
        val left = title.substring(0, firstBar).trim()
        val right = title.substring(lastBar + 1).trim()
        if (extractYear(left) == null) return false
        return right.endsWith("月歌单") || right.contains("年度报告")
    }

    private fun cleanedBarSuffix(title: String): String {
        val firstBar = title.indexOfFirst { it == '|' || it == '｜' }
        if (firstBar < 0) return title
        val lastBar = title.indexOfLast { it == '|' || it == '｜' }
        val left = title.substring(0, firstBar).trim()
        val right = title.substring(lastBar + 1).trim()
        return right.ifEmpty { left }
    }

    fun extractYear(text: String): Int? {
        if (text.isEmpty()) return null
        for (i in 0..text.length - 4) {
            val prevOk = i == 0 || !isAsciiDigit(text[i - 1])
            val nextOk = i + 4 == text.length || !isAsciiDigit(text[i + 4])
            if (prevOk && nextOk &&
                text[i] == '2' && text[i + 1] == '0' &&
                text[i + 2] in '1'..'9' && isAsciiDigit(text[i + 3])
            ) {
                return text.substring(i, i + 4).toIntOrNull()
            }
        }
        for (i in 0..text.length - 3) {
            val prev = if (i > 0) text[i - 1] else null
            if (prev != null && (isAsciiDigit(prev) || prev in shortYearExcludedPrev)) continue
            val d0 = text[i]
            val d1 = text[i + 1]
            val validShort = (d0 == '1' && d1 in '3'..'9') || ((d0 == '2' || d0 == '3') && isAsciiDigit(d1))
            if (!validShort) continue
            var cursor = i + 2
            while (cursor < text.length && text[cursor].isWhitespace()) cursor += 1
            if (cursor >= text.length || text[cursor] != '年') continue
            val next = if (cursor + 1 < text.length) text[cursor + 1] else null
            if (next != null && next in shortYearExcludedNext) continue
            val shortYear = text.substring(i, i + 2).toIntOrNull() ?: continue
            return 2000 + shortYear
        }
        return null
    }

    fun extractMonth(text: String, allowEnglish: Boolean = true): Int? {
        if (text.isEmpty()) return null
        for ((token, number) in chineseMonths) {
            if (text.contains("${token}月")) return number
        }
        extractNumericChineseMonth(text)?.let { return it }
        extractYearMonthPattern(text)?.let { return it }
        if (!allowEnglish || text.contains("://")) return null
        val words = splitAlphanumericWords(text.lowercase())
        val hasYear by lazy(LazyThreadSafetyMode.NONE) { extractYear(text) != null }
        for (word in words) {
            if (word == "may" && words.size > 1 && !hasYear) continue
            val match = englishMonths.firstOrNull { it.first == word }
            if (match != null) return match.second
        }
        return null
    }

    private fun extractNumericChineseMonth(text: String): Int? {
        var i = 0
        while (i < text.length) {
            if (!isAsciiDigit(text[i]) || (i > 0 && isAsciiDigit(text[i - 1]))) {
                i += 1
                continue
            }
            var end = i + 1
            if (end < text.length && isAsciiDigit(text[end])) end += 1
            if (end - i in 1..2) {
                var cursor = end
                while (cursor < text.length && text[cursor].isWhitespace()) cursor += 1
                if (cursor < text.length && text[cursor] == '月') {
                    val value = text.substring(i, end).toIntOrNull()
                    if (value != null && value in 1..12) return value
                }
            }
            i = end
        }
        return null
    }

    private fun extractYearMonthPattern(text: String): Int? {
        for (i in 0..text.length - 6) {
            if (i > 0 && isAsciiDigit(text[i - 1])) continue
            if (text[i] != '2' || text[i + 1] != '0' || text[i + 2] !in '1'..'9' || !isAsciiDigit(text[i + 3])) continue
            val sep = text[i + 4]
            if (sep != '-' && sep != '/' && sep != '.') continue
            val mStart = i + 5
            if (!isAsciiDigit(text[mStart])) continue
            val mEnd = if (mStart + 1 < text.length && isAsciiDigit(text[mStart + 1])) mStart + 2 else mStart + 1
            if (mEnd < text.length && isAsciiDigit(text[mEnd])) continue
            val value = text.substring(mStart, mEnd).toIntOrNull()
            if (value != null && value in 1..12) return value
        }
        return null
    }

    private fun splitAlphanumericWords(text: String): List<String> {
        val words = mutableListOf<String>()
        var start = -1
        for (i in text.indices) {
            if (text[i].isLetterOrDigit()) {
                if (start < 0) start = i
            } else if (start >= 0) {
                words.add(text.substring(start, i))
                start = -1
            }
        }
        if (start >= 0) words.add(text.substring(start))
        return words
    }

    private fun isAsciiDigit(ch: Char): Boolean = ch in '0'..'9'
}
