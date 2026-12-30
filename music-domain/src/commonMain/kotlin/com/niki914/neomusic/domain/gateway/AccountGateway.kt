package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.UserProfile

interface AccountGateway {
    @Throws(Exception::class)
    suspend fun profile(credential: AuthCredential): UserProfile
    @Throws(Exception::class)
    suspend fun clearSessionCookies(credential: AuthCredential)
}
