// githooks:ignore-file file-token-limit
package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.AugmentedLyrics
import com.niki914.neomusic.domain.model.LyricAugmentedClock
import kotlin.math.abs

internal object LyricsYrcAugmenter {
    private val YRC_HEADER_REGEX = Regex("""^\[([0-9]+),([0-9]+)\]""")
    private val YRC_TAG_REGEX = Regex("""\(([0-9]+),([0-9]+),[0-9]+\)""")
    private const val MAX_TIME_MS = 60_000_000
    private const val MAX_MATCH_TOLERANCE_MS = 1000.0
    private const val MAX_RELIABLE_HYBRID_DRIFT_MS = 200.0
    private const val INTERLUDE_GAP_MS = 4000

    private val CREDIT_COPYRIGHT_MARKERS = listOf(
        "未经著作权人许可", "未经许可", "未经授权", "不得翻唱", "不得以任何方式",
        "本歌曲来自", "版权所有", "版权归", "纯音乐，请欣赏", "此歌曲为没有填词的纯音乐",
        "all rights reserved",
    )

    private val STRICT_CREDIT_ROLES = setOf(
        "作词", "作曲", "编曲", "词曲", "作词人", "作曲人", "编曲人",
        "制作人", "制作", "联合制作人", "执行制作人", "配唱制作人", "音乐制作", "音乐制作人",
        "监制", "执行监制", "总监制", "音乐总监", "艺术总监", "制作统筹", "艺人统筹", "项目统筹", "统筹",
        "出品", "出品人", "出品方", "发行", "发行方", "企划", "总策划", "策划", "文案", "宣发", "宣传", "营销", "推广",
        "录音", "录音师", "录音室", "录音棚", "人声录音", "人声录音师", "人声录音室",
        "混音", "混音师", "混音室", "混音棚", "混音工程", "混音工程师",
        "母带", "母带师", "母带处理", "母带工程", "母带工程师", "母带后期", "母带后期处理",
        "和声", "和声编写", "和声演唱", "和声设计", "合声", "合声编写", "伴唱", "配唱",
        "人声编辑", "音频编辑", "修音", "声乐指导",
        "弦乐", "弦乐编写", "弦乐监制", "弦乐团", "管弦乐", "管乐", "铜管",
        "吉他", "电吉他", "木吉他", "箱琴", "贝斯", "电贝斯", "鼓", "架子鼓", "打击乐",
        "钢琴", "键盘", "合成器", "大提琴", "小提琴", "中提琴", "低音提琴",
        "视觉", "视觉设计", "封面", "封面设计", "平面设计", "美工",
        "版权", "词曲版权", "版权运营", "鸣谢", "特别鸣谢",
        "翻译", "歌词翻译", "歌词制作", "滚动歌词", "lrc", "lrc制作", "op", "sp", "op/sp",
        "lyrics", "lyric", "lyricist", "words",
        "composer", "composed", "composition", "music",
        "arranger", "arranged", "arrangement",
        "producer", "produced", "executive producer", "co-producer", "vocal producer",
        "mix", "mixed", "mixing", "mixing engineer",
        "master", "mastered", "mastering", "mastering engineer",
        "recording", "recorded", "recording engineer", "recording studio", "studio",
        "vocals", "vocal", "backing vocals", "background vocals", "chorus",
        "written", "writer", "songwriter",
        "copyright", "publisher", "publishing", "label", "distributor",
    )

    private val EDGE_CREDIT_ROLES = setOf(
        "词", "曲", "编", "唱", "演唱", "原唱", "翻唱", "歌手", "艺人",
        "歌名", "歌曲", "专辑", "合音", "主唱",
        "singer", "artist", "song", "album", "title", "by",
    )

    private val CREDIT_ROLE_SEPARATORS = charArrayOf('/', '／', '、', '&', '+', '·', ',', '，')

    private data class YrcSpan(val start: Int, val end: Int, val text: String)
    private data class YrcCandidate(val ms: Int, val spans: List<YrcSpan>)
    private data class YrcFallbackEntry(val startMs: Int, val endMs: Int, val spans: List<YrcSpan>)
    private data class ClockPair(val lrcMs: Int, val yrcMs: Int)
    private data class UnmatchedEntry(val effectiveMs: Int, val text: String)
    private data class CombinedFallbackEntry(val startMs: Int, val endMs: Int, val order: Int, val formatted: String)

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
        val fallbackRelaxedKeys = sortedFallback.map { entry ->
            relaxedMatchKey(buildString { for (s in entry.spans) append(s.text) })
        }

