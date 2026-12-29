package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.UserProfile

interface AccountGateway {
    suspend fun profile(credential: AuthCredential): UserProfile
    suspend fun clearSessionCookies(credential: AuthCredential)
}
