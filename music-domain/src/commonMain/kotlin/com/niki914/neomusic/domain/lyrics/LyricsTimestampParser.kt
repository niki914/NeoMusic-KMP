package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.LyricWord
import kotlin.math.ceil
import kotlin.math.floor

internal data class ParsedLineTokens(
    val times: List<Double>,
    val remainder: String,
    val metadataOnly: Boolean,
    val offsetSeconds: Double?,
    val words: List<LyricWord> = emptyList(),
    val hasOpenFinalWord: Boolean = false,
)

internal object LyricsTimestampParser {
    private val METADATA_TAG_KEYS = setOf(
        "ar", "al", "ti", "by", "length", "re", "ve", "au", "id", "tool",
    )
    private val INLINE_WORD_TAG_REGEX = Regex("""<[ \t]*\d{1,3}:\d{2}(?:[:.]\d{1,3}){0,2}[ \t]*>""")

    private val PUNCTUATION_CATEGORIES = setOf(
        CharCategory.CONNECTOR_PUNCTUATION,
        CharCategory.DASH_PUNCTUATION,
        CharCategory.START_PUNCTUATION,
        CharCategory.END_PUNCTUATION,
        CharCategory.INITIAL_QUOTE_PUNCTUATION,
        CharCategory.FINAL_QUOTE_PUNCTUATION,
        CharCategory.OTHER_PUNCTUATION,
    )

    private val SYMBOL_CATEGORIES = setOf(
        CharCategory.MATH_SYMBOL,
        CharCategory.CURRENCY_SYMBOL,
        CharCategory.MODIFIER_SYMBOL,
        CharCategory.OTHER_SYMBOL,
    )

    fun isLyricWhitespace(c: Char): Boolean = c.isWhitespace() || c == '\u00A0'

    fun isPunctuation(c: Char): Boolean = c.category in PUNCTUATION_CATEGORIES

    fun isSymbol(c: Char): Boolean = c.category in SYMBOL_CATEGORIES

    fun isAsciiDigit(c: Char): Boolean = c in '0'..'9'