        fun buildStandaloneFallback(
            preserving: List<UnmatchedEntry>,
            matchedPairs: List<ClockPair>,
            matchedYrcStartMs: Set<Int>,
        ): List<String> {
            if (sortedFallback.isEmpty()) return emptyList()
            val sortedPairs = matchedPairs.sortedBy { it.lrcMs }
            val missingEntries = ArrayList<CombinedFallbackEntry>()
            for (entry in preserving) {
                val relaxed = relaxedMatchKey(entry.text)
                if (relaxed.isEmpty()) continue
                val nearest = sortedPairs.minByOrNull { abs(it.lrcMs - entry.effectiveMs) }
                val shift = if (nearest != null) nearest.yrcMs - nearest.lrcMs else 0
                var alignedMs = maxOf(0, entry.effectiveMs + shift)
                val prevAnchor = sortedPairs.lastOrNull { it.lrcMs < entry.effectiveMs }
                val nextAnchor = sortedPairs.firstOrNull { it.lrcMs > entry.effectiveMs }
                alignedMs = when {
                    prevAnchor != null && nextAnchor != null && prevAnchor.yrcMs + 1 < nextAnchor.yrcMs - 1 ->
                        alignedMs.coerceIn(prevAnchor.yrcMs + 1, nextAnchor.yrcMs - 1)
                    prevAnchor != null -> maxOf(alignedMs, prevAnchor.yrcMs + 1)
                    nextAnchor != null && nextAnchor.yrcMs > 0 -> minOf(alignedMs, nextAnchor.yrcMs - 1)
                    else -> alignedMs
                }
                var covered = false
                for (index in sortedFallback.indices) {
                    val yrcEntry = sortedFallback[index]
                    if (yrcEntry.startMs in matchedYrcStartMs) {
                        if (abs(yrcEntry.startMs - alignedMs) <= 300) {
                            covered = true
                            break
                        }
                        continue
                    }
                    val inTimeWindow = (alignedMs >= yrcEntry.startMs - 800 && alignedMs <= yrcEntry.endMs + 800) ||
                        abs(yrcEntry.startMs - alignedMs) <= 1200
                    if (inTimeWindow) {
                        covered = true
                        break
                    }
                    if (fallbackRelaxedKeys[index] == relaxed && abs(yrcEntry.startMs - alignedMs) <= 5000) {
                        covered = true
                        break
                    }
                }
                if (!covered) {
                    missingEntries.add(
                        CombinedFallbackEntry(
                            startMs = alignedMs,
                            endMs = alignedMs,
                            order = sortedFallback.size + missingEntries.size,
                            formatted = "[${formatTag(alignedMs)}]${entry.text}",
                        ),
                    )
                }
            }
            val combined = ArrayList<CombinedFallbackEntry>(sortedFallback.size + missingEntries.size)
            for (index in sortedFallback.indices) {
                val entry = sortedFallback[index]
                combined.add(
                    CombinedFallbackEntry(
                        startMs = entry.startMs,
                        endMs = entry.endMs,
                        order = index,
                        formatted = "[${formatTag(entry.startMs)}]" + formatSpans(entry.spans),
                    ),
                )
            }
            combined.addAll(missingEntries)
            combined.sortWith { a, b ->
                if (a.startMs != b.startMs) a.startMs.compareTo(b.startMs) else a.order.compareTo(b.order)
            }
            val lines = ArrayList<String>(combined.size)
            var previousEndMs: Int? = null
            for (entry in combined) {
                val prev = previousEndMs
                if (prev != null && entry.startMs - prev > INTERLUDE_GAP_MS) {
                    lines.add("[${formatTag(prev)}]")
                }
                lines.add(entry.formatted)
                previousEndMs = if (prev == null) entry.endMs else maxOf(prev, entry.endMs)
            }
            return lines
        }

