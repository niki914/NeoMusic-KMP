package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.AuthCredential

data class RawHttpCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val expiresAtMs: Long? = null,
)

fun extractAuthCredential(
    cookies: List<RawHttpCookie>,
    nowMs: Long = currentTimeMillis(),
): AuthCredential {
    val allowed = cookies.filter { cookie ->
        val domain = normalizeCookieDomain(cookie.domain)
        (domain == "music.163.com" || domain == "163.com") &&
            (cookie.name == "MUSIC_U" || cookie.name == "__csrf") &&
            (cookie.expiresAtMs == null || cookie.expiresAtMs > nowMs) &&
            cookie.value.trim().isNotEmpty()
    }
    fun value(name: String): String? =
        allowed.firstOrNull { it.name == name && normalizeCookieDomain(it.domain) == "music.163.com" }?.value
            ?: allowed.firstOrNull { it.name == name }?.value

    return AuthCredential.normalized(
        token = value("MUSIC_U") ?: "",
        csrfToken = value("__csrf"),
    )
}

private fun normalizeCookieDomain(domain: String): String =
    domain.trim { it == '.' }.lowercase()

fun splitSetCookieHeaders(headers: List<String>): List<String> =
    headers.flatMap(::splitCombinedSetCookieHeader)

private fun splitCombinedSetCookieHeader(header: String): List<String> {
    if (header.indexOf(',') < 0) return listOf(header)
    val result = mutableListOf<String>()
    var start = 0
    var inQuotes = false
    var i = 0
    while (i < header.length) {
        val c = header[i]
        if (c == '"' && (i == 0 || header[i - 1] != '\\')) {
            inQuotes = !inQuotes
        } else if (c == ',' && !inQuotes && startsNewCookiePair(header, i + 1)) {
            val piece = header.substring(start, i).trim()
            if (piece.isNotEmpty()) result += piece
            start = i + 1
        }
        i++
    }
    val tail = header.substring(start).trim()
    if (tail.isNotEmpty()) result += tail
    return result
}

private fun startsNewCookiePair(header: String, fromIndex: Int): Boolean {
    var j = fromIndex
    while (j < header.length && (header[j] == ' ' || header[j] == '\t')) j++
    var k = j
    while (k < header.length) {
        val ch = header[k]
        if (ch == '=') return k > j
        if (!isCookieTokenChar(ch)) return false
        k++
    }
    return false
}

private fun isCookieTokenChar(ch: Char): Boolean {
    val code = ch.code
    if (code <= 0x20 || code >= 0x7F) return false
    return ch !in "()<>@,;:\\\"/[]?={}"
}

fun parseSetCookieHeaders(
    headers: List<String>,
    defaultDomain: String,
    nowMs: Long = currentTimeMillis(),
): List<RawHttpCookie> = splitSetCookieHeaders(headers).mapNotNull { header ->
    val parts = header.split(';')
    val first = parts.firstOrNull()?.trim() ?: return@mapNotNull null
    val eq = first.indexOf('=').takeIf { it > 0 } ?: return@mapNotNull null
    val name = first.substring(0, eq).trim()
    if (name.isEmpty()) return@mapNotNull null
    val value = first.substring(eq + 1).trim()
    var domain = defaultDomain
    var path = "/"
    var maxAgeSec: Long? = null
    var expiresMs: Long? = null
    for (i in 1 until parts.size) {
        val attr = parts[i].trim()
        if (attr.isEmpty()) continue
        val aeq = attr.indexOf('=')
        val k = (if (aeq >= 0) attr.substring(0, aeq) else attr).trim().lowercase()
        val v = if (aeq >= 0) attr.substring(aeq + 1).trim() else ""
        when (k) {
            "domain" -> if (v.isNotEmpty()) domain = v
            "path" -> if (v.startsWith("/")) path = v
            "max-age" -> maxAgeSec = v.toLongOrNull()
            "expires" -> expiresMs = parseHttpDateMillis(v)
        }
    }
    val expires = maxAgeSec?.let { if (it <= 0L) nowMs - 1L else nowMs + it * 1000L } ?: expiresMs
    RawHttpCookie(name, value, domain, path, expires)
}

fun parseCookieString(cookieString: String, defaultDomain: String): List<RawHttpCookie> =
    cookieString.split(';').mapNotNull { part ->
        val trimmed = part.trim()
        if (trimmed.isEmpty()) return@mapNotNull null
        val eq = trimmed.indexOf('=')
        if (eq <= 0) return@mapNotNull null
        val name = trimmed.substring(0, eq).trim()
        if (name.isEmpty() || name.lowercase() in COOKIE_ATTRIBUTE_NAMES) return@mapNotNull null
        RawHttpCookie(name, trimmed.substring(eq + 1).trim(), defaultDomain)
    }

private val COOKIE_ATTRIBUTE_NAMES = setOf(
    "domain", "path", "expires", "max-age", "httponly", "secure", "samesite",
)