    fun isAsciiLetterOrDigit(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    fun isJoinableGlue(text: String): Boolean =
        text.isNotEmpty() && text.all { isLyricWhitespace(it) || isPunctuation(it) }

    fun trimWhitespace(text: String): String {
        var start = 0
        var end = text.length
        while (start < end && isLyricWhitespace(text[start])) start++
        while (end > start && isLyricWhitespace(text[end - 1])) end--
        return if (start == 0 && end == text.length) text else text.substring(start, end)
    }

    fun trimLeadingWhitespace(text: String): String {
        var start = 0
        while (start < text.length && isLyricWhitespace(text[start])) start++
        return if (start == 0) text else text.substring(start)
    }

    fun trimTrailingWhitespace(text: String): String {
        var end = text.length
        while (end > 0 && isLyricWhitespace(text[end - 1])) end--
        return if (end == text.length) text else text.substring(0, end)
    }

    fun trimLeadingHorizontalWhitespace(text: String): String {
        var start = 0
        while (start < text.length && (text[start] == ' ' || text[start] == '\t')) start++
        return if (start == 0) text else text.substring(start)
    }

    fun trimTrailingHorizontalWhitespace(text: String): String {
        var end = text.length
        while (end > 0 && (text[end - 1] == ' ' || text[end - 1] == '\t')) end--
        return if (end == text.length) text else text.substring(0, end)
    }

    fun normalizeNewlines(text: String): String {
        val noBom = if (text.contains('\uFEFF')) text.replace("\uFEFF", "") else text
        val crlf = if (noBom.contains("\r\n")) noBom.replace("\r\n", "\n") else noBom
        return if (crlf.contains('\r')) crlf.replace('\r', '\n') else crlf
    }

    fun roundedToIntExact(value: Double): Int? {
        if (!value.isFinite()) return null
        val rounded = if (value >= 0.0) floor(value + 0.5) else ceil(value - 0.5)
        if (rounded < Int.MIN_VALUE.toDouble() || rounded > Int.MAX_VALUE.toDouble()) return null
        return rounded.toInt()
    }

    fun milliseconds(timeSeconds: Double): Int? = roundedToIntExact(timeSeconds * 1000.0)

    fun estimatedWordDuration(text: String): Double {
        val nonWhitespace = text.filterNot(::isLyricWhitespace)
        if (nonWhitespace.isEmpty()) return 0.12
        var cjkCount = 0
        for (c in nonWhitespace) {
            val code = c.code
            if (code in 0x2E80..0x9FFF || code in 0xAC00..0xD7AF || code in 0x3040..0x30FF) {
                cjkCount++
            }
        }
        val units = maxOf(1, cjkCount)
        var asciiWords = 0
        var inAsciiWord = false
        var allAscii = true
        for (c in nonWhitespace) {
            if (c.code >= 128) allAscii = false
            if (c.code < 128 && isAsciiLetterOrDigit(c)) {
                if (!inAsciiWord) {
                    asciiWords++
                    inAsciiWord = true
                }
            } else {
                inAsciiWord = false
            }
        }
        val totalUnits = maxOf(1, if (units == 1 && asciiWords > 0 && allAscii) asciiWords else units)
        return (totalUnits * 0.35).coerceIn(0.25, 2.4)
    }

    fun parseDecimalSeconds(raw: String): Double? {
        val trimmed = trimWhitespace(raw)
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.contains(',')) trimmed.replace(',', '.') else trimmed
        val dotParts = normalized.split('.')
        if (dotParts.size != 2) return null
        val whole = dotParts[0]
        val frac = dotParts[1]
        if (whole.isEmpty() || !whole.all(::isAsciiDigit)) return null
        if (frac.isEmpty() || !frac.all(::isAsciiDigit)) return null
        val seconds = normalized.toDoubleOrNull() ?: return null
        if (!seconds.isFinite() || seconds < 0.0 || seconds >= 60.0) return null
        return seconds
    }

    fun parseTimestamp(minutesPart: String, secondsPart: String): Double? {
        val firstTrimmed = trimWhitespace(minutesPart)
        if (firstTrimmed.isEmpty()) return null
        val subparts = secondsPart.split(':')
        if (subparts.size == 1) {
            val secondsTrimmed = trimWhitespace(secondsPart)
            val secondsValue = if (secondsTrimmed.contains(',')) {
                parseDecimalSeconds(secondsTrimmed)
            } else {
                parseUnsignedDecimal(secondsTrimmed)
            } ?: return null
            val minutes = parseUnsignedDecimal(firstTrimmed) ?: return null
            if (!minutes.isFinite() || minutes < 0.0 || !secondsValue.isFinite() || secondsValue < 0.0 || secondsValue >= 60.0) {
                return null
            }
            val time = minutes * 60.0 + secondsValue
            return if (milliseconds(time) == null) null else time
        }
        if (subparts.size == 2) {
            val p1 = trimWhitespace(subparts[0])
            val p2 = trimWhitespace(subparts[1])
            if (!firstTrimmed.all(::isAsciiDigit) || p1.isEmpty() || !p1.all(::isAsciiDigit) || p2.isEmpty()) {
                return null
            }
            val firstNum = firstTrimmed.toIntOrNull() ?: return null
            val secondNum = p1.toIntOrNull() ?: return null
            if (firstNum < 0 || secondNum < 0 || secondNum >= 60) return null
            if (p2.contains('.') || p2.contains(',')) {
                val seconds = parseDecimalSeconds(p2) ?: return null
                val time = firstNum * 3600.0 + secondNum * 60.0 + seconds
                return if (milliseconds(time) == null) null else time
            }
            if (p2.length > 3 || !p2.all(::isAsciiDigit)) return null
            val seconds = "$p1.$p2".toDoubleOrNull() ?: return null
            if (!seconds.isFinite() || seconds < 0.0 || seconds >= 60.0) return null
            val time = firstNum * 60.0 + seconds
            return if (milliseconds(time) == null) null else time
        }
        if (subparts.size == 3) {
            val p1 = trimWhitespace(subparts[0])
            val p2 = trimWhitespace(subparts[1])
            val p3 = trimWhitespace(subparts[2])
            if (!firstTrimmed.all(::isAsciiDigit) || !p1.all(::isAsciiDigit) || !p2.all(::isAsciiDigit) || !p3.all(::isAsciiDigit)) {
                return null
            }
            if (p1.isEmpty() || p2.isEmpty() || p3.isEmpty() || p3.length > 3) return null
            val hours = firstTrimmed.toIntOrNull() ?: return null
            val minutes = p1.toIntOrNull() ?: return null
            if (hours < 0 || minutes < 0 || minutes >= 60) return null
            val seconds = "$p2.$p3".toDoubleOrNull() ?: return null
            if (!seconds.isFinite() || seconds < 0.0 || seconds >= 60.0) return null
            val time = hours * 3600.0 + minutes * 60.0 + seconds
            return if (milliseconds(time) == null) null else time
        }
        return null
    }

