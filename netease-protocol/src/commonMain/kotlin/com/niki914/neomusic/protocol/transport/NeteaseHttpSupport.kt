package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.DomainError
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.takeFrom
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

private val SCHEME_RE = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")

private val LOGIN_PHRASES = setOf(
    "", "未登录", "用户未登录", "需要登录", "请登录", "请先登录", "请重新登录",
    "请登录网易云音乐", "请先登录网易云音乐", "请登录后重试", "登录失效", "登录已失效",
    "登录过期", "登录已过期", "login required", "not logged in", "please log in",
    "please login", "please log in again", "login expired", "session expired",
)

private val GENERIC_SUCCESS_MESSAGES = setOf("success", "ok", "成功")

internal fun resolveRedirectUrl(base: Url, location: String): Url? = try {
    val trimmed = location.trim()
    val schemePrefix = SCHEME_RE.find(trimmed)?.groupValues?.get(1)?.lowercase()
    when {
        schemePrefix != null -> {
            if (schemePrefix != "http" && schemePrefix != "https") null else Url(trimmed)
        }
        trimmed.startsWith("//") -> Url("${base.protocol.name}:$trimmed")
        trimmed.startsWith("/") -> buildRelativeUrl(base, trimmed, isAbsolutePath = true)
        trimmed.startsWith("?") || trimmed.startsWith("#") -> {
            buildRelativeUrl(base, trimmed, isAbsolutePath = false, keepBasePath = true)
        }
        else -> buildRelativeUrl(base, trimmed, isAbsolutePath = false)
    }
} catch (_: IllegalArgumentException) {
    null
}

private fun buildRelativeUrl(
    base: Url,
    raw: String,
    isAbsolutePath: Boolean,
    keepBasePath: Boolean = false,
): Url {
    val withoutFragment = raw.substringBefore('#')
    val fragmentPart = if (raw.contains('#')) raw.substringAfter('#') else ""
    val pathPart = withoutFragment.substringBefore('?')
    val hasQuery = withoutFragment.contains('?')
    val queryPart = if (hasQuery) withoutFragment.substringAfter('?') else ""

    return URLBuilder().takeFrom(base).apply {
        fragment = fragmentPart
        if (!keepBasePath || hasQuery) {
            encodedParameters.clear()
            if (hasQuery && queryPart.isNotEmpty()) {
                queryPart.split('&').filter { it.isNotEmpty() }.forEach { pair ->
                    pair.substringBefore('=').takeIf { it.isNotEmpty() }?.let {
                        encodedParameters.append(it, pair.substringAfter('=', ""))
                    }
                }
            }
        }
        if (!keepBasePath) {
            encodedPath = if (isAbsolutePath) {
                pathPart
            } else {
                val parent = encodedPath.substringBeforeLast('/', "")
                if (parent.isEmpty()) "/$pathPart" else "$parent/$pathPart"
            }
        }
    }.build()
}

internal fun parseAndValidateEnvelope(bytes: ByteArray, requiresAuthFor301: Boolean): JsonObject {
    val obj = parseJsonObject(bytes) ?: throw DomainError.InvalidResponse()
    val code = obj.strictInt("code") ?: throw DomainError.InvalidResponse()
    if (code == 200) return obj
    val messages = extractMessages(obj)
    if (code == 401) throw DomainError.AuthenticationRequired
    if (code == 301) {
        if (requiresAuthFor301) throw DomainError.AuthenticationRequired
        val reason = messages.firstOrNull(::isBusinessMessageText) ?: throw DomainError.AuthenticationRequired
        throw DomainError.Server(code, reason)
    }
    throw DomainError.Server(code, messages.firstOrNull())
}

internal fun buildDecodingFallbackError(bytes: ByteArray, statusCode: Int, requiresAuthFor301: Boolean): DomainError {
    val obj = parseJsonObject(bytes) ?: return DomainError.InvalidResponse()
    val message = extractMessages(obj).firstOrNull()
    val code = obj.strictInt("code")
    if (code != null) {
        if (code == 401 || (code == 301 && (requiresAuthFor301 || message?.let(::isBusinessMessageText) != true))) {
            return DomainError.AuthenticationRequired
        }
        if (code != 200) return DomainError.Server(code, message)
        return if (message != null && !isGenericSuccessMessage(message)) {
            DomainError.Server(code, message)
        } else {
            DomainError.InvalidResponse()
        }
    }
    return if (message != null && (statusCode != 200 || !isGenericSuccessMessage(message))) {
        DomainError.Server(statusCode, message)
    } else {
        DomainError.InvalidResponse()
    }
}

internal fun isBusinessMessageText(message: String): Boolean =
    message.trim { it.isWhitespace() || it in ".。!！" }.replace("登陆", "登录").lowercase() !in LOGIN_PHRASES

private fun isGenericSuccessMessage(message: String): Boolean =
    message.trim().lowercase() in GENERIC_SUCCESS_MESSAGES

internal fun parseJsonObject(bytes: ByteArray): JsonObject? = try {
    Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

internal fun extractMessages(obj: JsonObject): List<String> = buildList(2) {
    listOf("message", "msg").forEach { key ->
        (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
    }
}

internal fun JsonObject.strictInt(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
