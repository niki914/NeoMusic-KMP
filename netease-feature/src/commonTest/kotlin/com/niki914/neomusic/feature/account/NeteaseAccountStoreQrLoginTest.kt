package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.gateway.AccountGateway
import com.niki914.neomusic.domain.gateway.QrLoginGateway
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.QrLoginStatus
import com.niki914.neomusic.domain.model.UserProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeQrAccountGateway(
    private val storage: AccountTestStorage,
    private val validate: suspend (AuthCredential) -> UserProfile,
) : AccountGateway, QrLoginGateway {
    var createCalls = 0
    val createErrors = ArrayDeque<Throwable>()
    val checkResults = ArrayDeque<Any>()
    var defaultCheck: QrLoginStatus = QrLoginStatus.Waiting
    val checkedKeys = mutableListOf<String>()
    var onCheck: (() -> Unit)? = null

    override suspend fun createQrKey(): String {
        createCalls += 1
        createErrors.removeFirstOrNull()?.let { throw it }
        return "key-$createCalls"
    }

    override fun buildQrUrl(key: String): String = "https://music.163.com/login?codekey=$key"

    override suspend fun checkQrStatus(key: String): QrLoginStatus {
        checkedKeys += key
        onCheck?.invoke()
        val result = checkResults.removeFirstOrNull() ?: defaultCheck
        if (result is Throwable) throw result
        return result as QrLoginStatus
    }

    override suspend fun profile(credential: AuthCredential): UserProfile = validate(credential)

    override suspend fun clearSessionCookies(credential: AuthCredential) {
        storage.clearedCookies += credential.token
    }
}

