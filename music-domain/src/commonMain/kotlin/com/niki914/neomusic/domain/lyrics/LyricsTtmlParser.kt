package com.niki914.neomusic.domain.lyrics

import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.LyricLine
import com.niki914.neomusic.domain.model.LyricWord

data class TtmlParseResult(val document: LyricDocument, val isValidTtml: Boolean)

object LyricsTtmlParser {
    const val DEFAULT_SOURCE = "AMLL 逐词库"

    fun parse(raw: String, source: String = DEFAULT_SOURCE): LyricDocument =
        parseResult(raw, source).document

    fun parseResult(raw: String, source: String = DEFAULT_SOURCE): TtmlParseResult {
        if (raw.isEmpty()) return TtmlParseResult(LyricDocument(source = source), isValidTtml = false)
        val input = if (raw.startsWith('\uFEFF')) raw.substring(1) else raw
        val builder = TtmlBuilder()
        val ok = LyricsXmlReader.parse(input, builder)
        if (!ok || !builder.sawTtmlRoot) {
            return TtmlParseResult(LyricDocument(source = source), isValidTtml = false)
        }
        return TtmlParseResult(builder.buildDocument(source), isValidTtml = true)
    }

    private sealed interface ElementRole {
        data object Ignored : ElementRole
        data class HeadTranslation(val key: String, val lang: String) : ElementRole
        data object Paragraph : ElementRole
        data object WordSpan : ElementRole
        data object InlineTranslation : ElementRole
        data object Other : ElementRole
    }

    private data class RawLine(
        val key: String?,
        var begin: Double,
        val end: Double?,
        val words: MutableList<LyricWord> = ArrayList(),
        val plainText: StringBuilder = StringBuilder(),
        val translations: MutableList<Pair<String, String>> = ArrayList(),
    )

    private data class ActiveWord(val begin: Double, val end: Double, val text: StringBuilder = StringBuilder())

    private data class ActiveTranslation(val lang: String, val text: StringBuilder = StringBuilder())

    private class TtmlBuilder : XmlEventHandler {
        private val stack = ArrayList<ElementRole>()
        private var ignoredDepth = 0
        private val rawLines = ArrayList<RawLine>()
        private var currentLine: RawLine? = null
        private var currentWord: ActiveWord? = null
        private var currentTranslation: ActiveTranslation? = null
        private val pendingWhitespace = StringBuilder()
        private val headTranslations = HashMap<String, MutableList<Pair<String, String>>>()
        private var activeHeadTranslation: Triple<String, String, StringBuilder>? = null
        private var headTranslationLang = ""
        var sawTtmlRoot = false
            private set

        override fun onStartElement(name: String, attributes: Map<String, String>) {
            val local = localName(name)
            if (stack.isEmpty() && local == "tt") sawTtmlRoot = true
            if (ignoredDepth > 0) {
                ignoredDepth++
                stack.add(ElementRole.Ignored)
                return
            }
            if (local == "translations" || local == "translation") {
                if (local == "translation") {
                    attribute(attributes, "lang")?.let { headTranslationLang = it }
                }
                stack.add(ElementRole.Other)
                return
            }
            if (local == "text" && currentLine == null) {
                val key = attribute(attributes, "for")
                if (key != null) {
                    val lang = attribute(attributes, "lang") ?: headTranslationLang
                    activeHeadTranslation = Triple(key, lang, StringBuilder())
                    stack.add(ElementRole.HeadTranslation(key, lang))
                    return
                }
            }
            if (local == "p") {
                val role = attribute(attributes, "role")?.lowercase()
                if (role == "x-bg" || role == "x-roman") {
                    ignoredDepth = 1
                    stack.add(ElementRole.Ignored)
                    return
                }
                val begin = parseTime(attribute(attributes, "begin"))
                val end = parseTime(attribute(attributes, "end"))
                val key = attribute(attributes, "key")
                currentLine = RawLine(key, begin ?: -1.0, end)
                pendingWhitespace.setLength(0)
                stack.add(ElementRole.Paragraph)
                return
            }
            if (local == "span" && currentLine != null) {
                val role = attribute(attributes, "role")?.lowercase()
                val ruby = attribute(attributes, "ruby")?.lowercase()
                if (role == "x-bg" || role == "x-roman" || ruby == "text" || ruby == "textcontainer") {
                    ignoredDepth = 1
                    stack.add(ElementRole.Ignored)
                    return
                }
                if (role == "x-translation") {
                    val lang = attribute(attributes, "lang").orEmpty()
                    currentTranslation = ActiveTranslation(lang)
                    stack.add(ElementRole.InlineTranslation)
                    return
                }
                if (currentWord == null) {
                    val begin = parseTime(attribute(attributes, "begin"))
                    if (begin != null) {
                        val end = parseTime(attribute(attributes, "end")) ?: begin
                        currentWord = ActiveWord(begin, end)
                        stack.add(ElementRole.WordSpan)
                        return
                    }
                }
            }
            stack.add(ElementRole.Other)
        }

