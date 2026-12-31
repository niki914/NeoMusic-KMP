// githooks:ignore-file file-token-limit
package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.gateway.AccountGateway
import com.niki914.neomusic.domain.gateway.CredentialStore
import com.niki914.neomusic.domain.gateway.QrLoginGateway
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.RestoredPlaybackIdentity
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.infra.RandomUuidGenerator
import com.niki914.neomusic.feature.infra.UuidGenerator
import com.niki914.neomusic.feature.mvi.MviStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NeteaseAccountStore(
    internal val accountGateway: AccountGateway,
    internal val credentialStore: CredentialStore,
    scope: CoroutineScope,
    val music: MusicSessionPort? = null,
    val home: RefreshableSessionPort? = null,
    val artists: RefreshableSessionPort? = null,
    val downloads: DownloadSessionPort? = null,
    val search: SessionStorePort? = null,
    avatarLoader: AvatarLoaderPort? = null,
    private val startupAvatarPort: StartupAvatarPort? = null,
    initialStartupAvatar: AccountAvatarSnapshot? = null,
    internal val uuidGenerator: UuidGenerator = RandomUuidGenerator,
    internal val qrLoginGateway: QrLoginGateway? = accountGateway as? QrLoginGateway,
    internal val qrDelayMillis: suspend (Long) -> Unit = { delay(it) },
) : MviStore<AccountIntent, AccountState, AccountEffect>(
    initialState = AccountState(
        avatarBytes = initialStartupAvatar?.imageBytes,
    ),
    scope = scope,
) {
    private val supervisorJob = SupervisorJob(scope.coroutineContext[Job])
    internal val storeScope: CoroutineScope = CoroutineScope(scope.coroutineContext + supervisorJob)
    internal val coordinator = AccountSessionCoordinator(music, home, artists, downloads, search)
    internal val avatar = AccountAvatarCoordinator(
        scope = storeScope,
        avatarLoader = avatarLoader,
        startupAvatarPort = startupAvatarPort,
        uuidGenerator = uuidGenerator,
        initialStartupAvatar = initialStartupAvatar,
        onAvatarChanged = { syncState() },
    )

    internal var session: SavedSession? = null
    internal var profile: UserProfile? = null
    internal var validationState: AccountValidationState = AccountValidationState.SIGNED_OUT
    private var lastError: String? = null
    private var lastErrorTechnicalDetails: String? = null
    internal var isAuthenticating: Boolean = false
    internal var isLoggingOut: Boolean = false
    internal var hasRestored: Boolean = false

    internal var generation: Long = 0L
    internal var credentialRevision: Long = 0L

    internal var validationId: String? = null
    internal var validationJob: Job? = null
    private var validationValidatesSession: Boolean = false

    internal var loginId: String? = null
    internal var loginJob: Deferred<Unit>? = null
    internal var loginRecoveryJob: Job? = null
    internal var postLoginRefreshJob: Job? = null
    internal var logoutId: String? = null
    internal var logoutJob: Deferred<Unit>? = null

    internal var qrLoginState: QrLoginState = QrLoginState()
    internal var qrPollJob: Job? = null
    internal var qrSessionId: String? = null
    internal var qrCompletingSessionId: String? = null

    val sessionOwnerId: Long?
        get() = session?.profile?.userId

    val startupAvatarBytes: ByteArray?
        get() = avatar.startupAvatarBytes

    init {
        syncState()
        for (store in coordinator.allStores()) {
            store.setOnAuthenticationRequired {
                val capturedRevision = generation
                val currentValidation = validationJob
                storeScope.launch {
                    currentValidation?.join()
                    if (generation == capturedRevision) {
                        recheckAuthentication()
                    }
                }
            }
        }
    }

    override fun close() {
        qrPollJob?.cancel()
        qrPollJob = null
        qrSessionId = null
        qrCompletingSessionId = null
        supervisorJob.cancel()
        super.close()
    }

    override suspend fun handleIntent(intent: AccountIntent) {
        when (intent) {
            AccountIntent.Restore -> storeScope.launch { restore() }
            AccountIntent.RestoreCachedContent -> storeScope.launch { restoreCachedContent() }
            AccountIntent.RestoreHomeCachedContent -> storeScope.launch { restoreHomeCachedContent() }
            AccountIntent.ResumeRestoredDownloads -> storeScope.launch { resumeRestoredDownloads() }
            is AccountIntent.Revalidate -> storeScope.launch { revalidate(intent.refreshHome) }
            AccountIntent.RecheckAuthentication -> storeScope.launch { recheckAuthentication() }
            is AccountIntent.CompleteLogin -> storeScope.launch {
                try {
                    completeLogin(intent.credential)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) { // githooks:ignore bare-catch failure emitted as AccountEffect.LoginFailed
                }
            }
            AccountIntent.StartQrLogin -> startQrLogin()
            AccountIntent.RefreshQrLogin -> refreshQrLogin()
            AccountIntent.RetryQrLogin -> retryQrLogin()
            AccountIntent.CancelQrLogin -> cancelQrLogin()
            AccountIntent.Logout -> storeScope.launch {
                try {
                    logout()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) { // githooks:ignore bare-catch failure emitted as AccountEffect.LogoutFailed
                }
            }
        }
    }

    @Throws(Exception::class)
    suspend fun restore() {
        logoutJob?.let { activeLogout ->
            awaitIgnoringFailure(activeLogout)
            return
        }
        validationJob?.let { existing ->
            val validates = validationValidatesSession
            existing.join()
            if (validates) return
            if (logoutJob != null || isAuthenticating || !currentCoroutineContext().isActive) return
            if (hasRestored) {
                if (session == null) return
                validate(restoring = false)
                return
            }
        }
        if (hasRestored || isAuthenticating || !currentCoroutineContext().isActive) return
        validate(restoring = true)
    }

    @Throws(Exception::class)
    suspend fun restoreCachedContent() {
        if (hasRestored || isAuthenticating || !currentCoroutineContext().isActive) return
        logoutJob?.let { activeLogout ->
            awaitIgnoringFailure(activeLogout)
            return
        }
        validationJob?.let { existing ->
            existing.join()
            return
        }
        validate(restoring = true, refreshContent = false, validateSession = false)
    }

    @Throws(Exception::class)
    suspend fun resumeRestoredDownloads() {
        if (!hasRestored || isAuthenticating || logoutJob != null || !currentCoroutineContext().isActive) return
        downloads?.activate(session)
        syncState()
    }

    @Throws(Exception::class)
    suspend fun restoreHomeCachedContent() {
        if ((!hasRestored && !canRestorePublicHome()) || isAuthenticating || !currentCoroutineContext().isActive) return
        logoutJob?.let { activeLogout ->
            awaitIgnoringFailure(activeLogout)
            return
        }
        validate(restoring = false, validateSession = false)
    }

    @Throws(Exception::class)
    suspend fun revalidate(refreshHome: Boolean = true) {
        logoutJob?.let { activeLogout ->
            awaitIgnoringFailure(activeLogout)
            return
        }
        if (isAuthenticating || !currentCoroutineContext().isActive) return
        if (!hasRestored) {
            restoreCachedContent()
            if (!currentCoroutineContext().isActive) return
            if (!hasRestored) {
                if (canRestorePublicHome()) {
                    home?.activate(null, refresh = refreshHome)
                    syncState()
                }
                return
            }
        }
        if (session == null) {
            downloads?.activate(null)
            home?.activate(null, refresh = refreshHome)
            artists?.activate(null)
            search?.activate(null)
            syncState()
            return
        }
        validate(restoring = false, refreshHome = refreshHome)
    }

    @Throws(Exception::class)
    suspend fun recheckAuthentication() {
        if (session == null || logoutJob != null || isAuthenticating || !currentCoroutineContext().isActive) return
        validate(restoring = false, refreshContent = false)
    }

    @Throws(Exception::class)
    suspend fun completeLogin(credential: AuthCredential) {
        executeCompleteLogin(credential)
    }

    @Throws(Exception::class)
    suspend fun logout() {
        executeLogout()
    }

    fun startQrLogin() = executeStartQrLogin()

    fun refreshQrLogin() = executeRefreshQrLogin()

    fun retryQrLogin() = executeRetryQrLogin()

    fun cancelQrLogin() = executeCancelQrLogin()

    private fun canRestorePublicHome(): Boolean =
        session == null &&
            validationState == AccountValidationState.UNVERIFIED &&
            !isAuthenticating &&
            !isLoggingOut

    private suspend fun validate(
        restoring: Boolean,
        refreshContent: Boolean = true,
        validateSession: Boolean = true,
        refreshHome: Boolean = true,
    ) {
        val startGeneration = generation
        while (true) {
            val existing = validationJob ?: break
            val existingValidates = validationValidatesSession
            existing.join()
            if (existingValidates || !validateSession) return
            if (generation != startGeneration || logoutJob != null || isAuthenticating || !currentCoroutineContext().isActive) {
                return
            }
            if (restoring && hasRestored) return
        }
        val id = uuidGenerator.nextUuid()
        val revision = generation
        validationId = id
        validationValidatesSession = validateSession
        val job = storeScope.launch(start = CoroutineStart.LAZY) {
            var previousState = validationState
            try {
                if (restoring) {
                    val savedAvatarDeferred = async { startupAvatarPort?.loadSnapshot() }
                    val restored = credentialStore.read()
                    if (!currentCoroutineContext().isActive) throw CancellationException()
                    if (validationId != id || generation != revision) return@launch
                    session = restored
                    profile = session?.profile
                    syncState()
                    if (validateSession) {
                        coordinator.activateContent(session, refresh = false)
                    } else {
                        downloads?.restore()
                        coordinator.activateLibraryContent(session, refresh = false)
                    }
                    val snapshot = savedAvatarDeferred.await() ?: avatar.startupAvatar
                    if (validationId != id || generation != revision || !currentCoroutineContext().isActive) {
                        return@launch
                    }
                    if (snapshot != null && !avatar.applyStartupSnapshot(snapshot, profile)) {
                        avatar.clearStorage()
                    }
                    hasRestored = true
                    clearError()
                    previousState = if (session == null) {
                        AccountValidationState.SIGNED_OUT
                    } else {
                        AccountValidationState.UNVERIFIED
                    }
                    syncState()
                    if (validateSession) {
                        avatar.refresh(profile, generation, { generation }, { profile })
                    }
                }
                if (!restoring && refreshContent) {
                    home?.activate(session, refresh = false)
                    if (validationId != id || generation != revision || !currentCoroutineContext().isActive) {
                        return@launch
                    }
                }
                if (!validateSession) {
                    validationState = previousState
                    syncState()
                    return@launch
                }
                val saved = session
                if (saved == null) {
                    validationState = AccountValidationState.SIGNED_OUT
                    clearError()
                    syncState()
                    home?.activate(null, refresh = refreshHome)
                    artists?.activate(null)
                    search?.activate(null)
                    syncState()
                    return@launch
                }
                validationState = AccountValidationState.VALIDATING
                clearError()
                syncState()
                val refreshed = accountGateway.profile(saved.credential)
                if (!currentCoroutineContext().isActive) throw CancellationException()
                if (validationId != id || generation != revision) return@launch
                val updated = SavedSession(profile = refreshed, credential = saved.credential)
                if (updated != saved) {
                    persistSession(updated, replacing = saved) {
                        validationId == id && generation == revision
                    }
                    session = updated
                    profile = refreshed
                }
                validationState = AccountValidationState.VALID
                syncState()
                avatar.refresh(profile, generation, { generation }, { profile })
                if (!refreshContent) return@launch
                coordinator.activateContent(updated, refreshHome = refreshHome)
                syncState()
            } catch (_: CancellationException) {
                if (validationId == id && generation == revision) {
                    validationState = previousState
                    syncState()
                }
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway/credential errors map to account state
                handleValidationFailure(error, id, revision, restoring, refreshContent, refreshHome)
            } finally {
                if (validationId == id) {
                    validationJob = null
                    validationId = null
                    validationValidatesSession = false
                }
            }
        }
        validationJob = job
        job.start()
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            withContext(NonCancellable) {
                job.join()
            }
            throw error
        }
    }

    private suspend fun handleValidationFailure(
        error: Throwable,
        id: String,
        revision: Long,
        restoring: Boolean,
        refreshContent: Boolean,
        refreshHome: Boolean,
    ) {
        if (validationId != id || generation != revision) return
        if (error is CredentialRollbackFailure) {
            validationState = AccountValidationState.UNVERIFIED
            setError(error)
            syncState()
            return
        }
        if (!currentCoroutineContext().isActive) return
        val isAuthFailure = error is DomainError.AuthenticationRequired || error is DomainError.InvalidSavedSession
        if (restoring && !hasRestored) {
            downloads?.restore()
            if (validationId != id || generation != revision || !currentCoroutineContext().isActive) return
            if (isAuthFailure) {
                hasRestored = true
            }
        }
        if (isAuthFailure) {
            val oldRefresh = postLoginRefreshJob
            oldRefresh?.cancel()
            val callerContext = currentCoroutineContext()
            val cleared = coordinator.transitionStores(target = null) {
                validationId == id && generation == revision && callerContext.isActive
            }
            if (!cleared) return
            oldRefresh?.join()
            if (validationId != id || generation != revision || !currentCoroutineContext().isActive) return
            endCookieSession()
            session = null
            profile = null
            validationState = AccountValidationState.REQUIRES_LOGIN
            setError(error)
            syncState()
            avatar.cancelAndJoin()
            if (validationId != id || generation != revision || !currentCoroutineContext().isActive) return
            avatar.clearMemoryState()
            avatar.clearStorage()
            credentialRevision += 1L
            emitEffect(AccountEffect.RequiresLogin)
            try {
                credentialStore.delete()
            } catch (deleteError: CancellationException) {
                throw deleteError
            } catch (deleteError: Throwable) { // githooks:ignore bare-catch surface credential cleanup failure
                if (validationId == id && generation == revision) {
                    val message = "登录已失效，清除保存的凭据失败。${AccountSessionCoordinator.formatErrorMessage(deleteError)}"
                    setError(deleteError, message)
                    syncState()
                }
            }
        } else {
            validationState = AccountValidationState.UNVERIFIED
            setError(error)
            syncState()
            if (!refreshContent || (restoring && !hasRestored)) return
            coordinator.activateContent(session, refreshHome = refreshHome)
            syncState()
        }
    }

    internal suspend fun awaitIgnoringFailure(deferred: Deferred<Unit>) {
        try {
            deferred.await()
        } catch (_: CancellationException) {
        } catch (_: Throwable) { // githooks:ignore bare-catch caller only synchronizes on completion
        }
    }

    internal fun emitEffect(effect: AccountEffect) {
        sendEffect(effect)
    }

    internal fun clearError() {
        lastError = null
        lastErrorTechnicalDetails = null
    }

    internal fun setError(failure: Throwable, message: String? = null) {
        lastError = message ?: AccountSessionCoordinator.formatErrorMessage(failure)
        lastErrorTechnicalDetails = AccountSessionCoordinator.technicalDetailsFor(failure)
    }

    private fun computeRestoredPlaybackIdentity(): RestoredPlaybackIdentity {
        if (!hasRestored || isAuthenticating || isLoggingOut) {
            return RestoredPlaybackIdentity.Pending
        }
        val activeSession = session ?: return RestoredPlaybackIdentity.SignedOut
        val owner = activeSession.profile.userId
        if (music != null && music.currentUserId != owner) {
            return RestoredPlaybackIdentity.Pending
        }
        return RestoredPlaybackIdentity.SignedIn(owner.toString())
    }

    internal fun syncState() {
        val snapshot = AccountState(
            profile = profile,
            avatarBytes = avatar.avatarBytes,
            avatarToken = avatar.avatarToken,
            validationState = validationState,
            error = lastError,
            errorTechnicalDetails = lastErrorTechnicalDetails,
            isAuthenticating = isAuthenticating,
            isLoggingOut = isLoggingOut,
            hasRestored = hasRestored,
            restoredPlaybackIdentity = computeRestoredPlaybackIdentity(),
            qrLogin = qrLoginState,
        )
        updateState { snapshot }
    }
}
