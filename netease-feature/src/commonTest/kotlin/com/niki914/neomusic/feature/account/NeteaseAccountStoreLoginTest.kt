package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseAccountStoreLoginTest {
    private val first = UserProfile(userId = 1L, nickname = "First", avatarUrl = null)
    private val second = UserProfile(userId = 2L, nickname = "Second", avatarUrl = null)
    private val third = UserProfile(userId = 3L, nickname = "Third", avatarUrl = null)

    @Test
    fun failedLoginCandidatesReleaseOnlyTheirOwnCookies() = runTest {
        val active = AuthCredential("active")
        val storage = AccountTestStorage()
        val account = makeTestAccount(backgroundScope, storage, validate = {
            storage.validationError?.let { throw it }
            first
        })
        account.completeLogin(active)
        storage.validationError = DomainError.AuthenticationRequired
        for (value in listOf("invalid-a", "invalid-b", "active")) {
            assertFailsWith<DomainError.AuthenticationRequired> {
                account.completeLogin(AuthCredential(value))
            }
            assertEquals(first.userId, account.currentState.profile?.userId)
        }
        assertEquals(listOf("invalid-a", "invalid-b"), storage.clearedCookies)
        account.close()
    }

    @Test
    fun candidateValidationAndPersistenceFailuresKeepPreviousAccount() = runTest {
        val storage = AccountTestStorage()
        val oldCredential = AuthCredential("first")
        val account = makeTestAccount(backgroundScope, storage, validate = { credential ->
            if (credential == oldCredential) first
            else {
                storage.validationError?.let { throw it }
                second
            }
        })
        account.completeLogin(oldCredential)
        val oldSaved = storage.saved
        val oldClears = storage.cacheClears

        storage.validationError = DomainError.AuthenticationRequired
        assertFailsWith<DomainError.AuthenticationRequired> {
            account.completeLogin(AuthCredential("second"))
        }
        assertEquals(first, account.currentState.profile)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        assertNull(account.currentState.error)
        assertEquals(oldSaved, storage.saved)
        assertEquals(oldClears, storage.cacheClears)

        storage.validationError = null
        storage.saveError = DomainError.CredentialStoreFailure(-1)
        assertFailsWith<DomainError.CredentialStoreFailure> {
            account.completeLogin(AuthCredential("second"))
        }
        assertEquals(first, account.currentState.profile)
        assertEquals(oldSaved, storage.saved)
        assertNull(account.currentState.error)

        storage.saveError = null
        account.completeLogin(AuthCredential("second"))
        assertEquals(second, account.currentState.profile)
        assertEquals(second, storage.saved?.profile)
        assertEquals(oldClears + 1, storage.cacheClears)
        account.close()
    }

    @Test
    fun newLoginWaitsForOlderLoginAndPublishesOnlyNewCredential() = runTest {
        val storage = AccountTestStorage()
        val request = AccountTestRequest<UserProfile>()
        val oldCredential = AuthCredential("first")
        var requests = 0
        val account = makeTestAccount(backgroundScope, storage, validate = { credential ->
            requests += 1
            if (credential == oldCredential) request.awaitValue(allowFinishOnCancel = true) else second
        })
        var olderCancelled = false
        val older = launch {
            try {
                account.completeLogin(oldCredential)
            } catch (_: CancellationException) {
                olderCancelled = true
            }
        }
        request.started.await()
        val newer = launch { account.completeLogin(AuthCredential("second")) }
        request.cancelled.await()
        assertEquals(1, requests)
        request.finish(first)
        older.join()
        newer.join()
        assertTrue(olderCancelled)
        assertEquals(second, account.currentState.profile)
        assertEquals(listOf(second), storage.writes.map { it.profile })
        account.close()
    }

    @Test
    fun cancelDuringCredentialSaveRestoresPreviousCredential() = runTest {
        val storage = AccountTestStorage()
        val oldCredential = AuthCredential("first")
        val account = makeTestAccount(backgroundScope, storage, validate = {
            if (it == oldCredential) first else second
        })
        account.completeLogin(oldCredential)
        val oldSaved = storage.saved
        val write = AccountTestRequest<Unit>()
        storage.beforeSave = { value ->
            if (value.profile.userId == second.userId) write.awaitValue(allowFinishOnCancel = true)
        }
        var loginCancelled = false
        val login = launch {
            try {
                account.completeLogin(AuthCredential("second"))
            } catch (_: CancellationException) {
                loginCancelled = true
            }
        }
        write.started.await()
        login.cancel()
        write.cancelled.await()
        write.finish(Unit)
        login.join()
        assertTrue(loginCancelled)
        assertEquals(first, account.currentState.profile)
        assertEquals(oldSaved, storage.saved)
        assertEquals(listOf(second, first), storage.writes.takeLast(2).map { it.profile })
        assertNull(account.currentState.error)
        account.close()
    }

    @Test
    fun rollbackFailureIsReportedAndLogoutClearsRemainingCredential() = runTest {
        val storage = AccountTestStorage()
        val write = AccountTestRequest<Unit>()
        storage.beforeSave = { write.awaitValue(allowFinishOnCancel = true) }
        storage.deleteError = DomainError.CredentialStoreFailure(-1)
        val account = makeTestAccount(backgroundScope, storage, validate = { first })
        var rollbackReported = false
        val login = launch {
            try {
                account.completeLogin(AuthCredential("first"))
            } catch (_: CredentialRollbackFailure) {
                rollbackReported = true
            }
        }
        write.started.await()
        login.cancel()
        write.cancelled.await()
        write.finish(Unit)
        login.join()
        assertTrue(rollbackReported)
        assertNull(account.currentState.profile)
        assertNotNull(account.currentState.error)
        assertNotNull(storage.saved)
        storage.deleteError = null
        account.logout()
        assertNull(storage.saved)
        assertNull(account.currentState.error)
        account.close()
    }

    @Test
    fun newLoginWaitsForCancelledSaveRollbackBeforePublishingNext() = runTest {
        val storage = AccountTestStorage()
        val firstCred = AuthCredential("first")
        val secondCred = AuthCredential("second")
        var requests = 0
        val account = makeTestAccount(backgroundScope, storage, validate = {
            requests += 1
            when (it) {
                firstCred -> first
                secondCred -> second
                else -> third
            }
        })
        account.completeLogin(firstCred)
        val write = AccountTestRequest<Unit>()
        storage.beforeSave = { value ->
            if (value.profile.userId == second.userId) write.awaitValue(allowFinishOnCancel = true)
        }
        val older = launch {
            try {
                account.completeLogin(secondCred)
            } catch (_: CancellationException) {
            }
        }
        write.started.await()
        val newer = launch { account.completeLogin(AuthCredential("third")) }
        write.cancelled.await()
        assertEquals(2, requests)
        write.finish(Unit)
        older.join()
        newer.join()
        assertEquals(third, account.currentState.profile)
        assertEquals(third, storage.saved?.profile)
        assertEquals(listOf(first, second, first, third), storage.writes.map { it.profile })
        account.close()
    }

    @Test
    fun purgeFailureAfterPersistKeepsNewSessionAndCookies() = runTest {
        val storage = AccountTestStorage()
        val firstCred = AuthCredential("first")
        val secondCred = AuthCredential("second")
        val music = FakeMusicSessionPort()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { if (it == firstCred) first else second },
            music = music,
        )
        account.completeLogin(firstCred)
        music.purgeError = IllegalStateException("disk busy")

        account.completeLogin(secondCred)

        assertEquals(second, account.currentState.profile)
        assertEquals(second, storage.saved?.profile)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        assertEquals(listOf("first"), storage.clearedCookies)
        assertEquals(listOf(first.userId), music.purgedOwners)
        account.close()
    }

    @Test
    fun cookieClearFailureBeforePersistAbortsLoginWithoutSaving() = runTest {
        val storage = AccountTestStorage()
        val firstCred = AuthCredential("first")
        val secondCred = AuthCredential("second")
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { if (it == firstCred) first else second },
        )
        account.completeLogin(firstCred)
        storage.clearCookiesError = IllegalStateException("jar stuck")

        assertFailsWith<IllegalStateException> {
            account.completeLogin(secondCred)
        }

        assertEquals(first, storage.saved?.profile)
        assertEquals(first, account.currentState.profile)
        account.close()
    }
}
