package com.niki914.neomusic.domain.lyrics

internal interface XmlEventHandler {
    fun onStartElement(name: String, attributes: Map<String, String>)
    fun onCharacters(text: String)
    fun onEndElement(name: String)
}

internal object LyricsXmlReader {
    fun parse(input: String, handler: XmlEventHandler): Boolean {
        val len = input.length
        var pos = 0
        val openTags = ArrayList<String>()
        var sawRoot = false

        while (pos < len) {
            val lt = input.indexOf('<', pos)
            if (lt < 0) {
                val tail = unescapeEntities(input.substring(pos)) ?: return false
                if (openTags.isNotEmpty()) {
                    handler.onCharacters(tail)
                } else if (tail.any { !it.isWhitespace() }) {
                    return false
                }
                break
            }
            if (lt > pos) {
                val text = unescapeEntities(input.substring(pos, lt)) ?: return false
                if (openTags.isNotEmpty()) {
                    handler.onCharacters(text)
                } else if (text.any { !it.isWhitespace() }) {
                    return false
                }
            }
            pos = lt + 1
            if (pos >= len) return false

            when {
                input.startsWith("!--", pos) -> {
                    val end = input.indexOf("-->", pos + 3)
                    if (end < 0) return false
                    pos = end + 3
                }
                input.startsWith("![CDATA[", pos) -> {
                    if (openTags.isEmpty()) return false
                    val end = input.indexOf("]]>", pos + 8)
                    if (end < 0) return false
                    handler.onCharacters(input.substring(pos + 8, end))
                    pos = end + 3
                }
                input[pos] == '?' -> {
                    val end = input.indexOf("?>", pos + 1)
                    if (end < 0) return false
                    pos = end + 2
                }
                input[pos] == '!' -> {
                    if (openTags.isNotEmpty()) return false
                    val end = skipDeclaration(input, pos + 1)
                    if (end < 0) return false
                    pos = end
                }
                input[pos] == '/' -> {
                    pos++
                    val nameStart = pos
                    while (pos < len && isNameChar(input[pos])) pos++
                    val name = input.substring(nameStart, pos)
                    if (name.isEmpty()) return false
                    while (pos < len && isXmlSpace(input[pos])) pos++
                    if (pos >= len || input[pos] != '>') return false
                    pos++
                    if (openTags.isEmpty() || openTags.removeAt(openTags.size - 1) != name) return false
                    handler.onEndElement(name)
                }
                else -> {
                    if (openTags.isEmpty() && sawRoot) return false
                    if (!isNameStartChar(input[pos])) return false
                    val nameStart = pos
                    while (pos < len && isNameChar(input[pos])) pos++
                    val name = input.substring(nameStart, pos)
                    val attrs = LinkedHashMap<String, String>()
                    var selfClosing = false
                    while (true) {
                        val spaceStart = pos
                        while (pos < len && isXmlSpace(input[pos])) pos++
                        if (pos >= len) return false
                        if (input[pos] == '>') {
                            pos++
                            break
                        }
                        if (input[pos] == '/') {
                            if (pos + 1 >= len || input[pos + 1] != '>') return false
                            selfClosing = true
                            pos += 2
                            break
                        }
                        if (pos == spaceStart) return false
                        if (!isNameStartChar(input[pos])) return false
                        val attrStart = pos
                        while (pos < len && isNameChar(input[pos])) pos++
                        val attrName = input.substring(attrStart, pos)
                        while (pos < len && isXmlSpace(input[pos])) pos++
                        if (pos >= len || input[pos] != '=') return false
                        pos++
                        while (pos < len && isXmlSpace(input[pos])) pos++
                        if (pos >= len || (input[pos] != '"' && input[pos] != '\'')) return false
                        val quote = input[pos++]
                        val valStart = pos
                        val closeQuote = input.indexOf(quote, valStart)
                        if (closeQuote < 0) return false
                        val rawValue = input.substring(valStart, closeQuote)
                        if (rawValue.contains('<')) return false
                        val attrValue = unescapeEntities(rawValue) ?: return false
                        if (attrName in attrs) return false
                        attrs[attrName] = attrValue
                        pos = closeQuote + 1
                    }
                    if (openTags.isEmpty()) sawRoot = true
                    handler.onStartElement(name, attrs)
                    if (selfClosing) {
                        handler.onEndElement(name)
                    } else {
                        openTags.add(name)
                    }
                }
            }
        }
        return sawRoot && openTags.isEmpty()
    }

    private fun skipDeclaration(input: String, start: Int): Int {
        var pos = start
        var depth = 1
        var quote: Char? = null
        while (pos < input.length) {
            val c = input[pos++]
            if (quote != null) {
                if (c == quote) quote = null
            } else {
                when (c) {
                    '"', '\'' -> quote = c
                    '<' -> depth++
                    '>' -> {
                        depth--
                        if (depth == 0) return pos
                    }
                }
            }
        }
        return -1
    }

    private fun isXmlSpace(c: Char): Boolean = c == ' ' || c == '\t' || c == '\r' || c == '\n'

    private fun isNameStartChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c == ':' || c.code >= 0xC0

    private fun isNameChar(c: Char): Boolean =
        isNameStartChar(c) || c in '0'..'9' || c == '-' || c == '.'

    private fun unescapeEntities(text: String): String? {
        if (!text.contains('&')) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '&') {
                sb.append(c)
                i++
                continue
            }
            val semi = text.indexOf(';', i + 1)
            if (semi < 0) return null
            val entity = text.substring(i + 1, semi)
            when {
                entity == "amp" -> sb.append('&')
                entity == "lt" -> sb.append('<')
                entity == "gt" -> sb.append('>')
                entity == "quot" -> sb.append('"')
                entity == "apos" -> sb.append('\'')
                entity.startsWith("#x") || entity.startsWith("#X") -> {
                    val codePoint = entity.substring(2).toIntOrNull(16) ?: return null
                    if (!appendCodePoint(sb, codePoint)) return null
                }
                entity.startsWith('#') -> {
                    val codePoint = entity.substring(1).toIntOrNull(10) ?: return null
                    if (!appendCodePoint(sb, codePoint)) return null
                }
                else -> return null
            }
            i = semi + 1
        }
        return sb.toString()
    }

    private fun appendCodePoint(sb: StringBuilder, codePoint: Int): Boolean {
        if (codePoint < 0 || codePoint > 0x10FFFF || codePoint in 0xD800..0xDFFF) return false
        if (codePoint <= 0xFFFF) {
            sb.append(codePoint.toChar())
        } else {
            val adjusted = codePoint - 0x10000
            sb.append((0xD800 + (adjusted ushr 10)).toChar())
            sb.append((0xDC00 + (adjusted and 0x3FF)).toChar())
        }
        return true
    }
}
