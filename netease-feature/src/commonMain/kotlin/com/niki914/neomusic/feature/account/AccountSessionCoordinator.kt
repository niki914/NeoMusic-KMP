package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.SavedSession
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal class AccountSessionCoordinator(
    private val music: MusicSessionPort?,
    private val home: RefreshableSessionPort?,
    private val artists: RefreshableSessionPort?,
    private val downloads: DownloadSessionPort?,
    private val search: SessionStorePort?,
) {
    fun allStores(): List<SessionStorePort> =
        listOfNotNull<SessionStorePort>(music, home, artists, downloads, search)

    suspend fun activateContent(
        target: SavedSession?,
        refresh: Boolean = true,
        refreshHome: Boolean = true,
    ) = coroutineScope {
        if (!currentCoroutineContext().isActive) return@coroutineScope
        val homeJob = async { home?.activate(target, refresh = refresh && refreshHome) }
        downloads?.activate(target)
        activateLibraryContent(target, refresh = refresh)
        homeJob.await()
    }

    suspend fun activateLibraryContent(
        target: SavedSession?,
        refresh: Boolean,
    ) = coroutineScope {
        if (!currentCoroutineContext().isActive) return@coroutineScope
        search?.activate(target)
        if (!currentCoroutineContext().isActive) return@coroutineScope
        val artistJob = async { artists?.activate(target, refresh = refresh) }
        if (target != null) {
            music?.activate(target, refresh = refresh)
        }
        artistJob.await()
    }

    suspend fun transitionStores(
        target: SavedSession?,
        clearSignedOutMusic: Boolean = true,
        preserveMusicDiskState: Boolean = false,
        whileCurrent: () -> Boolean,
    ): Boolean {
        if (!whileCurrent()) return false
        if (target == null && clearSignedOutMusic) {
            music?.activateMusic(
                session = null,
                refresh = false,
                preservePriorOwnerDiskState = preserveMusicDiskState,
            )
            if (!whileCurrent()) return false
        }
        home?.activate(target, refresh = false)
        if (!whileCurrent()) return false
        artists?.activate(target, refresh = false)
        if (!whileCurrent()) return false
        if (target != null) {
            music?.activateMusic(target, refresh = false)
            if (!whileCurrent()) return false
        }
        downloads?.activate(target)
        if (!whileCurrent()) return false
        search?.activate(target)
        return whileCurrent()
    }

    companion object {
        fun formatErrorMessage(error: Throwable): String =
            error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName ?: "Unknown error"

        fun technicalDetailsFor(failure: Throwable): String? {
            val cause = (failure as? CredentialRollbackFailure)?.cause ?: failure
            return when (cause) {
                is DomainError.CredentialStoreFailure -> "Keychain OSStatus ${cause.platformStatus}"
                is DomainError.Http -> "HTTP ${cause.statusCode}"
                is DomainError.Server -> "Server ${cause.code}"
                is DomainError.Network -> "Network ${cause.code}"
                else -> null
            }
        }
    }
}
