package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.RestoredPlaybackIdentity
import com.niki914.neomusic.domain.model.UserProfile

data class AccountState(
    val profile: UserProfile? = null,
    val avatarBytes: ByteArray? = null,
    val avatarToken: String = "",
    val validationState: AccountValidationState = AccountValidationState.SIGNED_OUT,
    val error: String? = null,
    val errorTechnicalDetails: String? = null,
    val isAuthenticating: Boolean = false,
    val isLoggingOut: Boolean = false,
    val hasRestored: Boolean = false,
    val restoredPlaybackIdentity: RestoredPlaybackIdentity = RestoredPlaybackIdentity.Pending,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AccountState) return false
        if (profile != other.profile) return false
        if (avatarBytes == null) {
            if (other.avatarBytes != null) return false
        } else if (other.avatarBytes == null || !avatarBytes.contentEquals(other.avatarBytes)) {
            return false
        }
        if (avatarToken != other.avatarToken) return false
        if (validationState != other.validationState) return false
        if (error != other.error) return false
        if (errorTechnicalDetails != other.errorTechnicalDetails) return false
        if (isAuthenticating != other.isAuthenticating) return false
        if (isLoggingOut != other.isLoggingOut) return false
        if (hasRestored != other.hasRestored) return false
        return restoredPlaybackIdentity == other.restoredPlaybackIdentity
    }

    override fun hashCode(): Int {
        var result = profile?.hashCode() ?: 0
        result = 31 * result + (avatarBytes?.contentHashCode() ?: 0)
        result = 31 * result + avatarToken.hashCode()
        result = 31 * result + validationState.hashCode()
        result = 31 * result + (error?.hashCode() ?: 0)
        result = 31 * result + (errorTechnicalDetails?.hashCode() ?: 0)
        result = 31 * result + isAuthenticating.hashCode()
        result = 31 * result + isLoggingOut.hashCode()
        result = 31 * result + hasRestored.hashCode()
        result = 31 * result + restoredPlaybackIdentity.hashCode()
        return result
    }
}

sealed interface AccountIntent {
    data object Restore : AccountIntent
    data object RestoreCachedContent : AccountIntent
    data object RestoreHomeCachedContent : AccountIntent
    data object ResumeRestoredDownloads : AccountIntent
    data class Revalidate(val refreshHome: Boolean = true) : AccountIntent
    data object RecheckAuthentication : AccountIntent
    data class CompleteLogin(val credential: AuthCredential) : AccountIntent
    data object Logout : AccountIntent
}

sealed interface AccountEffect {
    data class LoginSucceeded(val profile: UserProfile) : AccountEffect
    data class LoginFailed(val message: String) : AccountEffect
    data object LogoutSucceeded : AccountEffect
    data class LogoutFailed(val message: String) : AccountEffect
    data object RequiresLogin : AccountEffect
}

class CredentialRollbackFailure(message: String, cause: Throwable? = null) : Exception(message, cause)
