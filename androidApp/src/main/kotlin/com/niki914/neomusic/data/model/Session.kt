package com.niki914.neomusic.data.model

sealed interface Session {

    data object Unknown : Session

    data object LoggedOut : Session

    data object Offline : Session

    data class LoggedIn(val profile: UserProfile) : Session
}
