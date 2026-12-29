package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.AugmentedLyrics
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.LyricLine
import com.niki914.neomusic.domain.model.LyricWord
import kotlin.math.abs

object LyricsDocumentParser {
    private const val TRANSLATION_MATCH_TOLERANCE_MS = 50
    private const val CROSS_CLOCK_TRANSLATION_TOLERANCE_MS = 1000

    private data class ParsedEntry(
        val words: List<LyricWord>,
        val rawTime: Double,
        val time: Double,
        val text: String,
    )

    private data class IndexedEntry(val row: Int, val time: Double, val text: String)

    private data class TimedText(val index: Int, val ms: Int, val text: String)

    private data class CandidatePair(
        val baseIndex: Int,
        val transPosition: Int,
        val distance: Int,
        val text: String,
    )

    private class Segment {
        var offset: Double? = null
        var maximumTime: Double? = null
        var nonEmptyCount: Int = 0

        fun include(token: ParsedLineTokens, latest: Boolean) {
            val tokOffset = token.offsetSeconds
            if (tokOffset != null && (latest || offset == null)) {
                offset = tokOffset
            }
            val maxTokTime = token.times.maxOrNull()
            if (maxTokTime != null) {
                maximumTime = maxOf(maximumTime ?: maxTokTime, maxTokTime)
                if (token.remainder.isNotEmpty()) nonEmptyCount += token.times.size
            }
        }

        val appliedOffset: Double
            get() {
                val off = offset ?: return 0.0
                val maxTime = maximumTime ?: return 0.0
                return if (LyricsTimestampParser.milliseconds(maxOf(0.0, maxTime - off)) != null) off else 0.0
            }
    }

    private class Timeline(rawLines: List<String>) {
        val tokens: List<ParsedLineTokens> = rawLines.map(LyricsTimestampParser::parseLineTokens)
        val indexed: List<IndexedEntry>

        init {
            val items = ArrayList<IndexedEntry>(tokens.size)
            for (row in tokens.indices) {
                val token = tokens[row]
                for (time in token.times) {
                    items.add(IndexedEntry(row, time, token.remainder))
                }
            }
            items.sortBy { it.time }
            indexed = items
        }

        fun entries(rows: IntRange): List<ParsedEntry> {
            val segment = Segment()
            for (row in rows) segment.include(tokens[row], latest = true)
            val offset = segment.appliedOffset
            val scoped = indexed.filter { it.row in rows }
            return scoped.mapIndexed { position, entry ->
                val token = tokens[entry.row]
                val shift = entry.time - (token.times.firstOrNull() ?: entry.time) - offset
                val words = token.words.mapTo(ArrayList(token.words.size)) { w ->
                    LyricWord(w.text, maxOf(0.0, w.startSeconds + shift), maxOf(0.0, w.endSeconds + shift))
                }
                if (token.hasOpenFinalWord && words.isNotEmpty()) {
                    val last = words[words.size - 1]
                    var nextStart: Double? = null
                    for (nextIdx in position + 1 until scoped.size) {
                        val candidate = scoped[nextIdx]
                        if (candidate.text.isNotEmpty() && candidate.time > entry.time) {
                            nextStart = maxOf(0.0, candidate.time - offset)
                            break
                        }
                    }
                    if (nextStart != null && nextStart > last.startSeconds && last.endSeconds > nextStart) {
                        words[words.size - 1] = LyricWord(last.text, last.startSeconds, nextStart)
                    }
                }
                val validWords = if (words.all { it.endSeconds > it.startSeconds }) words else emptyList()
                ParsedEntry(validWords, entry.time, maxOf(0.0, entry.time - offset), entry.text)
            }
        }

        fun document(rows: IntRange, source: String = ""): LyricDocument =
            documentFrom(entries(rows), rows, source)