        val normalizedOriginal = LyricsTimestampParser.normalizeNewlines(original)
        if (normalizedOriginal.isBlank()) {
            val fallback = buildStandaloneFallback(emptyList(), emptyList(), emptySet())
            return AugmentedLyrics(
                text = fallback.joinToString("\n"),
                clock = if (fallback.isEmpty()) LyricAugmentedClock.ORIGINAL_LRC else LyricAugmentedClock.STANDALONE_YRC,
            )
        }

        val rawRows = normalizedOriginal.split('\n')
        val parsedTokens = rawRows.map(LyricsTimestampParser::parseLineTokens)
        var latestOffset: Double? = null
        var maxOriginalTime: Double? = null
        for (token in parsedTokens) {
            if (token.offsetSeconds != null) latestOffset = token.offsetSeconds
            val maxTok = token.times.maxOrNull()
            if (maxTok != null) maxOriginalTime = maxOf(maxOriginalTime ?: maxTok, maxTok)
        }
        val appliedOffset = if (
            latestOffset != null &&
            maxOriginalTime != null &&
            LyricsTimestampParser.milliseconds(maxOf(0.0, maxOriginalTime - latestOffset)) != null
        ) {
            latestOffset
        } else {
            0.0
        }
        val bakeOffset = appliedOffset != 0.0
        val creditRows = creditRowIndices(parsedTokens)

        var matchedLines = 0
        val matchedClockPairs = ArrayList<ClockPair>()
        val matchedYrcStartMs = HashSet<Int>()
        val unmatchedSungEntries = ArrayList<UnmatchedEntry>()
        var originalSungCount = 0
        var maxMatchedDriftMs = 0.0
        val seenOriginalMs = HashSet<Int>()
        var hasDuplicateOriginalTimestamp = false
        var hasOutOfOrderTimestamp = false
        var previousTimelineMs: Int? = null

        for (rowIndex in parsedTokens.indices) {
            val token = parsedTokens[rowIndex]
            if (token.metadataOnly || token.times.isEmpty()) continue
            if (token.remainder.isEmpty()) {
                val blankMs = token.times.mapNotNull { LyricsTimestampParser.milliseconds(maxOf(0.0, it - appliedOffset)) }
                if (token.times.size == 1) {
                    val ms = blankMs.firstOrNull()
                    if (ms != null) {
                        if (previousTimelineMs != null && ms < previousTimelineMs) {
                            hasOutOfOrderTimestamp = true
                        }
                        previousTimelineMs = maxOf(previousTimelineMs ?: ms, ms)
                    }
                }
                continue
            }
            if (rowIndex in creditRows) continue
            val effectiveTimes = token.times.mapNotNull { LyricsTimestampParser.milliseconds(maxOf(0.0, it - appliedOffset)) }
            if (token.times.size == 1) {
                val ms = effectiveTimes.firstOrNull()
                if (ms != null) {
                    if (previousTimelineMs != null && ms < previousTimelineMs) {
                        hasOutOfOrderTimestamp = true
                    }
                    previousTimelineMs = maxOf(previousTimelineMs ?: ms, ms)
                }
            }
            for (ms in effectiveTimes) {
                originalSungCount++
                if (!seenOriginalMs.add(ms)) hasDuplicateOriginalTimestamp = true
            }
        }