private fun makeQrAccount(
    scope: kotlinx.coroutines.CoroutineScope,
    storage: AccountTestStorage,
    gateway: FakeQrAccountGateway,
    delay: suspend (Long) -> Unit = {},
): NeteaseAccountStore = NeteaseAccountStore(
    accountGateway = gateway,
    credentialStore = storage,
    scope = scope,
    avatarLoader = FakeAvatarLoader(
        cached = { null },
        loader = { ByteArray(0) },
        onClear = { storage.clearAvatars() },
    ),
    startupAvatarPort = FakeStartupAvatarPort(storage),
    qrLoginGateway = gateway,
    qrDelayMillis = delay,
)

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseAccountStoreQrLoginTest {
    private val profile = UserProfile(userId = 7L, nickname = "QrUser", avatarUrl = null)
    private val credential = AuthCredential("qr-token")

    @Test
    fun happyPathWaitingScannedConfirmedPersistsSessionAndEmitsLoginSucceeded() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        gateway.checkResults += QrLoginStatus.Waiting
        gateway.checkResults += QrLoginStatus.Scanned(nickname = "Nick", avatarUrl = "https://img.example/a.png")
        gateway.checkResults += QrLoginStatus.Confirmed(credential)
        val account = makeQrAccount(backgroundScope, storage, gateway)
        val effects = mutableListOf<AccountEffect>()
        val collector = backgroundScope.launch { account.effects.collect { effects += it } }
        val phasesAtCheck = mutableListOf<QrLoginPhase>()
        gateway.onCheck = { phasesAtCheck += account.currentState.qrLogin.phase }

        account.startQrLogin()
        account.qrPollJob?.join()

        val qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.CONFIRMED, qr.phase)
        assertEquals("key-1", qr.unikey)
        assertEquals("https://music.163.com/login?codekey=key-1", qr.qrUrl)
        assertEquals("Nick", qr.scannedNickname)
        assertEquals("https://img.example/a.png", qr.scannedAvatarUrl)
        assertNull(qr.error)
        assertEquals(listOf(QrLoginPhase.WAITING, QrLoginPhase.WAITING, QrLoginPhase.SCANNED), phasesAtCheck)
        assertEquals(listOf("key-1", "key-1", "key-1"), gateway.checkedKeys)
        assertEquals(profile, storage.saved?.profile)
        assertEquals(credential, storage.saved?.credential)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        assertTrue(effects.contains(AccountEffect.LoginSucceeded(profile)))
        collector.cancel()
        account.close()
    }

    @Test
    fun serverExpiredStopsPolling() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        gateway.checkResults += QrLoginStatus.Waiting
        gateway.checkResults += QrLoginStatus.Expired
        val account = makeQrAccount(backgroundScope, storage, gateway)

        account.dispatch(AccountIntent.StartQrLogin)
        runCurrent()
        account.qrPollJob?.join()

        val qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.EXPIRED, qr.phase)
        assertEquals(0, qr.remainingSeconds)
        assertEquals(2, gateway.checkedKeys.size)
        assertNull(storage.saved)
        account.close()
    }

    @Test
    fun localCountdownExhaustionExpiresAfter180Seconds() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        val account = makeQrAccount(backgroundScope, storage, gateway)

        account.startQrLogin()
        account.qrPollJob?.join()

        val qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.EXPIRED, qr.phase)
        assertEquals(0, qr.remainingSeconds)
        assertEquals(QR_LIFETIME_SECONDS / QR_POLL_STEP_SECONDS, gateway.checkedKeys.size)
        assertTrue(gateway.checkedKeys.all { it == "key-1" })
        assertNull(storage.saved)
        account.close()
    }

    @Test
    fun transientNetworkErrorRetriesWithSameKeyAndRecovers() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        gateway.checkResults += DomainError.Network(code = 503)
        gateway.checkResults += QrLoginStatus.Waiting
        gateway.checkResults += QrLoginStatus.Confirmed(credential)
        val delays = mutableListOf<Long>()
        val account = makeQrAccount(backgroundScope, storage, gateway, delay = { delays += it })
        val retryingAtCheck = mutableListOf<Boolean>()
        gateway.onCheck = { retryingAtCheck += account.currentState.qrLogin.retrying }

        account.startQrLogin()
        account.qrPollJob?.join()

        assertEquals(QrLoginPhase.CONFIRMED, account.currentState.qrLogin.phase)
        assertEquals(1, gateway.createCalls)
        assertTrue(gateway.checkedKeys.all { it == "key-1" })
        assertEquals(listOf(false, true, false), retryingAtCheck)
        assertEquals(listOf(QR_POLL_INTERVAL_MS, QR_RETRY_INTERVAL_MS, QR_POLL_INTERVAL_MS), delays)
        assertEquals(profile, storage.saved?.profile)
        account.close()
    }

    @Test
    fun retriesExhaustedFailsPreservingKeyThenRetryResumesSameKey() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        repeat(QR_CHECK_RETRY_ATTEMPTS) { gateway.checkResults += DomainError.Network(code = 503) }
        val account = makeQrAccount(backgroundScope, storage, gateway)

        account.startQrLogin()
        account.qrPollJob?.join()

        var qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.FAILED, qr.phase)
        assertEquals("key-1", qr.unikey)
        assertEquals("https://music.163.com/login?codekey=key-1", qr.qrUrl)
        assertEquals(QR_LIFETIME_SECONDS, qr.remainingSeconds)
        assertNotNull(qr.error)
        assertEquals(QR_CHECK_RETRY_ATTEMPTS, gateway.checkedKeys.size)

        gateway.checkResults += QrLoginStatus.Waiting
        gateway.checkResults += QrLoginStatus.Confirmed(credential)
        account.retryQrLogin()
        account.qrPollJob?.join()

        qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.CONFIRMED, qr.phase)
        assertEquals(1, gateway.createCalls)
        assertTrue(gateway.checkedKeys.all { it == "key-1" })
        assertEquals(profile, storage.saved?.profile)
        account.close()
    }

    @Test
    fun nonTransientCheckErrorFailsImmediatelyWithoutBurningRetries() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        gateway.checkResults += DomainError.Server(code = 500, message = "boom")
        val delays = mutableListOf<Long>()
        val account = makeQrAccount(backgroundScope, storage, gateway, delay = { delays += it })

        account.startQrLogin()
        account.qrPollJob?.join()

        val qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.FAILED, qr.phase)
        assertEquals("boom", qr.error)
        assertEquals(1, gateway.checkedKeys.size)
        assertEquals(listOf(QR_POLL_INTERVAL_MS), delays)
        account.close()
    }

    @Test
    fun refreshCancelsOldPollAndRequestsNewKey() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        val account = makeQrAccount(backgroundScope, storage, gateway, delay = { awaitCancellation() })

        account.startQrLogin()
        runCurrent()
        assertEquals(QrLoginPhase.WAITING, account.currentState.qrLogin.phase)
        assertEquals("key-1", account.currentState.qrLogin.unikey)

        account.refreshQrLogin()
        runCurrent()

        assertEquals(2, gateway.createCalls)
        assertEquals(QrLoginPhase.WAITING, account.currentState.qrLogin.phase)
        assertEquals("key-2", account.currentState.qrLogin.unikey)
        assertEquals("https://music.163.com/login?codekey=key-2", account.currentState.qrLogin.qrUrl)
        assertEquals(QR_LIFETIME_SECONDS, account.currentState.qrLogin.remainingSeconds)

        account.cancelQrLogin()
        account.close()
    }

    @Test
    fun cancelQrLoginResetsToIdle() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        val account = makeQrAccount(backgroundScope, storage, gateway, delay = { awaitCancellation() })

        account.startQrLogin()
        runCurrent()
        assertEquals(QrLoginPhase.WAITING, account.currentState.qrLogin.phase)

        account.dispatch(AccountIntent.CancelQrLogin)
        runCurrent()

        assertEquals(QrLoginState(), account.currentState.qrLogin)
        assertNull(account.qrPollJob)
        assertTrue(gateway.checkedKeys.isEmpty())
        account.close()
    }

    @Test
    fun logoutCancelsActivePollAndResetsQrLogin() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        val account = makeQrAccount(backgroundScope, storage, gateway, delay = { awaitCancellation() })

        account.startQrLogin()
        runCurrent()
        assertEquals(QrLoginPhase.WAITING, account.currentState.qrLogin.phase)

        account.logout()

        assertEquals(QrLoginState(), account.currentState.qrLogin)
        assertNull(account.qrPollJob)
        assertTrue(gateway.checkedKeys.isEmpty())
        account.close()
    }

    @Test
    fun externalCompleteLoginCancelsActivePollWithoutSelfCancellingQrFlow() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        val account = makeQrAccount(backgroundScope, storage, gateway, delay = { awaitCancellation() })

        account.startQrLogin()
        runCurrent()
        assertEquals(QrLoginPhase.WAITING, account.currentState.qrLogin.phase)

        account.completeLogin(credential)

        assertEquals(profile, account.currentState.profile)
        assertEquals(QrLoginState(), account.currentState.qrLogin)
        assertNull(account.qrPollJob)
        account.close()
    }

    @Test
    fun confirmedProfileFailureFailsQrWithoutSavingSession() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { throw DomainError.AuthenticationRequired }
        gateway.checkResults += QrLoginStatus.Confirmed(credential)
        val account = makeQrAccount(backgroundScope, storage, gateway)
        val effects = mutableListOf<AccountEffect>()
        val collector = backgroundScope.launch { account.effects.collect { effects += it } }

        account.startQrLogin()
        account.qrPollJob?.join()

        val qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.FAILED, qr.phase)
        assertEquals("Authentication required", qr.error)
        assertEquals("key-1", qr.unikey)
        assertNull(storage.saved)
        assertTrue(account.currentState.profile == null)
        assertTrue(effects.any { it is AccountEffect.LoginFailed })
        collector.cancel()
        account.close()
    }

    @Test
    fun qrGatewayUnavailableFailsWithMessage() = runTest {
        val storage = AccountTestStorage()
        val account = NeteaseAccountStore(
            accountGateway = FakeAccountGateway(storage) { profile },
            credentialStore = storage,
            scope = backgroundScope,
            avatarLoader = FakeAvatarLoader(onClear = { storage.clearAvatars() }),
            startupAvatarPort = FakeStartupAvatarPort(storage),
            qrDelayMillis = {},
        )
        assertNull(account.qrLoginGateway)

        account.startQrLogin()
        account.qrPollJob?.join()

        val qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.FAILED, qr.phase)
        assertNotNull(qr.error)
        assertNull(qr.unikey)
        account.close()
    }

    @Test
    fun createQrKeyRetriesTransientErrorsThenSucceeds() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        gateway.createErrors += DomainError.Network(code = 503)
        gateway.createErrors += DomainError.EmptyResponse(statusCode = 200)
        gateway.checkResults += QrLoginStatus.Confirmed(credential)
        val account = makeQrAccount(backgroundScope, storage, gateway)

        account.startQrLogin()
        account.qrPollJob?.join()

        assertEquals(3, gateway.createCalls)
        assertEquals("key-3", account.currentState.qrLogin.unikey)
        assertEquals(QrLoginPhase.CONFIRMED, account.currentState.qrLogin.phase)
        assertEquals(profile, storage.saved?.profile)
        account.close()
    }

    @Test
    fun createQrKeyExhaustsAttemptsFails() = runTest {
        val storage = AccountTestStorage()
        val gateway = FakeQrAccountGateway(storage) { profile }
        repeat(QR_INIT_RETRY_ATTEMPTS) { gateway.createErrors += DomainError.Network(code = 503) }
        val account = makeQrAccount(backgroundScope, storage, gateway)

        account.startQrLogin()
        account.qrPollJob?.join()

        assertEquals(QR_INIT_RETRY_ATTEMPTS, gateway.createCalls)
        val qr = account.currentState.qrLogin
        assertEquals(QrLoginPhase.FAILED, qr.phase)
        assertNotNull(qr.error)
        assertNull(qr.unikey)
        assertTrue(gateway.checkedKeys.isEmpty())
        account.close()
    }
}