    private fun parseUnsignedDecimal(raw: String): Double? {
        if (raw.isEmpty()) return null
        val dotIndex = raw.indexOf('.')
        if (dotIndex < 0) {
            if (!raw.all(::isAsciiDigit)) return null
            return raw.toDoubleOrNull()
        }
        if (raw.indexOf('.', dotIndex + 1) >= 0) return null
        val whole = raw.substring(0, dotIndex)
        val frac = raw.substring(dotIndex + 1)
        if (whole.isEmpty() || !whole.all(::isAsciiDigit)) return null
        if (frac.isEmpty() || !frac.all(::isAsciiDigit)) return null
        return raw.toDoubleOrNull()
    }

    fun stripInlineWordTags(text: String): String {
        if (!text.contains('<') || !text.contains('>')) return text
        return trimWhitespace(INLINE_WORD_TAG_REGEX.replace(text, ""))
    }

    fun parseInlineWords(
        raw: String,
        matching: String,
        lineStart: Double?,
    ): Pair<List<LyricWord>, Boolean> {
        val tags = INLINE_WORD_TAG_REGEX.findAll(raw).toList()
        if (tags.isEmpty()) return emptyList<LyricWord>() to false
        val words = ArrayList<LyricWord>(tags.size + 1)
        var prevEnd: Int? = null
        var prevTime = 0.0
        var hasOpenFinalWord = false

        val firstStart = tags[0].range.first
        if (firstStart > 0) {
            val leading = raw.substring(0, firstStart)
            if (trimWhitespace(leading).isNotEmpty()) {
                if (lineStart == null) return emptyList<LyricWord>() to false
                prevEnd = 0
                prevTime = lineStart
            }
        }

        for (tag in tags) {
            val inner = raw.substring(tag.range.first + 1, tag.range.last)
            val colon = inner.indexOf(':')
            if (colon < 0) return emptyList<LyricWord>() to false
            val time = parseTimestamp(inner.substring(0, colon), inner.substring(colon + 1))
                ?: return emptyList<LyricWord>() to false
            if (prevEnd != null) {
                if (time < prevTime) return emptyList<LyricWord>() to false
                val syllable = raw.substring(prevEnd, tag.range.first)
                if (syllable.isNotEmpty()) {
                    if (time > prevTime) {
                        words.add(LyricWord(syllable, prevTime, time))
                    } else if (isJoinableGlue(syllable) && words.isNotEmpty()) {
                        val last = words[words.size - 1]
                        words[words.size - 1] = LyricWord(last.text + syllable, last.startSeconds, last.endSeconds)
                    } else {
                        return emptyList<LyricWord>() to false
                    }
                }
            }
            prevEnd = tag.range.last + 1
            prevTime = time
        }

        if (prevEnd != null && prevEnd < raw.length) {
            val rawTrailing = raw.substring(prevEnd)
            if (trimWhitespace(rawTrailing).isNotEmpty()) {
                val trimmedEnd = trimTrailingHorizontalWhitespace(rawTrailing)
                val estEnd = prevTime + estimatedWordDuration(trimmedEnd)
                words.add(LyricWord(trimmedEnd, prevTime, estEnd))
                hasOpenFinalWord = true
            }
        }

        while (words.isNotEmpty()) {
            val first = words[0]
            val trimmedStart = trimLeadingWhitespace(first.text)
            if (trimmedStart == first.text) break
            if (trimmedStart.isEmpty()) words.removeAt(0)
            else {
                words[0] = LyricWord(trimmedStart, first.startSeconds, first.endSeconds)
                break
            }
        }
        while (words.isNotEmpty()) {
            val last = words[words.size - 1]
            val trimmedEnd = trimTrailingWhitespace(last.text)
            if (trimmedEnd == last.text) break
            if (trimmedEnd.isEmpty()) words.removeAt(words.size - 1)
            else {
                words[words.size - 1] = LyricWord(trimmedEnd, last.startSeconds, last.endSeconds)
                break
            }
        }

        val rebuilt = buildString { for (w in words) append(w.text) }
        return if (rebuilt == matching) words to hasOpenFinalWord else emptyList<LyricWord>() to false
    }

