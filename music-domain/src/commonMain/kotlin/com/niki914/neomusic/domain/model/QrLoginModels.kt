package com.niki914.neomusic.domain.model

sealed interface QrLoginStatus {
    data object Waiting : QrLoginStatus
    data class Scanned(
        val nickname: String? = null,
        val avatarUrl: String? = null,
    ) : QrLoginStatus
    data object Expired : QrLoginStatus
    data class Confirmed(val credential: AuthCredential) : QrLoginStatus
}