        fun documentFrom(entries: List<ParsedEntry>, rows: IntRange, source: String = ""): LyricDocument {
            val lines = entries.mapIndexed { index, entry ->
                LyricLine(id = index, timeSeconds = entry.time, text = entry.text, words = entry.words)
            }
            val plain = if (lines.isEmpty()) {
                val kept = ArrayList<String>()
                for (row in rows) {
                    val token = tokens[row]
                    if (token.times.isNotEmpty() || token.metadataOnly) continue
                    if (token.remainder.isEmpty()) {
                        if (kept.isNotEmpty() && kept.last().isNotEmpty()) kept.add("")
                    } else {
                        kept.add(token.remainder)
                    }
                }
                while (kept.isNotEmpty() && kept.last().isEmpty()) kept.removeAt(kept.size - 1)
                kept
            } else {
                lines.map { it.text }
            }
            return LyricDocument(lines = lines, plainText = plain.joinToString("\n"), source = source)
        }

        fun stackedSplit(): Int? {
            var maxSeenEarliest: Double? = null
            var splitStart = 0
            val splits = ArrayList<Int>()
            for (row in tokens.indices) {
                val token = tokens[row]
                val earliest = token.times.minOrNull()
                if (earliest != null) {
                    val previousMax = maxSeenEarliest
                    if (previousMax != null && earliest < previousMax - 0.001 && splits.lastOrNull() != splitStart) {
                        splits.add(splitStart)
                    }
                    maxSeenEarliest = maxOf(maxSeenEarliest ?: earliest, earliest)
                } else if (token.metadataOnly || token.remainder.isEmpty()) {
                    continue
                }
                splitStart = row + 1
            }
            if (splits.isEmpty()) return null

            val candidateSuffixes = HashMap<Int, Segment>()
            val suffix = Segment()
            var nextIdx = splits.size - 1
            for (row in tokens.indices.reversed()) {
                suffix.include(tokens[row], latest = false)
                if (row == splits[nextIdx]) {
                    val copy = Segment().apply {
                        offset = suffix.offset
                        maximumTime = suffix.maximumTime
                        nonEmptyCount = suffix.nonEmptyCount
                    }
                    candidateSuffixes[row] = copy
                    nextIdx--
                    if (nextIdx < 0) break
                }
            }

            val timedText = indexed.filter { it.text.isNotEmpty() }
            val prefix = Segment()
            var prefixEnd = 0
            for (split in splits) {
                for (row in prefixEnd until split) prefix.include(tokens[row], latest = true)
                prefixEnd = split
                val suf = candidateSuffixes[split] ?: continue
                if (prefix.nonEmptyCount <= 0 || suf.nonEmptyCount <= 0) continue
                if (qualifies(split, prefix, suf, timedText)) return split
            }
            return null
        }

        private fun qualifies(split: Int, prefix: Segment, suffix: Segment, timedText: List<IndexedEntry>): Boolean {
            val baseOffset = prefix.appliedOffset
            val translationOffset = suffix.appliedOffset
            val tolerance = TRANSLATION_MATCH_TOLERANCE_MS
            val maxMisses = suffix.nonEmptyCount / 4
            val requiredMatches = suffix.nonEmptyCount - maxMisses
            val count = timedText.size
            var matched = 0
            var missed = 0
            var nonzero = 0
            var lower = 0
            for (translation in timedText) {
                if (translation.row < split) continue
                val target = LyricsTimestampParser.milliseconds(maxOf(0.0, translation.time - translationOffset)) ?: continue
                val earliest = target - tolerance
                while (lower < count) {
                    val ms = LyricsTimestampParser.milliseconds(maxOf(0.0, timedText[lower].time - baseOffset)) ?: Int.MAX_VALUE
                    if (ms < earliest) lower++ else break
                }
                var hasMatch = false
                var scan = lower
                while (scan < count) {
                    val item = timedText[scan]
                    val ms = LyricsTimestampParser.milliseconds(maxOf(0.0, item.time - baseOffset)) ?: break
                    if (ms - target > tolerance) break
                    if (item.row < split && item.text != translation.text) {
                        hasMatch = true
                        break
                    }
                    scan++
                }
                if (hasMatch) {
                    matched++
                    if (target > 0) nonzero++
                } else {
                    missed++
                    if (missed > maxMisses) return false
                }
                if (matched >= requiredMatches && nonzero >= 2) return true
            }
            if (matched < requiredMatches || nonzero != 1 || suffix.nonEmptyCount != 1) return false
            val first = timedText.firstOrNull { it.row < split } ?: return false
            val last = timedText.lastOrNull { it.row < split } ?: return false
            return LyricsTimestampParser.milliseconds(maxOf(0.0, first.time - baseOffset)) ==
                LyricsTimestampParser.milliseconds(maxOf(0.0, last.time - baseOffset))
        }
    }

