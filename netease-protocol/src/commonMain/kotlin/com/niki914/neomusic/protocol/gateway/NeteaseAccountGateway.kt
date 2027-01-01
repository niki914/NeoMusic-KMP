package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.gateway.AccountGateway
import com.niki914.neomusic.domain.gateway.QrLoginGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.QrLoginStatus
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import com.niki914.neomusic.protocol.transport.WeapiRawResponse
import com.niki914.neomusic.protocol.transport.currentTimeMillis
import com.niki914.neomusic.protocol.transport.extractAuthCredential
import com.niki914.neomusic.protocol.transport.extractMessages
import com.niki914.neomusic.protocol.transport.isBusinessMessageText
import com.niki914.neomusic.protocol.transport.parseCookieString
import com.niki914.neomusic.protocol.transport.parseSetCookieHeaders
import com.niki914.neomusic.protocol.transport.strictInt
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

class NeteaseAccountGateway(
    private val client: NeteaseHttpClient,
) : AccountGateway, QrLoginGateway {
    override suspend fun profile(credential: AuthCredential): UserProfile {
        val envelope = client.eapiRaw(
            path = "/api/w/nuser/account/get",
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        val explicitlySignedOut = envelope.containsKey("account") &&
            envelope.containsKey("profile") &&
            envelope["account"] is JsonNull &&
            envelope["profile"] is JsonNull
        if (explicitlySignedOut) throw DomainError.AuthenticationRequired

        val profileObj = envelope["profile"] as? JsonObject ?: throw DomainError.InvalidResponse()
        val userId = (profileObj["userId"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.longOrNull
            ?.takeIf { it > 0L }
            ?: throw DomainError.InvalidResponse()
        val nickname = (profileObj["nickname"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw DomainError.InvalidResponse()
        val avatarUrl = (profileObj["avatarUrl"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.let(::normalizeAvatarUrl)
        return UserProfile(userId = userId, nickname = nickname, avatarUrl = avatarUrl)
    }

    override suspend fun clearSessionCookies(credential: AuthCredential) {
        client.clearSessionCookies(credential)
    }

    override suspend fun createQrKey(): String {
        val envelope = client.weapiRaw(
            "/api/login/qrcode/unikey",
            mapOf("type" to JsonPrimitive(1)),
        )
        return envelope.optString("unikey")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw DomainError.InvalidResponse()
    }

    override fun buildQrUrl(key: String): String {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) throw DomainError.RequestEncoding("QR key must not be blank")
        return "https://music.163.com/login?codekey=$trimmed"
    }

    override suspend fun checkQrStatus(key: String): QrLoginStatus {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) throw DomainError.RequestEncoding("QR key must not be blank")
        val response = client.weapiRawWithHeaders(
            "/api/login/qrcode/client/login",
            mapOf("key" to JsonPrimitive(trimmed), "type" to JsonPrimitive(1)),
        )
        val envelope = response.envelope
        val code = envelope.strictInt("code") ?: throw DomainError.InvalidResponse()
        return when (code) {
            800 -> QrLoginStatus.Expired
            801 -> QrLoginStatus.Waiting
            802 -> QrLoginStatus.Scanned(
                nickname = envelope.optString("nickname")?.trim()?.takeIf { it.isNotEmpty() },
                avatarUrl = envelope.optString("avatarUrl")?.let(::normalizeAvatarUrl),
            )
            803 -> QrLoginStatus.Confirmed(extractQrCredential(response))
            401 -> throw DomainError.AuthenticationRequired
            301 -> {
                val reason = extractMessages(envelope).firstOrNull(::isBusinessMessageText)
                    ?: throw DomainError.AuthenticationRequired
                throw DomainError.Server(code, reason)
            }
            else -> throw DomainError.Server(code, extractMessages(envelope).firstOrNull())
        }
    }

    private fun extractQrCredential(response: WeapiRawResponse): AuthCredential {
        val now = currentTimeMillis()
        val host = response.finalUrl.host
        val fromHeaders = try {
            extractAuthCredential(parseSetCookieHeaders(response.setCookieHeaders, host, now), now)
        } catch (e: DomainError.AuthenticationRequired) {
            null
        }
        if (fromHeaders != null) return fromHeaders
        val fromBody = response.envelope.optString("cookie")?.let { cookieString ->
            try {
                extractAuthCredential(parseCookieString(cookieString, host), now)
            } catch (e: DomainError.AuthenticationRequired) {
                null
            }
        }
        return fromBody ?: throw DomainError.InvalidResponse("QR login confirmed without MUSIC_U cookie")
    }

    private fun JsonObject.optString(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun normalizeAvatarUrl(raw: String): String? {
        val trimmed = raw.trim()
        val rest = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
            else -> return null
        }
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfter('@').substringBefore(':')
        if (host.isEmpty()) return null
        return "https://$rest"
    }
}
