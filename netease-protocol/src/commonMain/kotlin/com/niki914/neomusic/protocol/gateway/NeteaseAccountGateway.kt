package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.gateway.AccountGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

class NeteaseAccountGateway(
    private val client: NeteaseHttpClient,
) : AccountGateway {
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