    fun parseLineTokens(raw: String): ParsedLineTokens {
        var remainder = trimWhitespace(raw)
        val initialCredit = StructuredCreditJsonParser.parse(remainder)
        if (initialCredit != null) {
            return when (initialCredit) {
                StructuredCreditLine.Metadata -> ParsedLineTokens(emptyList(), "", metadataOnly = true, offsetSeconds = null)
                is StructuredCreditLine.Text -> ParsedLineTokens(emptyList(), initialCredit.value, metadataOnly = false, offsetSeconds = null)
            }
        }
        val times = ArrayList<Double>()
        var metadataOnly = false
        var offsetSeconds: Double? = null
        while (remainder.startsWith('[')) {
            val end = remainder.indexOf(']')
            if (end < 0) break
            val token = remainder.substring(1, end)
            val colon = token.indexOf(':')
            if (colon < 0) break
            val key = token.substring(0, colon)
            val value = token.substring(colon + 1)
            val lowerKey = key.lowercase()
            if (lowerKey == "offset") {
                val parsed = trimWhitespace(value).toDoubleOrNull()
                if (parsed != null && roundedToIntExact(parsed) != null) {
                    offsetSeconds = parsed / 1000.0
                }
                metadataOnly = true
            } else {
                val timestamp = parseTimestamp(key, value)
                if (timestamp != null) {
                    times.add(timestamp)
                } else if (key.length <= 6 && lowerKey in METADATA_TAG_KEYS) {
                    metadataOnly = true
                } else {
                    break
                }
            }
            remainder = trimWhitespace(remainder.substring(end + 1))
        }
        val trailingCredit = StructuredCreditJsonParser.parse(remainder)
        if (trailingCredit != null) {
            return when (trailingCredit) {
                StructuredCreditLine.Metadata -> ParsedLineTokens(emptyList(), "", metadataOnly = true, offsetSeconds = offsetSeconds)
                is StructuredCreditLine.Text -> ParsedLineTokens(times, trailingCredit.value, metadataOnly = false, offsetSeconds = offsetSeconds)
            }
        }
        val cleaned = stripInlineWordTags(remainder)
        val (words, hasOpenFinalWord) = if (remainder.contains('<')) {
            parseInlineWords(remainder, cleaned, lineStart = if (times.size == 1) times[0] else null)
        } else {
            emptyList<LyricWord>() to false
        }
        return ParsedLineTokens(times, cleaned, metadataOnly, offsetSeconds, words, hasOpenFinalWord)
    }
}
