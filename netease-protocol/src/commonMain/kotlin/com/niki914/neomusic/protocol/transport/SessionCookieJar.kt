package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.AuthCredential
import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class StoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val hostOnly: Boolean,
    val expiresAtMs: Long?,
    val secure: Boolean,
)

internal data class CookieSnapshot(val generation: Long, val cookie: StoredCookie?)

internal fun sameOrigin(source: Url, target: Url): Boolean =
    source.protocol.name.equals("https", ignoreCase = true) &&
        target.protocol.name.equals("https", ignoreCase = true) &&
        source.host.isNotEmpty() &&
        source.host.equals(target.host, ignoreCase = true) &&
        (if (source.port == 0) 443 else source.port) == (if (target.port == 0) 443 else target.port)

internal fun sanitizeCookieValue(value: String): String =
    value.filter { it.code > 0x1F && it.code != 0x7F && it != ';' }

internal fun buildCookieHeader(fields: Map<String, String>, sessionCookie: StoredCookie?): String = buildList {
    fields.entries.sortedBy { it.key }.forEach { (k, v) -> add("$k=${sanitizeCookieValue(v)}") }
    sessionCookie?.let { add("${it.name}=${sanitizeCookieValue(it.value)}") }
}.joinToString("; ")

internal class SessionCookieJar(private val clockMillis: () -> Long) {
    private val mutex = Mutex()
    private val jars = mutableMapOf<String?, MutableList<StoredCookie>>()
    private val generations = mutableMapOf<String?, Long>()

    suspend fun snapshot(credential: AuthCredential?, url: Url): CookieSnapshot = mutex.withLock {
        val key = credential?.token
        val now = clockMillis()
        val gen = generations[key] ?: 0L
        val jar = jars[key] ?: return@withLock CookieSnapshot(gen, null)
        jar.removeAll { it.expiresAtMs != null && it.expiresAtMs <= now }
        CookieSnapshot(gen, jar.filter { matchesUrl(it, url, now) }.maxByOrNull { it.path.length })
    }

    suspend fun matches(credential: AuthCredential?, url: Url, cookie: StoredCookie): Boolean = mutex.withLock {
        val now = clockMillis()
        if (cookie.expiresAtMs != null && cookie.expiresAtMs <= now) return@withLock false
        jars[credential?.token]?.any {
            it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path &&
                it.value == cookie.value && matchesUrl(it, url, now)
        } == true
    }

    suspend fun accept(credential: AuthCredential?, expectedGen: Long, responseUrl: Url, setCookieHeaders: List<String>) {
        if (!responseUrl.protocol.name.equals("https", ignoreCase = true) || setCookieHeaders.isEmpty()) return
        val host = responseUrl.host.lowercase()
        val now = clockMillis()
        val parsed = setCookieHeaders.mapNotNull { parseNmtidCookie(it, responseUrl, host, now) }
        if (parsed.isEmpty()) return
        mutex.withLock {
            val key = credential?.token
            if ((generations[key] ?: 0L) != expectedGen) return@withLock
            val jar = jars.getOrPut(key) { mutableListOf() }
            for (cookie in parsed) {
                jar.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                if (cookie.value.isNotEmpty() && (cookie.expiresAtMs == null || cookie.expiresAtMs > now)) jar.add(cookie)
            }
        }
    }

    suspend fun clear(credential: AuthCredential) = mutex.withLock {
        val key = credential.token
        jars.remove(key)
        generations[key] = (generations[key] ?: 0L) + 1L
    }

    private fun matchesUrl(c: StoredCookie, url: Url, nowMs: Long): Boolean {
        if (c.expiresAtMs != null && c.expiresAtMs <= nowMs) return false
        if (c.secure && !url.protocol.name.equals("https", ignoreCase = true)) return false
        val host = url.host.lowercase()
        val domainOk = if (c.hostOnly) host == c.domain else host == c.domain.removePrefix(".") || host.endsWith(c.domain)
        if (!domainOk) return false
        val reqPath = url.encodedPath.ifEmpty { "/" }
        return reqPath == c.path || (reqPath.startsWith(c.path) && (c.path.endsWith("/") || reqPath.getOrNull(c.path.length) == '/'))
    }

    private fun parseNmtidCookie(header: String, url: Url, host: String, nowMs: Long): StoredCookie? {
        val parts = header.split(';')
        val first = parts.firstOrNull()?.trim() ?: return null
        val eq = first.indexOf('=').takeIf { it > 0 } ?: return null
        if (first.substring(0, eq).trim() != "NMTID") return null
        val value = first.substring(eq + 1).trim()
        var domainAttr: String? = null
        var pathAttr: String? = null
        var maxAgeSec: Long? = null
        var expiresMs: Long? = null
        var secure = false
        for (i in 1 until parts.size) {
            val attr = parts[i].trim()
            val aeq = attr.indexOf('=')
            val k = (if (aeq >= 0) attr.substring(0, aeq) else attr).trim().lowercase()
            val v = if (aeq >= 0) attr.substring(aeq + 1).trim() else ""
            when (k) {
                "domain" -> if (v.isNotEmpty()) domainAttr = v
                "path" -> if (v.startsWith("/")) pathAttr = v
                "max-age" -> maxAgeSec = v.toLongOrNull()
                "expires" -> expiresMs = parseHttpDateMillis(v)
                "secure" -> secure = true
            }
        }
        val domain = if (domainAttr == null) host else domainAttr.trimStart('.').lowercase().takeIf { it.isNotEmpty() }?.let { ".$it" } ?: return null
        val isProviderDomain = domain.startsWith(".") && domain.endsWith(".163.com")
        if (domain != host && !(isProviderDomain && (host == domain.removePrefix(".") || host.endsWith(domain)))) return null
        val path = pathAttr ?: url.encodedPath.takeIf { it.startsWith("/") }?.let { p ->
            p.lastIndexOf('/').let { if (it <= 0) "/" else p.substring(0, it) }
        } ?: "/"
        val expires = maxAgeSec?.let { if (it <= 0L) nowMs - 1L else nowMs + it * 1000L } ?: expiresMs
        return StoredCookie("NMTID", value, domain, path, domainAttr == null, expires, secure)
    }
}

private val MONTHS = mapOf("jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12)
private val HTTP_DATE_RE = Regex("""(?:[A-Za-z]{3,9},?\s+)?(\d{1,2})[\s-]([A-Za-z]{3})[\s-](\d{2,4})\s+(\d{2}):(\d{2}):(\d{2})""")

internal fun parseHttpDateMillis(value: String): Long? {
    val g = HTTP_DATE_RE.find(value)?.groupValues ?: return null
    val day = g[1].toIntOrNull() ?: return null
    val month = MONTHS[g[2].lowercase()] ?: return null
    val rawY = g[3].toIntOrNull() ?: return null
    val year = if (rawY < 70) 2000 + rawY else if (rawY < 100) 1900 + rawY else rawY
    val (h, m, s) = listOf(g[4].toIntOrNull() ?: return null, g[5].toIntOrNull() ?: return null, g[6].toIntOrNull() ?: return null)
    if (day !in 1..31 || h !in 0..23 || m !in 0..59 || s !in 0..59) return null
    val y = (if (month <= 2) year - 1 else year).toLong()
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (month.toLong() + if (month > 2) -3 else 9) + 2) / 5 + day - 1
    val days = era * 146_097 + (yoe * 365 + yoe / 4 - yoe / 100 + doy) - 719_468
    return (days * 86_400L + h * 3_600L + m * 60L + s) * 1000L
}
