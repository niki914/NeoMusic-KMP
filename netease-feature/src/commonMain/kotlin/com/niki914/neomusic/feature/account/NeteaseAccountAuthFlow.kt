package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.SavedSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal suspend fun NeteaseAccountStore.executeCompleteLogin(credential: AuthCredential) {
    // WHY: External login supersedes an active QR poll; the QR flow sets qrCompletingSessionId to opt out.
    if (qrCompletingSessionId == null) cancelQrLogin()
    logoutJob?.await()
    if (!currentCoroutineContext().isActive) throw CancellationException()
    val id = uuidGenerator.nextUuid()
    val previousLogin = loginJob
    previousLogin?.cancel()
    loginRecoveryJob?.cancel()
    loginId = id
    isAuthenticating = true
    syncState()

    val deferred = storeScope.async(start = CoroutineStart.LAZY) {
        var didCommit = false
        try {
            awaitPreviousLogin(previousLogin)
            checkLogin(id)
            loginRecoveryJob = null
            val candidate = accountGateway.profile(credential)
            checkLogin(id)

            generation += 1L
            val oldRefresh = postLoginRefreshJob
            oldRefresh?.cancel()
            val oldValidation = validationJob
            val oldAvatar = avatar.cancelActive()
            validationId = null
            oldValidation?.cancel()
            val previousOwner = session?.profile?.userId
            val callerContext = currentCoroutineContext()
            val cleared = coordinator.transitionStores(
                target = null,
                preserveMusicDiskState = previousOwner != null,
            ) {
                loginId == id && logoutId == null && callerContext.isActive
            }
            if (!cleared) throw CancellationException()
            oldValidation?.join()
            oldAvatar?.join()
            oldRefresh?.join()
            checkLogin(id)
            postLoginRefreshJob = null
            validationJob = null
            avatar.resetJob()

            val previousSession = session
            val saved = SavedSession(profile = candidate, credential = credential)
            // WHY: purge before persist — a cookie-clear failure aborts login with the old persisted session untouched, instead of committing a new session while predecessor cookies are still live.
            if (previousSession?.credential?.token != credential.token) {
                previousSession?.credential?.let { oldCredential ->
                    accountGateway.clearSessionCookies(oldCredential)
                }
            }
            persistSession(saved, replacing = previousSession) { loginId == id && logoutId == null }
            session = saved
            didCommit = true
            profile = candidate
            hasRestored = true
            validationState = AccountValidationState.VALID
            clearError()
            syncState()
            withContext(NonCancellable) {
                if (previousOwner != null && previousOwner != candidate.userId) {
                    runBestEffortCleanup { music?.purgeDiskState(previousOwner) }
                }
                if (previousSession?.profile?.userId != candidate.userId) {
                    runBestEffortCleanup { avatar.clearStorage() }
                }
            }
            avatar.refresh(profile, generation, { generation }, { profile })
            coordinator.activateContent(saved, refresh = false)
            syncState()
            checkLogin(id)
            startPostLoginRefresh()
            emitEffect(AccountEffect.LoginSucceeded(candidate))
        } catch (error: Throwable) { // githooks:ignore bare-catch must recover stores before rethrowing
            if (loginId == id) {
                val recovery = storeScope.launch {
                    if (loginId != id || logoutId != null || !currentCoroutineContext().isActive) return@launch
                    coordinator.activateContent(session, refresh = false)
                    syncState()
                }
                loginRecoveryJob = recovery
                withContext(NonCancellable) {
                    recovery.join()
                }
                if (loginId != id || logoutId != null) throw CancellationException()
                loginRecoveryJob = null
                if (validationId == null) validationJob = null
                avatar.clearJobIfUnowned()
                if (validationState == AccountValidationState.VALIDATING) {
                    validationState = AccountValidationState.UNVERIFIED
                }
                if (didCommit) startPostLoginRefresh()
                if (error is CredentialRollbackFailure) {
                    setError(error)
                    emitEffect(AccountEffect.LoginFailed(error.message ?: "Login failed"))
                } else if (error !is CancellationException && currentCoroutineContext().isActive) {
                    emitEffect(AccountEffect.LoginFailed(AccountSessionCoordinator.formatErrorMessage(error)))
                }
                syncState()
            }
            throw error
        } finally {
            if (session?.credential?.token != credential.token) {
                withContext(NonCancellable) {
                    try {
                        accountGateway.clearSessionCookies(credential)
                    } catch (_: Throwable) { // githooks:ignore bare-catch candidate-cookie cleanup must not mask the primary login error
                    }
                }
            }
            if (loginId == id) {
                loginJob = null
                loginId = null
                isAuthenticating = false
                syncState()
            }
        }
    }
    loginJob = deferred
    deferred.start()
    try {
        deferred.await()
    } catch (error: CancellationException) {
        deferred.cancel()
        withContext(NonCancellable) {
            try {
                deferred.await()
            } catch (rollback: CredentialRollbackFailure) {
                throw rollback
            } catch (_: CancellationException) {
            } catch (_: Throwable) { // githooks:ignore bare-catch wait for cancelled login cleanup
            }
        }
        throw error
    }
}

