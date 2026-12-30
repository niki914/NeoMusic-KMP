package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.AugmentedLyrics
import com.niki914.neomusic.domain.model.LyricAugmentedClock
import kotlin.math.abs

internal object LyricsYrcAugmenter {
    private val YRC_HEADER_REGEX = Regex("""^\[([0-9]+),([0-9]+)\]""")
    private val YRC_TAG_REGEX = Regex("""\(([0-9]+),([0-9]+),[0-9]+\)""")
    private const val MAX_TIME_MS = 60_000_000
    private const val MAX_MATCH_TOLERANCE_MS = 1000.0
    private const val INTERLUDE_GAP_MS = 4000

    private data class YrcSpan(val start: Int, val end: Int, val text: String)
    private data class YrcCandidate(val ms: Int, val spans: List<YrcSpan>)
    private data class YrcFallbackEntry(val startMs: Int, val endMs: Int, val spans: List<YrcSpan>)

    fun augment(original: String, yrc: String): String = augmentWithClock(original, yrc).text

    fun augmentWithClock(original: String, yrc: String): AugmentedLyrics {
        if (yrc.isEmpty()) return AugmentedLyrics(original, LyricAugmentedClock.ORIGINAL_LRC)

        val exactCandidates = HashMap<String, MutableList<YrcCandidate>>()
        val relaxedCandidates = HashMap<String, MutableList<YrcCandidate>>()
        val fallbackEntries = ArrayList<YrcFallbackEntry>()

        for (rawRow in LyricsTimestampParser.normalizeNewlines(yrc).split('\n')) {
            val row = LyricsTimestampParser.trimWhitespace(rawRow)
            val header = YRC_HEADER_REGEX.find(row) ?: continue
            val ms = header.groupValues[1].toIntOrNull() ?: continue
            val lineDuration = header.groupValues[2].toIntOrNull() ?: continue
            if (ms < 0 || ms >= MAX_TIME_MS || lineDuration < 0) continue
            val rest = row.substring(header.range.last + 1)
            val spans = parseAndRepairSpans(rest, ms, lineDuration) ?: continue
            val text = buildString { for (s in spans) append(s.text) }
            val exact = exactKey(text)
            if (exact.isEmpty()) continue
            exactCandidates.getOrPut(exact) { ArrayList() }.add(YrcCandidate(ms, spans))
            val relaxed = relaxedMatchKey(text)
            if (relaxed.isNotEmpty()) {
                relaxedCandidates.getOrPut(relaxed) { ArrayList() }.add(YrcCandidate(ms, spans))
            }
            val endMs = maxOf(ms + lineDuration, spans.last().end)
            fallbackEntries.add(YrcFallbackEntry(ms, endMs, spans))
        }

        val sortedFallback = fallbackEntries.sortedBy { it.startMs }
        val fallbackLines = ArrayList<String>(sortedFallback.size)
        var previousEndMs: Int? = null
        for (entry in sortedFallback) {
            val prev = previousEndMs
            if (prev != null && entry.startMs - prev > INTERLUDE_GAP_MS) {
                fallbackLines.add("[${formatTag(prev)}]")
            }
            fallbackLines.add("[${formatTag(entry.startMs)}]" + formatSpans(entry.spans))
            previousEndMs = if (prev == null) entry.endMs else maxOf(prev, entry.endMs)
        }

        if (original.isBlank()) {
            return AugmentedLyrics(
                text = fallbackLines.joinToString("\n"),
                clock = if (fallbackLines.isEmpty()) LyricAugmentedClock.ORIGINAL_LRC else LyricAugmentedClock.STANDALONE_YRC,
            )
        }

        var matchedLines = 0
        val augmented = original.split('\n').joinToString("\n") { row ->
            val token = LyricsTimestampParser.parseLineTokens(row)
            if (token.times.size != 1) return@joinToString row
            val endBracket = row.indexOf(']')
            if (endBracket < 0) return@joinToString row
            val prefix = row.substring(0, endBracket + 1)
            val targetMs = token.times[0] * 1000.0

            val exactMatch = exactCandidates[exactKey(token.remainder)]
                ?.minByOrNull { abs(it.ms.toDouble() - targetMs) }
            if (exactMatch != null && abs(exactMatch.ms.toDouble() - targetMs) <= MAX_MATCH_TOLERANCE_MS) {
                val formatted = formatAligned(token.remainder, exactMatch.spans, prefix, relaxed = false)
                if (formatted != null) {
                    matchedLines++
                    return@joinToString formatted
                }
            }

            val relaxed = relaxedMatchKey(token.remainder)
            if (relaxed.isNotEmpty()) {
                val relaxedMatch = relaxedCandidates[relaxed]
                    ?.minByOrNull { abs(it.ms.toDouble() - targetMs) }
                if (relaxedMatch != null && abs(relaxedMatch.ms.toDouble() - targetMs) <= MAX_MATCH_TOLERANCE_MS) {
                    val formatted = formatAligned(token.remainder, relaxedMatch.spans, prefix, relaxed = true)
                    if (formatted != null) {
                        matchedLines++
                        return@joinToString formatted
                    }
                }
            }
            row
        }

        val shouldFallback = fallbackLines.isNotEmpty() &&
            (matchedLines == 0 || (sortedFallback.size >= 4 && matchedLines * 2 < sortedFallback.size))
        return if (shouldFallback) {
            AugmentedLyrics(fallbackLines.joinToString("\n"), LyricAugmentedClock.STANDALONE_YRC)
        } else {
            AugmentedLyrics(augmented, LyricAugmentedClock.ORIGINAL_LRC)
        }
    }