        override fun onCharacters(text: String) {
            if (ignoredDepth > 0) return
            activeHeadTranslation?.let {
                it.third.append(text)
                return
            }
            currentTranslation?.let {
                it.text.append(text)
                return
            }
            currentWord?.let {
                it.text.append(text)
                return
            }
            val line = currentLine ?: return
            val normalized = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
            if (line.words.isNotEmpty() || pendingWhitespace.isNotEmpty()) {
                pendingWhitespace.append(normalized)
            } else if (line.plainText.isNotEmpty() || LyricsTimestampParser.trimWhitespace(normalized).isNotEmpty()) {
                line.plainText.append(normalized)
            }
        }

        override fun onEndElement(name: String) {
            if (stack.isEmpty()) return
            when (stack.removeAt(stack.size - 1)) {
                ElementRole.Ignored -> ignoredDepth = maxOf(0, ignoredDepth - 1)
                is ElementRole.HeadTranslation -> {
                    activeHeadTranslation?.let { (key, lang, sb) ->
                        val trimmed = sb.toString().trim()
                        if (trimmed.isNotEmpty()) {
                            headTranslations.getOrPut(key) { ArrayList() }.add(lang to trimmed)
                        }
                    }
                    activeHeadTranslation = null
                }
                ElementRole.InlineTranslation -> {
                    currentTranslation?.let { span ->
                        val trimmed = span.text.toString().trim()
                        if (trimmed.isNotEmpty()) currentLine?.translations?.add(span.lang to trimmed)
                    }
                    currentTranslation = null
                }
                ElementRole.WordSpan -> {
                    val word = currentWord
                    val line = currentLine
                    if (word != null && line != null) {
                        var text = word.text.toString()
                        if (pendingWhitespace.isNotEmpty()) {
                            val glue = collapseSpaces(pendingWhitespace.toString())
                            if (glue.isNotEmpty() && line.words.isNotEmpty()) text = glue + text
                            pendingWhitespace.setLength(0)
                        }
                        if (text.isNotEmpty()) {
                            val start = maxOf(0.0, word.begin)
                            val end = maxOf(start, word.end)
                            if (line.plainText.isNotEmpty()) {
                                text = line.plainText.toString() + text
                                line.plainText.setLength(0)
                            }
                            line.words.add(LyricWord(text, start, end))
                        }
                    }
                    currentWord = null
                }
                ElementRole.Paragraph -> {
                    currentLine?.let { line ->
                        val trailingGlue = LyricsTimestampParser.trimWhitespace(collapseSpaces(pendingWhitespace.toString()))
                        if (trailingGlue.isNotEmpty() && line.words.isNotEmpty()) {
                            val last = line.words[line.words.size - 1]
                            line.words[line.words.size - 1] = LyricWord(last.text + trailingGlue, last.startSeconds, last.endSeconds)
                        }
                        pendingWhitespace.setLength(0)
                        if (line.begin < 0.0) {
                            line.words.firstOrNull()?.let { line.begin = it.startSeconds }
                        }
                        if (line.begin >= 0.0) rawLines.add(line)
                    }
                    currentLine = null
                }
                ElementRole.Other -> Unit
            }
        }

        fun buildDocument(source: String): LyricDocument {
            val sorted = rawLines.sortedBy { it.begin }
            val lines = ArrayList<LyricLine>(sorted.size)
            var previousEnd: Double? = null
            for (raw in sorted) {
                val words = repairWords(raw.words, raw.end)
                val text = if (words.isNotEmpty()) {
                    buildString { for (w in words) append(w.text) }
                } else {
                    val fallback = buildString {
                        append(raw.plainText)
                        for (w in raw.words) append(w.text)
                    }
                    fallback.trim()
                }
                if (text.isEmpty()) continue
                val lineStart = words.firstOrNull()?.startSeconds ?: raw.begin
                if (previousEnd != null && lineStart - previousEnd > 4.0) {
                    lines.add(LyricLine(id = lines.size, timeSeconds = previousEnd, text = ""))
                }
                val candidates = ArrayList<Pair<String, String>>(raw.translations)
                raw.key?.let { key -> headTranslations[key]?.let(candidates::addAll) }
                val translation = preferredTranslation(candidates)
                lines.add(LyricLine(id = lines.size, timeSeconds = lineStart, text = text, translation = translation, words = words))
                val resolvedEnd = maxOf(raw.end ?: 0.0, words.lastOrNull()?.endSeconds ?: lineStart)
                previousEnd = if (previousEnd == null) resolvedEnd else maxOf(previousEnd, resolvedEnd)
            }
            val plainText = lines.map { it.text }.filter { it.isNotEmpty() }.joinToString("\n")
            return LyricDocument(lines = lines, plainText = plainText, source = source)
        }
    }

    private fun localName(elementName: String): String {
        val colon = elementName.lastIndexOf(':')
        return if (colon >= 0) elementName.substring(colon + 1).lowercase() else elementName.lowercase()
    }

