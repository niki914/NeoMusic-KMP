package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable

@Serializable
data class UserProfile(
    val userId: Long = 0L,
    val nickname: String = "",
    val avatarUrl: String? = null,
    val signature: String? = null,
)
