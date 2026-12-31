package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.QrLoginStatus
import com.niki914.neomusic.domain.model.UserProfile

interface AccountGateway {
    @Throws(Exception::class)
    suspend fun profile(credential: AuthCredential): UserProfile
    @Throws(Exception::class)
    suspend fun clearSessionCookies(credential: AuthCredential)
}

interface QrLoginGateway {
    @Throws(Exception::class)
    suspend fun createQrKey(): String
    fun buildQrUrl(key: String): String
    @Throws(Exception::class)
    suspend fun checkQrStatus(key: String): QrLoginStatus
}