    private fun parseAndRepairSpans(body: String, lineStart: Int, lineDuration: Int): List<YrcSpan>? {
        val matches = YRC_TAG_REGEX.findAll(body).toList()
        if (matches.isEmpty()) return null
        val prefixBeforeFirst = body.substring(0, matches[0].range.first)
        if (!prefixBeforeFirst.all(LyricsTimestampParser::isLyricWhitespace)) return null

        val rawSpans = ArrayList<YrcSpan>(matches.size)
        var trailingBoundary: Int? = null
        for (i in matches.indices) {
            val m = matches[i]
            val start = m.groupValues[1].toIntOrNull() ?: return null
            val duration = m.groupValues[2].toIntOrNull() ?: return null
            if (start < 0 || start >= MAX_TIME_MS || duration < 0 || duration >= MAX_TIME_MS - start) {
                return null
            }
            val textStart = m.range.last + 1
            val textEnd = if (i + 1 < matches.size) matches[i + 1].range.first else body.length
            val chunk = body.substring(textStart, textEnd)
            if (chunk.isEmpty()) {
                trailingBoundary = start
                continue
            }
            trailingBoundary = null
            rawSpans.add(YrcSpan(start, start + duration, chunk))
        }
        if (rawSpans.isEmpty()) return null

        val lineEnd = lineStart + maxOf(0, lineDuration)
        val repaired = ArrayList<YrcSpan>(rawSpans.size)
        for (i in rawSpans.indices) {
            var start = rawSpans[i].start
            var end = rawSpans[i].end
            val text = rawSpans[i].text

            if (repaired.isNotEmpty()) {
                val previous = repaired[repaired.size - 1]
                if (start < previous.start - 50) return null
                if (start < previous.start) start = previous.start
            }

            if (end <= start) {
                if (LyricsTimestampParser.isJoinableGlue(text) && repaired.isNotEmpty()) {
                    val last = repaired[repaired.size - 1]
                    repaired[repaired.size - 1] = YrcSpan(last.start, last.end, last.text + text)
                    continue
                }
                val nextStart = if (i + 1 < rawSpans.size) rawSpans[i + 1].start else trailingBoundary
                val estimated = LyricsTimestampParser.roundedToIntExact(
                    LyricsTimestampParser.estimatedWordDuration(text) * 1000.0,
                ) ?: 250
                end = when {
                    nextStart != null && nextStart > start -> minOf(nextStart, start + maxOf(80, estimated))
                    lineEnd > start -> lineEnd
                    else -> start + maxOf(80, estimated)
                }
            }

            if (repaired.isNotEmpty() && repaired[repaired.size - 1].end > start) {
                val previous = repaired[repaired.size - 1]
                if (start > previous.start) {
                    repaired[repaired.size - 1] = previous.copy(end = start)
                } else {
                    val combinedEnd = maxOf(previous.end, end)
                    if (combinedEnd >= previous.start + 2) {
                        val split = previous.start + maxOf(1, (combinedEnd - previous.start) / 2)
                        repaired[repaired.size - 1] = previous.copy(end = split)
                        start = split
                        end = maxOf(split + 1, combinedEnd)
                    } else {
                        repaired[repaired.size - 1] = YrcSpan(
                            previous.start,
                            maxOf(previous.start + 1, combinedEnd),
                            previous.text + text,
                        )
                        continue
                    }
                }
            }

            if (end <= start) continue
            repaired.add(YrcSpan(start, end, text))
        }
        return repaired.ifEmpty { null }
    }

