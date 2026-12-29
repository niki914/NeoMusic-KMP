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