        val augmentedRows = rawRows.mapIndexed { rowIndex, row ->
            val token = parsedTokens[rowIndex]
            if (bakeOffset && token.metadataOnly && token.offsetSeconds != null && token.times.isEmpty()) {
                return@mapIndexed ""
            }
            if (token.times.size != 1) {
                if (token.times.size > 1 && !token.metadataOnly && rowIndex !in creditRows && token.remainder.isNotEmpty()) {
                    for (t in token.times) {
                        val effectiveTime = maxOf(0.0, t - appliedOffset)
                        val ms = LyricsTimestampParser.milliseconds(effectiveTime) ?: continue
                        val targetMs = effectiveTime * 1000.0
                        val exactMatch = exactCandidates[exactKey(token.remainder)]
                            ?.minByOrNull { abs(it.ms.toDouble() - targetMs) }
                        if (exactMatch != null && abs(exactMatch.ms.toDouble() - targetMs) <= MAX_MATCH_TOLERANCE_MS) {
                            matchedClockPairs.add(ClockPair(ms, exactMatch.ms))
                            matchedYrcStartMs.add(exactMatch.ms)
                        } else {
                            val relaxed = relaxedMatchKey(token.remainder)
                            val relaxedMatch = if (relaxed.isNotEmpty()) {
                                relaxedCandidates[relaxed]?.minByOrNull { abs(it.ms.toDouble() - targetMs) }
                            } else {
                                null
                            }
                            if (relaxedMatch != null && abs(relaxedMatch.ms.toDouble() - targetMs) <= MAX_MATCH_TOLERANCE_MS) {
                                matchedClockPairs.add(ClockPair(ms, relaxedMatch.ms))
                                matchedYrcStartMs.add(relaxedMatch.ms)
                            } else {
                                unmatchedSungEntries.add(UnmatchedEntry(ms, token.remainder))
                            }
                        }
                    }
                }
                if (bakeOffset && token.times.isNotEmpty()) {
                    val rewrittenTags = buildString {
                        for (t in token.times) {
                            val ms = LyricsTimestampParser.milliseconds(maxOf(0.0, t - appliedOffset)) ?: continue
                            append('[').append(formatTag(ms)).append(']')
                        }
                    }
                    return@mapIndexed rewrittenTags + token.remainder
                }
                return@mapIndexed row
            }

            val time = token.times[0]
            val effectiveTime = maxOf(0.0, time - appliedOffset)
            val prefix = if (bakeOffset) {
                val effectiveMs = LyricsTimestampParser.milliseconds(effectiveTime) ?: return@mapIndexed row
                "[${formatTag(effectiveMs)}]"
            } else {
                val endBracket = row.indexOf(']')
                if (endBracket < 0) return@mapIndexed row
                row.substring(0, endBracket + 1)
            }
            val targetMs = effectiveTime * 1000.0
            val isCredit = rowIndex in creditRows

            val exactMatch = exactCandidates[exactKey(token.remainder)]
                ?.minByOrNull { abs(it.ms.toDouble() - targetMs) }
            if (exactMatch != null && abs(exactMatch.ms.toDouble() - targetMs) <= MAX_MATCH_TOLERANCE_MS) {
                val formatted = formatAligned(token.remainder, exactMatch.spans, prefix, relaxed = false)
                if (formatted != null) {
                    if (!isCredit) {
                        matchedLines++
                        val roundedTarget = LyricsTimestampParser.roundedToIntExact(targetMs) ?: exactMatch.ms
                        matchedClockPairs.add(ClockPair(roundedTarget, exactMatch.ms))
                        matchedYrcStartMs.add(exactMatch.ms)
                        maxMatchedDriftMs = maxOf(maxMatchedDriftMs, abs(exactMatch.ms.toDouble() - targetMs))
                    }
                    return@mapIndexed formatted
                }
            }

            val relaxed = relaxedMatchKey(token.remainder)
            if (relaxed.isNotEmpty()) {
                val relaxedMatch = relaxedCandidates[relaxed]
                    ?.minByOrNull { abs(it.ms.toDouble() - targetMs) }
                if (relaxedMatch != null && abs(relaxedMatch.ms.toDouble() - targetMs) <= MAX_MATCH_TOLERANCE_MS) {
                    val formatted = formatAligned(token.remainder, relaxedMatch.spans, prefix, relaxed = true)
                    if (formatted != null) {
                        if (!isCredit) {
                            matchedLines++
                            val roundedTarget = LyricsTimestampParser.roundedToIntExact(targetMs) ?: relaxedMatch.ms
                            matchedClockPairs.add(ClockPair(roundedTarget, relaxedMatch.ms))
                            matchedYrcStartMs.add(relaxedMatch.ms)
                            maxMatchedDriftMs = maxOf(maxMatchedDriftMs, abs(relaxedMatch.ms.toDouble() - targetMs))
                        }
                        return@mapIndexed formatted
                    }
                }
            }

            if (!isCredit && token.remainder.isNotEmpty()) {
                LyricsTimestampParser.milliseconds(effectiveTime)?.let { effectiveMs ->
                    unmatchedSungEntries.add(UnmatchedEntry(effectiveMs, token.remainder))
                }
            }
            if (bakeOffset) prefix + token.remainder else row
        }