    private fun formatAligned(
        originalText: String,
        spans: List<YrcSpan>,
        prefix: String,
        relaxed: Boolean,
    ): String? {
        val isSignificant: (Char) -> Boolean = if (relaxed) {
            { c ->
                !LyricsTimestampParser.isLyricWhitespace(c) &&
                    !LyricsTimestampParser.isPunctuation(c) &&
                    !LyricsTimestampParser.isSymbol(c)
            }
        } else {
            { c -> !LyricsTimestampParser.isLyricWhitespace(c) }
        }
        var cursor = 0
        val mapped = ArrayList<YrcSpan>(spans.size)
        for (word in spans) {
            var count = word.text.count(isSignificant)
            if (count == 0) continue
            val start = cursor
            while (count > 0 && cursor < originalText.length) {
                val c = originalText[cursor++]
                if (isSignificant(c)) count--
            }
            if (count > 0) return null
            mapped.add(YrcSpan(word.start, word.end, originalText.substring(start, cursor)))
        }
        if (cursor < originalText.length) {
            val rest = originalText.substring(cursor)
            if (rest.any(isSignificant) || mapped.isEmpty()) return null
            val last = mapped[mapped.size - 1]
            mapped[mapped.size - 1] = last.copy(text = last.text + rest)
        }
        if (mapped.isEmpty()) return null
        val rebuilt = buildString { for (s in mapped) append(s.text) }
        if (rebuilt != originalText) return null
        return prefix + formatSpans(mapped)
    }

    private fun formatSpans(spans: List<YrcSpan>): String = buildString {
        for (span in spans) {
            append('<')
            append(formatTag(span.start))
            append('>')
            append(span.text)
            append('<')
            append(formatTag(span.end))
            append('>')
        }
    }

    private fun formatTag(ms: Int): String {
        val minutes = ms / 60000
        val seconds = (ms / 1000) % 60
        val millis = ms % 1000
        return "${pad2(minutes)}:${pad2(seconds)}.${pad3(millis)}"
    }

    private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()

    private fun pad3(value: Int): String = when {
        value < 10 -> "00$value"
        value < 100 -> "0$value"
        else -> value.toString()
    }

    private fun exactKey(text: String): String = text.filterNot(LyricsTimestampParser::isLyricWhitespace)

    private fun relaxedMatchKey(text: String): String = text.lowercase().filter { c ->
        !LyricsTimestampParser.isLyricWhitespace(c) &&
            !LyricsTimestampParser.isPunctuation(c) &&
            !LyricsTimestampParser.isSymbol(c)
    }
}
