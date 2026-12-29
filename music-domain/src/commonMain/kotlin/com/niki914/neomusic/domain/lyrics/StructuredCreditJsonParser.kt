package com.niki914.neomusic.domain.lyrics

internal sealed interface StructuredCreditLine {
    data object Metadata : StructuredCreditLine
    data class Text(val value: String) : StructuredCreditLine
}

internal object StructuredCreditJsonParser {
    fun parse(text: String): StructuredCreditLine? {
        if (!text.startsWith('{') || !text.endsWith('}')) return null
        val reader = MiniJsonReader(text)
        val obj = reader.readObjectOrNull() ?: return null
        reader.skipWhitespace()
        if (!reader.isAtEnd()) return null
        val components = obj["c"] as? List<*> ?: return null
        val tVal = obj["t"]
        if (tVal is MiniJsonNumber || tVal is String) {
            return StructuredCreditLine.Metadata
        }
        val builder = StringBuilder()
        for (item in components) {
            val map = item as? Map<*, *> ?: continue
            val tx = map["tx"] as? String ?: continue
            builder.append(tx)
        }
        val flattened = LyricsTimestampParser.trimWhitespace(builder.toString())
        return if (flattened.isEmpty()) StructuredCreditLine.Metadata else StructuredCreditLine.Text(flattened)
    }

    private data class MiniJsonNumber(val raw: String)

    private class MiniJsonReader(private val input: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= input.length

        fun skipWhitespace() {
            while (pos < input.length) {
                val c = input[pos]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++ else break
            }
        }

        fun readObjectOrNull(): Map<String, Any?>? {
            skipWhitespace()
            if (pos >= input.length || input[pos] != '{') return null
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (pos < input.length && input[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = readStringOrNull() ?: return null
                skipWhitespace()
                if (pos >= input.length || input[pos] != ':') return null
                pos++
                val value = readValueOrSentinel()
                if (value === INVALID) return null
                map[key] = value
                skipWhitespace()
                if (pos >= input.length) return null
                when (input[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> return null
                }
            }
        }

        private fun readArrayOrNull(): List<Any?>? {
            if (pos >= input.length || input[pos] != '[') return null
            pos++
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (pos < input.length && input[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                val value = readValueOrSentinel()
                if (value === INVALID) return null
                list.add(value)
                skipWhitespace()
                if (pos >= input.length) return null
                when (input[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> return null
                }
            }
        }

        private fun readValueOrSentinel(): Any? {
            skipWhitespace()
            if (pos >= input.length) return INVALID
            return when (input[pos]) {
                '{' -> readObjectOrNull() ?: INVALID
                '[' -> readArrayOrNull() ?: INVALID
                '"' -> readStringOrNull() ?: INVALID
                't' -> if (consumeLiteral("true")) true else INVALID
                'f' -> if (consumeLiteral("false")) false else INVALID
                'n' -> if (consumeLiteral("null")) null else INVALID
                else -> readNumberOrSentinel()
            }
        }

        private fun consumeLiteral(literal: String): Boolean {
            if (!input.startsWith(literal, pos)) return false
            pos += literal.length
            return true
        }

        private fun readNumberOrSentinel(): Any {
            val start = pos
            if (input[pos] == '-') pos++
            if (pos >= input.length || !LyricsTimestampParser.isAsciiDigit(input[pos])) return INVALID
            if (input[pos] == '0') {
                pos++
            } else {
                while (pos < input.length && LyricsTimestampParser.isAsciiDigit(input[pos])) pos++
            }
            if (pos < input.length && input[pos] == '.') {
                pos++
                if (pos >= input.length || !LyricsTimestampParser.isAsciiDigit(input[pos])) return INVALID
                while (pos < input.length && LyricsTimestampParser.isAsciiDigit(input[pos])) pos++
            }
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                pos++
                if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
                if (pos >= input.length || !LyricsTimestampParser.isAsciiDigit(input[pos])) return INVALID
                while (pos < input.length && LyricsTimestampParser.isAsciiDigit(input[pos])) pos++
            }
            return MiniJsonNumber(input.substring(start, pos))
        }

        private fun readStringOrNull(): String? {
            if (pos >= input.length || input[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < input.length) {
                val c = input[pos++]
                if (c == '"') return sb.toString()
                if (c < ' ') return null
                if (c == '\\') {
                    if (pos >= input.length) return null
                    when (val esc = input[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > input.length) return null
                            val hex = input.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16) ?: return null
                            pos += 4
                            sb.append(code.toChar())
                        }
                        else -> return null
                    }
                } else {
                    sb.append(c)
                }
            }
            return null
        }

        companion object {
            private val INVALID = Any()
        }
    }
}
