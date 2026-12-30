package com.niki914.neomusic.protocol.parser

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.trimmedStr(key: String): String? =
    str(key)?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

internal fun JsonObject.flexibleLong(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString) return prim.content.trim().toLongOrNull()
    return prim.longOrNull ?: prim.doubleOrNull?.takeIf { it.isFinite() }?.toLong()
}

internal fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

internal fun JsonObject.flexibleInt(key: String): Int? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString) return prim.content.trim().toIntOrNull()
    return prim.intOrNull ?: prim.doubleOrNull?.takeIf { it.isFinite() && it % 1.0 == 0.0 }?.toInt()
}

internal fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

internal fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonObject.flexibleBool(key: String): Boolean? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim.isString) {
        return when (prim.content.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }
    prim.booleanOrNull?.let { return it }
    return prim.intOrNull?.let { it != 0 }
}

internal fun JsonElement?.isPresentNonNull(): Boolean = this != null && this !is JsonNull

object NeteaseUrlNormalizer {
    fun httpsUrl(raw: String?): String? {
        if (raw == null) return null
        val trimmed = raw.trim()
        val rest = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
            else -> return null
        }
        val authority = extractAuthority(rest)
        if (extractHost(authority).isEmpty()) return null
        return "https://$rest"
    }

    fun hasAuthorityCredentials(url: String): Boolean {
        val schemeIdx = url.indexOf("://")
        if (schemeIdx < 0) return false
        val authority = extractAuthority(url.substring(schemeIdx + 3))
        return '@' in authority
    }

    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        val schemeIdx = trimmed.indexOf("://")
        if (schemeIdx <= 0) return null
        val authority = extractAuthority(trimmed.substring(schemeIdx + 3))
        return extractHost(authority).ifEmpty { null }
    }

    fun lastPathComponent(url: String): String {
        val withoutQuery = url.trim().substringBefore('#').substringBefore('?')
        val schemeIdx = withoutQuery.indexOf("://")
        val path = if (schemeIdx >= 0) {
            val rest = withoutQuery.substring(schemeIdx + 3)
            val slash = rest.indexOf('/')
            if (slash >= 0) rest.substring(slash) else ""
        } else {
            withoutQuery
        }
        val trimmedPath = path.trimEnd('/')
        if (trimmedPath.isEmpty()) return ""
        return trimmedPath.substringAfterLast('/')
    }

    private fun extractAuthority(afterScheme: String): String =
        afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')

    private fun extractHost(authority: String): String {
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.startsWith("[")) {
            val closeIdx = hostPort.indexOf(']')
            return if (closeIdx > 1) hostPort.substring(0, closeIdx + 1) else ""
        }
        return hostPort.substringBefore(':')
    }
}

object NeteaseArtworkUrl {
    const val PIXEL_SIZE = 1024
    const val AVATAR_PIXEL_SIZE = 400
    val SUPPORTED_PIXEL_SIZES: Set<Int> = setOf(PIXEL_SIZE, AVATAR_PIXEL_SIZE)
    const val LEGACY_UNVERSIONED_PIXEL_SIZE = 1024

    private const val NON_SQUARE_AVATAR = "5639395138885805.jpg"
    private const val SQUARE_AVATAR_NAME = "18686200114669622.jpg"
    private const val SQUARE_AVATAR = "https://p1.music.126.net/VnZiScyynLG7atLIZ2YPkw==/18686200114669622.jpg"

    fun artist(img1v1Url: String?, picUrl: String?): String? {
        val square = img1v1Url?.trim().orEmpty()
        val chosen = when {
            square.isEmpty() -> picUrl
            square.contains(NON_SQUARE_AVATAR) -> SQUARE_AVATAR
            else -> square
        }
        return NeteaseUrlNormalizer.httpsUrl(chosen)
    }

    fun isDefaultArtistAvatar(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val name = NeteaseUrlNormalizer.lastPathComponent(url)
        return name == NON_SQUARE_AVATAR || name == SQUARE_AVATAR_NAME
    }

    fun storesSizedVariant(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val host = NeteaseUrlNormalizer.hostOf(trimmed)?.lowercase() ?: return false
        return host == "music.126.net" || host.endsWith(".music.126.net")
    }

    fun downloadUrl(canonical: String, pixelSize: Int = PIXEL_SIZE): String {
        if (!storesSizedVariant(canonical)) return canonical
        val hashIndex = canonical.indexOf('#')
        val withoutFragment = if (hashIndex >= 0) canonical.substring(0, hashIndex) else canonical
        val fragment = if (hashIndex >= 0) canonical.substring(hashIndex) else ""
        val base = withoutFragment.substringBefore('?')
        return "$base?param=${pixelSize}y${pixelSize}$fragment"
    }
}

object AsiaShanghaiDate {
    private const val OFFSET_SECONDS = 28_800L
    private const val SECONDS_PER_DAY = 86_400L

    fun releaseYear(publishTimeMs: Long?): Int? {
        if (publishTimeMs == null || publishTimeMs <= 0L) return null
        val shanghaiSeconds = floorDiv(publishTimeMs, 1_000L) + OFFSET_SECONDS
        return civilFromDays(floorDiv(shanghaiSeconds, SECONDS_PER_DAY)).first
    }

    fun formatClientTime(epochMillis: Long): String {
        val shanghaiSeconds = floorDiv(epochMillis, 1_000L) + OFFSET_SECONDS
        val days = floorDiv(shanghaiSeconds, SECONDS_PER_DAY)
        val secondOfDay = floorMod(shanghaiSeconds, SECONDS_PER_DAY)
        val (year, month, day) = civilFromDays(days)
        val hour = (secondOfDay / 3_600L).toInt()
        val minute = ((secondOfDay % 3_600L) / 60L).toInt()
        val second = (secondOfDay % 60L).toInt()
        return buildString(19) {
            appendPadded(year, 4)
            append('-')
            appendPadded(month, 2)
            append('-')
            appendPadded(day, 2)
            append(' ')
            appendPadded(hour, 2)
            append(':')
            appendPadded(minute, 2)
            append(':')
            appendPadded(second, 2)
        }
    }

    private fun StringBuilder.appendPadded(value: Int, width: Int) {
        val text = value.toString()
        repeat((width - text.length).coerceAtLeast(0)) { append('0') }
        append(text)
    }

    private fun civilFromDays(daysSinceEpoch: Long): Triple<Int, Int, Int> {
        val z = daysSinceEpoch + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = doy - (153L * mp + 2L) / 5L + 1L
        val m = mp + (if (mp < 10L) 3L else -9L)
        val year = (y + (if (m <= 2L) 1L else 0L)).toInt()
        return Triple(year, m.toInt(), d.toInt())
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if ((a xor b) < 0L && q * b != a) q - 1L else q
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b
}