        val augmented = augmentedRows.joinToString("\n")
        val yrcCoversMostOfSong = sortedFallback.size >= 4 && sortedFallback.size * 10 >= originalSungCount * 9
        val hybridClockIsUnreliable = yrcCoversMostOfSong && (
            matchedLines < minOf(sortedFallback.size, originalSungCount) ||
                hasDuplicateOriginalTimestamp ||
                hasOutOfOrderTimestamp ||
                maxMatchedDriftMs > MAX_RELIABLE_HYBRID_DRIFT_MS
            )
        val isStructurallyIncompatible = matchedLines == 0 ||
            (sortedFallback.size >= 4 && matchedLines * 2 < sortedFallback.size)

        if (sortedFallback.isNotEmpty() && (isStructurallyIncompatible || hybridClockIsUnreliable)) {
            val preserved = if (isStructurallyIncompatible) emptyList() else unmatchedSungEntries
            val fallback = buildStandaloneFallback(preserved, matchedClockPairs, matchedYrcStartMs)
            return AugmentedLyrics(fallback.joinToString("\n"), LyricAugmentedClock.STANDALONE_YRC)
        }
        return AugmentedLyrics(augmented, LyricAugmentedClock.ORIGINAL_LRC)
    }

    private fun creditRowIndices(tokens: List<ParsedLineTokens>): Set<Int> {
        val timedIndices = tokens.indices.filter { idx ->
            val token = tokens[idx]
            !token.metadataOnly && token.times.isNotEmpty() && token.remainder.isNotEmpty()
        }
        if (timedIndices.isEmpty()) return emptySet()
        val credits = HashSet<Int>()
        for (index in timedIndices) {
            if (isCreditText(tokens[index].remainder, strictOnly = false)) credits.add(index)
            else break
        }
        for (index in timedIndices.asReversed()) {
            if (isCreditText(tokens[index].remainder, strictOnly = false)) credits.add(index)
            else break
        }
        for (index in timedIndices) {
            if (index !in credits && isCreditText(tokens[index].remainder, strictOnly = true)) {
                credits.add(index)
            }
        }
        return credits
    }

    private fun isCreditText(rawText: String, strictOnly: Boolean): Boolean {
        val text = LyricsTimestampParser.trimWhitespace(rawText)
        if (text.isEmpty()) return false
        val lower = text.lowercase()
        if (CREDIT_COPYRIGHT_MARKERS.any { lower.contains(it) }) return true
        val (rolePart, valuePart) = splitCreditRoleAndValue(text) ?: return false
        if (valuePart.isEmpty()) return false
        val normalizedRole = LyricsTimestampParser.trimWhitespace(rolePart).lowercase()
        if (normalizedRole.isEmpty()) return false
        if (isRecognizedCreditRole(normalizedRole, strictOnly)) return true
        val parts = normalizedRole.split(*CREDIT_ROLE_SEPARATORS)
            .map(LyricsTimestampParser::trimWhitespace)
            .filter { it.isNotEmpty() }
        return parts.size >= 2 && parts.all { isRecognizedCreditRole(it, strictOnly) }
    }

    private fun splitCreditRoleAndValue(text: String): Pair<String, String>? {
        val colonIdx = text.indexOfFirst { it == '：' || it == ':' }
        if (colonIdx >= 0) {
            val role = LyricsTimestampParser.trimWhitespace(text.substring(0, colonIdx))
            val value = LyricsTimestampParser.trimWhitespace(text.substring(colonIdx + 1))
            if (role.isNotEmpty() && role.length <= 28) return role to value
        }
        val byIdx = text.indexOf(" by ", ignoreCase = true)
        if (byIdx >= 0) {
            val role = LyricsTimestampParser.trimWhitespace(text.substring(0, byIdx))
            val value = LyricsTimestampParser.trimWhitespace(text.substring(byIdx + 4))
            if (role.isNotEmpty() && role.length <= 28) return role to value
        }
        return null
    }

    private fun isRecognizedCreditRole(role: String, strictOnly: Boolean): Boolean =
        role in STRICT_CREDIT_ROLES || (!strictOnly && role in EDGE_CREDIT_ROLES)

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