    fun parse(raw: String, source: String = ""): LyricDocument {
        val lines = LyricsTimestampParser.normalizeNewlines(raw).split('\n')
        val timeline = Timeline(lines)
        return timeline.document(timeline.tokens.indices, source)
    }

    fun storedText(original: String, translation: String): String {
        val trimmed = translation.trim()
        if (trimmed.isEmpty()) return original
        return "$original\n${LyricDocument.STORED_TRANSLATION_MARKER}\n$trimmed"
    }

    fun decodeStored(raw: String, source: String = ""): LyricDocument =
        decodeSingleStream(raw, source)

    fun merge(original: String, translation: String, source: String = ""): LyricDocument {
        val translated = parse(translation)
        if (translated.lines.none { it.text.isNotEmpty() }) {
            return decodeSingleStream(original, source)
        }
        val base = parse(original)
        if (base.lines.isEmpty()) return base
        val fallbackTolerance = if (base.hasWordTimings) CROSS_CLOCK_TRANSLATION_TOLERANCE_MS else null
        val lines = attachTranslations(
            lines = base.lines,
            translationLines = translated.lines,
            toleranceMs = TRANSLATION_MATCH_TOLERANCE_MS,
            fallbackToleranceMs = fallbackTolerance,
        )
        return LyricDocument(lines = lines, plainText = lines.joinToString("\n") { it.text }, source = source)
    }

    fun attachTranslations(
        lines: List<LyricLine>,
        translationLines: List<LyricLine>,
        toleranceMs: Int = TRANSLATION_MATCH_TOLERANCE_MS,
        fallbackToleranceMs: Int? = null,
    ): List<LyricLine> {
        val nonEmptyTranslated = timedText(translationLines)
        val eligibleBase = timedText(lines)
        val matchedByBaseIndex = Array(lines.size) { "" }

        if (nonEmptyTranslated.isNotEmpty() && eligibleBase.isNotEmpty()) {
            val usedBase = HashSet<Int>()
            val usedTrans = HashSet<Int>()

            fun matchPass(windowMs: Int) {
                val candidates = ArrayList<CandidatePair>(nonEmptyTranslated.size * 2)
                for (transPos in nonEmptyTranslated.indices) {
                    if (transPos in usedTrans) continue
                    val item = nonEmptyTranslated[transPos]
                    for (candidate in nearbyText(eligibleBase, item.ms, windowMs)) {
                        if (candidate.index in usedBase || candidate.text == item.text) continue
                        val distance = abs(candidate.ms - item.ms)
                        if (distance <= windowMs) {
                            candidates.add(CandidatePair(candidate.index, transPos, distance, item.text))
                        }
                    }
                }
                candidates.sortWith { lhs, rhs ->
                    when {
                        lhs.distance != rhs.distance -> lhs.distance.compareTo(rhs.distance)
                        lhs.baseIndex != rhs.baseIndex -> lhs.baseIndex.compareTo(rhs.baseIndex)
                        else -> lhs.transPosition.compareTo(rhs.transPosition)
                    }
                }
                for (pair in candidates) {
                    if (pair.baseIndex in usedBase || pair.transPosition in usedTrans) continue
                    usedBase.add(pair.baseIndex)
                    usedTrans.add(pair.transPosition)
                    matchedByBaseIndex[pair.baseIndex] = pair.text
                }
            }

            matchPass(toleranceMs)
            if (fallbackToleranceMs != null &&
                fallbackToleranceMs > toleranceMs &&
                usedTrans.size < nonEmptyTranslated.size &&
                usedBase.size < eligibleBase.size
            ) {
                matchPass(fallbackToleranceMs)
            }
        }

        return lines.mapIndexed { index, line ->
            line.copy(translation = matchedByBaseIndex[index])
        }
    }

    fun augment(original: String, yrc: String): String = LyricsYrcAugmenter.augment(original, yrc)

