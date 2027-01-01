package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.UserProfile as UiUserProfile
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.UserProfile as DomainUserProfile
import com.niki914.neomusic.feature.account.AccountState

fun AccountState.toCirroSession(): Session = when (validationState) {
    AccountValidationState.VALIDATING -> Session.Unknown
    AccountValidationState.VALID -> Session.LoggedIn(
        profile?.toUiUserProfile() ?: UiUserProfile(),
    )
    AccountValidationState.SIGNED_OUT,
    AccountValidationState.REQUIRES_LOGIN,
    -> Session.LoggedOut
    AccountValidationState.UNVERIFIED -> Session.Offline
}

fun DomainUserProfile.toUiUserProfile(): UiUserProfile = UiUserProfile(
    userId = userId,
    nickname = nickname,
    avatarUrl = avatarUrl,
    signature = null,
)