internal suspend fun NeteaseAccountStore.executeLogout() {
    cancelQrLogin()
    logoutJob?.let { active ->
        active.await()
        return
    }
    val id = uuidGenerator.nextUuid()
    logoutId = id
    credentialRevision += 1L
    generation += 1L
    loginId = null
    validationId = null
    isLoggingOut = true
    isAuthenticating = false
    clearError()
    val oldRefresh = postLoginRefreshJob
    oldRefresh?.cancel()
    val oldLogin = loginJob
    val oldValidation = validationJob
    val oldAvatar = avatar.cancelActive()
    oldLogin?.cancel()
    loginRecoveryJob?.cancel()
    oldValidation?.cancel()
    syncState()

    val deferred = storeScope.async(start = CoroutineStart.LAZY) {
        try {
            val previousOwner = session?.profile?.userId
            music?.flushPendingPlaybackReportsBeforeLogout { logoutId == id }
            val cleared = coordinator.transitionStores(
                target = null,
                preserveMusicDiskState = previousOwner != null,
            ) {
                logoutId == id
            }
            if (!cleared) return@async
            if (oldLogin != null) {
                awaitIgnoringFailure(oldLogin)
            }
            oldValidation?.join()
            oldAvatar?.join()
            oldRefresh?.join()
            postLoginRefreshJob = null
            loginJob = null
            loginRecoveryJob = null
            validationJob = null
            avatar.resetJob()
            try {
                credentialStore.delete()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch must restore previous session before rethrowing
                coordinator.activateContent(session, refresh = false)
                if (validationState == AccountValidationState.VALIDATING) {
                    validationState = AccountValidationState.UNVERIFIED
                }
                val message = "退出未完成，请重试。${AccountSessionCoordinator.formatErrorMessage(error)}"
                setError(error, message)
                syncState()
                emitEffect(AccountEffect.LogoutFailed(message))
                throw error
            }
            val previousSession = session
            session = null
            profile = null
            avatar.clearMemoryState()
            hasRestored = true
            validationState = AccountValidationState.SIGNED_OUT
            clearError()
            syncState()
            withContext(NonCancellable) {
                if (previousOwner != null) {
                    runBestEffortCleanup { music?.purgeDiskState(previousOwner) }
                }
                runBestEffortCleanup { avatar.clearStorage() }
                previousSession?.credential?.let { oldCredential ->
                    runBestEffortCleanup { accountGateway.clearSessionCookies(oldCredential) }
                }
            }
            emitEffect(AccountEffect.LogoutSucceeded)
        } finally {
            if (logoutId == id) {
                logoutJob = null
                logoutId = null
                isLoggingOut = false
                syncState()
            }
        }
    }
    logoutJob = deferred
    deferred.start()
    deferred.await()
}

internal suspend fun NeteaseAccountStore.persistSession(
    proposed: SavedSession,
    replacing: SavedSession?,
    isCurrent: () -> Boolean,
) {
    credentialRevision += 1L
    val revision = credentialRevision
    try {
        credentialStore.save(proposed)
    } catch (error: CancellationException) {
        if (revision == credentialRevision) {
            rollbackPersistedSession(replacing)
        }
        throw error
    }
    if (revision != credentialRevision) throw CancellationException()
    if (!currentCoroutineContext().isActive || !isCurrent()) {
        rollbackPersistedSession(replacing)
        throw CancellationException()
    }
}

private suspend fun NeteaseAccountStore.rollbackPersistedSession(replacing: SavedSession?) {
    withContext(NonCancellable) {
        try {
            if (replacing != null) {
                credentialStore.save(replacing)
            } else {
                credentialStore.delete()
            }
        } catch (rollbackError: Throwable) { // githooks:ignore bare-catch wrapped in CredentialRollbackFailure
            val message = "恢复原账户凭据失败，请重试退出登录：${AccountSessionCoordinator.formatErrorMessage(rollbackError)}"
            throw CredentialRollbackFailure(message = message, cause = rollbackError)
        }
    }
}

private suspend inline fun runBestEffortCleanup(block: () -> Unit) {
    try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) { // githooks:ignore bare-catch post-commit cleanup must not revert session state
    }
}

internal suspend fun NeteaseAccountStore.endCookieSession() {
    val credential = session?.credential ?: return
    withContext(NonCancellable) {
        accountGateway.clearSessionCookies(credential)
    }
}

internal fun NeteaseAccountStore.startPostLoginRefresh() {
    val revision = generation
    postLoginRefreshJob = storeScope.launch {
        try {
            if (generation != revision || !currentCoroutineContext().isActive) return@launch
            coroutineScope {
                launch { home?.refreshAfterLogin() }
                launch { music?.refreshAfterLogin() }
                launch { artists?.refreshAfterLogin() }
            }
        } finally {
            if (generation == revision) {
                postLoginRefreshJob = null
            }
        }
    }
}

private suspend fun NeteaseAccountStore.checkLogin(id: String) {
    if (!currentCoroutineContext().isActive || loginId != id || logoutId != null) {
        throw CancellationException()
    }
}

private suspend fun awaitPreviousLogin(previous: Deferred<Unit>?) {
    if (previous == null) return
    try {
        previous.await()
    } catch (rollbackFailure: CredentialRollbackFailure) {
        throw rollbackFailure
    } catch (_: CancellationException) {
    } catch (_: Throwable) { // githooks:ignore bare-catch prior non-rollback login failure does not block replacement
    }
}