    fun augmentWithClock(original: String, yrc: String): AugmentedLyrics =
        LyricsYrcAugmenter.augmentWithClock(original, yrc)

    private fun decodeSingleStream(raw: String, source: String): LyricDocument {
        val rawLines = LyricsTimestampParser.normalizeNewlines(raw).split('\n')
        val markerIndex = rawLines.indexOfFirst {
            LyricsTimestampParser.trimWhitespace(it) == LyricDocument.STORED_TRANSLATION_MARKER
        }
        if (markerIndex >= 0) {
            val original = rawLines.subList(0, markerIndex).joinToString("\n")
            val translation = rawLines.subList(markerIndex + 1, rawLines.size).joinToString("\n")
            return merge(original, translation, source)
        }

        val timeline = Timeline(rawLines)
        val split = timeline.stackedSplit()
        if (split != null) {
            val base = timeline.document(0 until split)
            val translation = timeline.document(split until timeline.tokens.size)
            val lines = attachTranslations(base.lines, translation.lines)
            return LyricDocument(lines = lines, plainText = lines.joinToString("\n") { it.text }, source = source)
        }

        val range = timeline.tokens.indices
        val entries = timeline.entries(range)
        val folded = foldInterleavedTranslations(entries)
        if (folded != null) {
            return LyricDocument(lines = folded, plainText = folded.joinToString("\n") { it.text }, source = source)
        }
        return timeline.documentFrom(entries, range, source)
    }

    private fun timedText(lines: List<LyricLine>): List<TimedText> {
        val result = ArrayList<TimedText>(lines.size)
        for (i in lines.indices) {
            val line = lines[i]
            if (line.text.isEmpty()) continue
            val ms = LyricsTimestampParser.milliseconds(line.timeSeconds) ?: continue
            result.add(TimedText(i, ms, line.text))
        }
        return result
    }

    private fun nearbyText(lines: List<TimedText>, ms: Int, toleranceMs: Int): List<TimedText> {
        var lower = 0
        var upper = lines.size
        val earliest = ms - toleranceMs
        while (lower < upper) {
            val middle = lower + (upper - lower) / 2
            if (lines[middle].ms < earliest) lower = middle + 1 else upper = middle
        }
        val result = ArrayList<TimedText>()
        var idx = lower
        while (idx < lines.size && lines[idx].ms - ms <= toleranceMs) {
            result.add(lines[idx])
            idx++
        }
        return result
    }

    private fun foldInterleavedTranslations(entries: List<ParsedEntry>): List<LyricLine>? {
        if (entries.size < 2) return null
        class Group(val rawMs: Int, val time: Double, val texts: MutableList<String>, var words: List<LyricWord>)

        val groups = ArrayList<Group>(entries.size)
        for (entry in entries) {
            val rawMs = LyricsTimestampParser.milliseconds(entry.rawTime) ?: continue
            val last = groups.lastOrNull()
            if (last != null && last.rawMs == rawMs) {
                if (last.texts.all { it.isEmpty() }) last.words = entry.words
                last.texts.add(entry.text)
            } else {
                groups.add(Group(rawMs, entry.time, mutableListOf(entry.text), entry.words))
            }
        }

        var nonZeroNonEmptyGroups = 0
        var nonZeroPairedGroups = 0
        val distinctTextsPerGroup = groups.map { group ->
            val distinct = LinkedHashSet<String>()
            for (t in group.texts) if (t.isNotEmpty()) distinct.add(t)
            if (group.rawMs > 0 && distinct.isNotEmpty()) {
                nonZeroNonEmptyGroups++
                if (distinct.size >= 2) nonZeroPairedGroups++
            }
            distinct.toList()
        }

        val qualifies = nonZeroPairedGroups >= 2 || (nonZeroPairedGroups == 1 && nonZeroNonEmptyGroups == 1)
        if (!qualifies) return null

        return groups.mapIndexed { index, group ->
            val distinct = distinctTextsPerGroup[index]
            val primary = distinct.firstOrNull().orEmpty()
            val translation = if (distinct.size > 1) distinct.drop(1).joinToString("\n") else ""
            LyricLine(id = index, timeSeconds = group.time, text = primary, translation = translation, words = group.words)
        }
    }
}