    private fun attribute(attrs: Map<String, String>, target: String): String? {
        attrs[target]?.let { return it }
        val suffix = ":$target"
        for ((key, value) in attrs) {
            val lowered = key.lowercase()
            if (lowered == target || lowered.endsWith(suffix)) return value
        }
        return null
    }

    private fun parseTime(raw: String?): Double? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.endsWith("ms")) {
            val ms = trimmed.dropLast(2).toDoubleOrNull() ?: return null
            return if (ms.isFinite() && ms >= 0.0) ms / 1000.0 else null
        }
        if (trimmed.endsWith('s')) {
            val seconds = trimmed.dropLast(1).toDoubleOrNull() ?: return null
            return if (seconds.isFinite() && seconds >= 0.0) seconds else null
        }
        val parts = trimmed.split(':')
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
            2 -> {
                val m = parts[0].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                val s = parts[1].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                m * 60.0 + s
            }
            3 -> {
                val h = parts[0].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                val m = parts[1].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                val s = parts[2].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                h * 3600.0 + m * 60.0 + s
            }
            else -> null
        }
    }

    private fun collapseSpaces(raw: String): String =
        if (raw.isEmpty()) "" else if (raw.all(LyricsTimestampParser::isLyricWhitespace)) " " else raw

    private fun preferredTranslation(candidates: List<Pair<String, String>>): String {
        if (candidates.isEmpty()) return ""
        candidates.firstOrNull { (lang, _) ->
            val l = lang.lowercase()
            l == "zh-cn" || l == "zh-hans" || l == "zh"
        }?.let { return it.second }
        candidates.firstOrNull { (lang, _) -> lang.lowercase().startsWith("zh") }?.let { return it.second }
        return candidates[0].second
    }

    private fun repairWords(raw: List<LyricWord>, lineEnd: Double?): List<LyricWord> {
        val repaired = ArrayList<LyricWord>(raw.size)
        for (i in raw.indices) {
            var start = maxOf(0.0, raw[i].startSeconds)
            var end = maxOf(start, raw[i].endSeconds)
            val text = raw[i].text
            if (text.isEmpty()) continue
            if (repaired.isNotEmpty()) {
                val prev = repaired[repaired.size - 1]
                if (start < prev.startSeconds - 0.05) return emptyList()
                if (start < prev.startSeconds) start = prev.startSeconds
            }
            if (end <= start) {
                if (LyricsTimestampParser.isJoinableGlue(text) && repaired.isNotEmpty()) {
                    val last = repaired[repaired.size - 1]
                    repaired[repaired.size - 1] = LyricWord(last.text + text, last.startSeconds, last.endSeconds)
                    continue
                }
                val nextStart = if (i + 1 < raw.size) raw[i + 1].startSeconds else null
                end = when {
                    nextStart != null && nextStart > start -> minOf(nextStart, start + 0.35)
                    lineEnd != null && lineEnd > start -> lineEnd
                    else -> start + 0.25
                }
            }
            if (repaired.isNotEmpty() && repaired[repaired.size - 1].endSeconds > start) {
                val prev = repaired[repaired.size - 1]
                if (start > prev.startSeconds) {
                    repaired[repaired.size - 1] = LyricWord(prev.text, prev.startSeconds, start)
                } else {
                    val combinedEnd = maxOf(prev.endSeconds, end)
                    if (combinedEnd >= prev.startSeconds + 0.002) {
                        val mid = prev.startSeconds + maxOf(0.001, (combinedEnd - prev.startSeconds) / 2.0)
                        repaired[repaired.size - 1] = LyricWord(prev.text, prev.startSeconds, mid)
                        start = mid
                        end = maxOf(mid + 0.001, combinedEnd)
                    } else {
                        repaired[repaired.size - 1] = LyricWord(prev.text + text, prev.startSeconds, maxOf(prev.startSeconds + 0.001, combinedEnd))
                        continue
                    }
                }
            }
            if (end <= start) continue
            repaired.add(LyricWord(text, start, end))
        }
        if (repaired.isNotEmpty()) {
            val first = repaired[0]
            val trimmed = LyricsTimestampParser.trimLeadingHorizontalWhitespace(first.text)
            if (trimmed != first.text) {
                if (trimmed.isEmpty()) repaired.removeAt(0)
                else repaired[0] = LyricWord(trimmed, first.startSeconds, first.endSeconds)
            }
        }
        if (repaired.isNotEmpty()) {
            val last = repaired[repaired.size - 1]
            val trimmed = LyricsTimestampParser.trimTrailingHorizontalWhitespace(last.text)
            if (trimmed != last.text) {
                if (trimmed.isEmpty()) repaired.removeAt(repaired.size - 1)
                else repaired[repaired.size - 1] = LyricWord(trimmed, last.startSeconds, last.endSeconds)
            }
        }
        return repaired
    }
}
