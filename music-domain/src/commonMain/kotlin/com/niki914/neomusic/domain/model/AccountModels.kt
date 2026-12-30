package com.niki914.neomusic.domain.model

import kotlinx.coroutines.CancellationException

data class UserProfile(val userId: Long, val nickname: String, val avatarUrl: String? = null)

class AuthCredential(token: String, csrfToken: String? = null) {
    val token: String
    val csrfToken: String?

    init {
        val trimmedToken = token.trim()
        if (trimmedToken.isEmpty()) throw DomainError.AuthenticationRequired
        this.token = trimmedToken
        this.csrfToken = csrfToken?.trim()?.takeIf { it.isNotEmpty() }
    }

    operator fun component1(): String = token
    operator fun component2(): String? = csrfToken

    fun copy(token: String = this.token, csrfToken: String? = this.csrfToken): AuthCredential =
        AuthCredential(token, csrfToken)

    override fun equals(other: Any?): Boolean =
        this === other || (other is AuthCredential && token == other.token && csrfToken == other.csrfToken)

    override fun hashCode(): Int = 31 * token.hashCode() + (csrfToken?.hashCode() ?: 0)

    override fun toString(): String = "AuthCredential(token=$token, csrfToken=$csrfToken)"

    companion object {
        fun normalized(token: String, csrfToken: String? = null): AuthCredential =
            AuthCredential(token, csrfToken)
    }
}

data class SavedSession(val profile: UserProfile, val credential: AuthCredential)

enum class AccountValidationState { SIGNED_OUT, VALIDATING, VALID, UNVERIFIED, REQUIRES_LOGIN }

sealed interface RestoredPlaybackIdentity {
    data object Pending : RestoredPlaybackIdentity
    data object SignedOut : RestoredPlaybackIdentity
    data class SignedIn(val accountKey: String) : RestoredPlaybackIdentity
}

enum class DownloadFailureReason {
    UNAVAILABLE, INVALID_FILE, ACCOUNT_CHANGED, MISSING_METADATA, DAMAGED_CONTAINER, UNSUPPORTED_AUDIO,
}

sealed class DomainError(message: String? = null, cause: Throwable? = null) : Exception(message, cause) {
    data object AuthenticationRequired : DomainError("Authentication required")
    class RequestEncoding(message: String? = null, cause: Throwable? = null) : DomainError(message, cause) {
        override fun equals(other: Any?): Boolean =
            this === other || (other is RequestEncoding && message == other.message)

        override fun hashCode(): Int = message?.hashCode() ?: 0
    }
    class InvalidResponse(message: String? = null, cause: Throwable? = null) : DomainError(message, cause) {
        override fun equals(other: Any?): Boolean =
            this === other || (other is InvalidResponse && message == other.message)

        override fun hashCode(): Int = message?.hashCode() ?: 0
    }
    data class EmptyResponse(val statusCode: Int) : DomainError("Empty response ($statusCode)")
    class Network(
        val code: Int,
        message: String? = null,
        val isTransient: Boolean = true,
        cause: Throwable? = null,
    ) : DomainError(message, cause) {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Network && code == other.code && message == other.message && isTransient == other.isTransient)

        override fun hashCode(): Int {
            var result = code
            result = 31 * result + (message?.hashCode() ?: 0)
            result = 31 * result + isTransient.hashCode()
            return result
        }
    }
    class Http(val statusCode: Int, message: String? = null) : DomainError(message ?: "HTTP $statusCode") {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Http && statusCode == other.statusCode && message == other.message)

        override fun hashCode(): Int = 31 * statusCode + (message?.hashCode() ?: 0)
    }
    class Server(val code: Int, message: String? = null) : DomainError(message ?: "Server error $code") {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Server && code == other.code && message == other.message)

        override fun hashCode(): Int = 31 * code + (message?.hashCode() ?: 0)
    }
    class Unavailable(message: String? = null) : DomainError(message ?: "Resource unavailable") {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Unavailable && message == other.message)

        override fun hashCode(): Int = message?.hashCode() ?: 0
    }
    class CredentialStoreFailure(val platformStatus: Int, message: String? = null) :
        DomainError(message ?: "Credential store error $platformStatus") {
        override fun equals(other: Any?): Boolean =
            this === other || (other is CredentialStoreFailure && platformStatus == other.platformStatus && message == other.message)

        override fun hashCode(): Int = 31 * platformStatus + (message?.hashCode() ?: 0)
    }
    data object InvalidSavedSession : DomainError("Invalid saved session")
    class DownloadFailure(val reason: DownloadFailureReason, message: String? = null, cause: Throwable? = null) :
        DomainError(message ?: reason.name, cause) {
        override fun equals(other: Any?): Boolean =
            this === other || (other is DownloadFailure && reason == other.reason && message == other.message)

        override fun hashCode(): Int = 31 * reason.hashCode() + (message?.hashCode() ?: 0)
    }
    class PartialTrackWrite(
        val originalTrackIds: List<Long>,
        val intermediateTrackIds: List<Long>,
        val targetTrackIds: List<Long>,
        cause: Throwable,
    ) : DomainError(cause.message, cause)
}

object DomainErrorPolicy {
    fun shouldReconcileWrite(error: Throwable): Boolean = when (error) {
        is CancellationException -> false
        is DomainError.EmptyResponse, is DomainError.InvalidResponse -> true
        is DomainError.Http -> error.statusCode >= 500 || error.statusCode == 408
        is DomainError.Server -> error.code >= 500 || error.code == 408
        is DomainError.Network -> error.isTransient
        is DomainError.AuthenticationRequired,
        is DomainError.RequestEncoding,
        is DomainError.CredentialStoreFailure,
        is DomainError.InvalidSavedSession,
        is DomainError.Unavailable,
        is DomainError.DownloadFailure,
        is DomainError.PartialTrackWrite,
        -> false
        else -> false
    }
}
