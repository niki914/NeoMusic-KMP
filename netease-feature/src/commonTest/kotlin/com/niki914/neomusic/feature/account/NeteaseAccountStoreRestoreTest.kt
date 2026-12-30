package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.RestoredPlaybackIdentity
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseAccountStoreRestoreTest {
    private val first = UserProfile(userId = 1L, nickname = "First", avatarUrl = null)

    @Test
    fun initializationHasNoSideEffectsAndEmptyRestoreDoesNotValidate() = runTest {
        val storage = AccountTestStorage()
        var requests = 0
        val account = makeTestAccount(backgroundScope, storage, validate = { requests += 1; first })
        assertEquals(0, storage.reads)
        assertEquals(0, requests)
        account.restore()
        account.restore()
        account.revalidate()
        assertEquals(1, storage.reads)
        assertEquals(0, requests)
        assertNull(account.currentState.profile)
        assertEquals(AccountValidationState.SIGNED_OUT, account.currentState.validationState)
        account.close()
    }

    @Test
    fun cachedContentRestorationFinishesBeforeNetworkValidation() = runTest {
        val storage = AccountTestStorage()
        storage.saved = SavedSession(first, AuthCredential("saved"))
        val network = AccountTestRequest<UserProfile>()
        var validations = 0
        val account = makeTestAccount(backgroundScope, storage, validate = {
            validations += 1
            network.awaitValue()
        })
        account.restoreCachedContent()
        assertEquals(first, account.currentState.profile)
        assertEquals(AccountValidationState.UNVERIFIED, account.currentState.validationState)
        assertEquals(0, validations)
        assertEquals(1, storage.reads)

        val validationJob = launch { account.revalidate() }
        network.started.await()
        account.restoreCachedContent()
        assertEquals(1, storage.reads)
        assertEquals(1, validations)
        network.finish(first)
        validationJob.join()
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        account.close()
    }

    @Test
    fun revalidationPersistsOnlyChangedProfile() = runTest {
        val storage = AccountTestStorage()
        val saved = SavedSession(first, AuthCredential("saved"))
        storage.saved = saved
        val updated = UserProfile(userId = first.userId, nickname = "Updated", avatarUrl = null)
        var remote = first
        val account = makeTestAccount(backgroundScope, storage, validate = { remote })

        account.restore()
        account.revalidate()
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        assertEquals(saved, storage.saved)
        assertTrue(storage.writes.isEmpty())

        remote = updated
        account.revalidate()
        assertEquals(updated, account.currentState.profile)
        assertEquals(listOf(updated), storage.writes.map { it.profile })
        account.close()
    }

    @Test
    fun emptyOrUnreadableCredentialFinishesCachePhaseWithoutNetwork() = runTest {
        for (fails in listOf(false, true)) {
            val storage = AccountTestStorage()
            if (fails) storage.readError = DomainError.CredentialStoreFailure(-1)
            val account = makeTestAccount(backgroundScope, storage, validate = {
                fail("Cache phase must not validate credentials")
            })
            account.restoreCachedContent()
            assertNull(account.currentState.profile)
            assertEquals(1, storage.reads)
            assertEquals(
                if (fails) AccountValidationState.UNVERIFIED else AccountValidationState.SIGNED_OUT,
                account.currentState.validationState,
            )
            assertEquals(fails, account.currentState.error != null)
            assertEquals(0, storage.deletions)
            assertEquals(
                if (fails) RestoredPlaybackIdentity.Pending else RestoredPlaybackIdentity.SignedOut,
                account.currentState.restoredPlaybackIdentity,
            )
            account.close()
        }
    }

    @Test
    fun transientCredentialReadRetainsPendingIdentityUntilRecovery() = runTest {
        val storage = AccountTestStorage()
        storage.saved = SavedSession(first, AuthCredential("saved"))
        storage.readError = DomainError.CredentialStoreFailure(-25308)
        val account = makeTestAccount(backgroundScope, storage, validate = { first })

        account.restoreCachedContent()
        assertEquals(RestoredPlaybackIdentity.Pending, account.currentState.restoredPlaybackIdentity)
        assertFalse(account.currentState.hasRestored)
        assertEquals("Keychain OSStatus -25308", account.currentState.errorTechnicalDetails)

        storage.readError = null
        account.restoreCachedContent()
        assertEquals(RestoredPlaybackIdentity.SignedIn("1"), account.currentState.restoredPlaybackIdentity)
        assertEquals(2, storage.reads)
        assertEquals(0, storage.deletions)
        account.close()
    }

    @Test
    fun libraryCacheRestorationLeavesHomeForIndependentPhase() = runTest {
        val storage = AccountTestStorage()
        storage.saved = SavedSession(first, AuthCredential("saved"))
        val home = FakeRefreshableSessionPort()
        val artists = FakeRefreshableSessionPort()
        val search = FakeSessionStore()
        val downloads = FakeDownloadSessionPort()
        var validations = 0
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { validations += 1; first },
            home = home,
            artists = artists,
            search = search,
            downloads = downloads,
        )

        account.restoreCachedContent()
        assertEquals(first, account.currentState.profile)
        assertNull(home.activeUserId)
        assertEquals(1, downloads.restoreCalls)
        assertEquals(first.userId, artists.activeUserId)
        assertEquals(first.userId, search.activeUserId)
        assertEquals(0, validations)

        account.restoreHomeCachedContent()
        assertEquals(first.userId, home.activeUserId)
        assertEquals(0, validations)
        assertEquals(AccountValidationState.UNVERIFIED, account.currentState.validationState)
        account.close()
    }

    @Test
    fun unreadableCredentialStillRestoresPublicHomeCache() = runTest {
        val storage = AccountTestStorage()
        storage.readError = DomainError.CredentialStoreFailure(-34018)
        val home = FakeRefreshableSessionPort()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { fail("Public restore must not validate credentials") },
            home = home,
        )
        account.restoreCachedContent()
        account.restoreHomeCachedContent()
        assertEquals(1, home.activations.size)
        assertNull(home.activations.single().first)
        assertFalse(account.currentState.hasRestored)
        assertEquals(RestoredPlaybackIdentity.Pending, account.currentState.restoredPlaybackIdentity)
        assertEquals("Keychain OSStatus -34018", account.currentState.errorTechnicalDetails)
        account.close()
    }

    @Test
    fun temporaryFailuresPreserveSessionAndSuccessfulRetryRefreshes() = runTest {
        val failures = listOf(
            DomainError.Network(code = -1009, message = "offline"),
            DomainError.Network(code = -1001, message = "timeout"),
            DomainError.Http(503),
            DomainError.InvalidResponse("bad json"),
        )
        val refreshed = UserProfile(userId = first.userId, nickname = "Updated", avatarUrl = null)
        for (failure in failures) {
            val storage = AccountTestStorage()
            val saved = SavedSession(first, AuthCredential("saved"))
            storage.saved = saved
            storage.validationError = failure
            val account = makeTestAccount(backgroundScope, storage, validate = {
                storage.validationError?.let { throw it }
                refreshed
            })
            account.restore()
            assertEquals(first, account.currentState.profile)
            assertEquals(AccountValidationState.UNVERIFIED, account.currentState.validationState)
            assertNotNull(account.currentState.error)
            assertEquals(saved, storage.saved)
            assertEquals(0, storage.deletions)

            storage.validationError = null
            account.revalidate()
            assertEquals(refreshed, account.currentState.profile)
            assertEquals(AccountValidationState.VALID, account.currentState.validationState)
            assertNull(account.currentState.error)
            account.close()
        }
    }

    @Test
    fun explicitAuthFailureClearsSessionAndDeletesCredential() = runTest {
        val storage = AccountTestStorage()
        storage.saved = SavedSession(first, AuthCredential("expired"))
        var requests = 0
        val account = makeTestAccount(backgroundScope, storage, validate = {
            requests += 1
            throw DomainError.AuthenticationRequired
        })
        val effects = mutableListOf<AccountEffect>()
        val collector = launch { account.effects.collect { effects += it } }
        account.restore()
        advanceUntilIdle()
        assertNull(account.currentState.profile)
        assertEquals(AccountValidationState.REQUIRES_LOGIN, account.currentState.validationState)
        assertNotNull(account.currentState.error)
        assertNull(storage.saved)
        assertEquals(1, storage.deletions)
        assertTrue(effects.contains(AccountEffect.RequiresLogin))
        account.revalidate()
        assertEquals(1, requests)
        collector.cancel()
        account.close()
    }

    @Test
    fun serviceAuthErrorRecheckPreservesValidOrClearsExpired() = runTest {
        val storage = AccountTestStorage()
        var requests = 0
        val home = FakeRefreshableSessionPort()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = {
                requests += 1
                storage.validationError?.let { throw it }
                first
            },
            home = home,
        )
        account.completeLogin(AuthCredential("valid"))
        home.authHandler?.invoke()
        testScheduler.runCurrent()
        assertEquals(2, requests)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        assertEquals(first.userId, storage.saved?.profile?.userId)

        storage.validationError = DomainError.AuthenticationRequired
        account.recheckAuthentication()
        assertNull(storage.saved)
        assertNull(account.currentState.profile)
        assertEquals(AccountValidationState.REQUIRES_LOGIN, account.currentState.validationState)
        account.close()
    }

    @Test
    fun restoreAndForegroundValidationJoinSameRequest() = runTest {
        val storage = AccountTestStorage()
        storage.saved = SavedSession(first, AuthCredential("saved"))
        val request = AccountTestRequest<UserProfile>()
        var requests = 0
        val account = makeTestAccount(backgroundScope, storage, validate = {
            requests += 1
            request.awaitValue()
        })
        val original = launch { account.restore() }
        request.started.await()
        assertEquals(AccountValidationState.VALIDATING, account.currentState.validationState)
        val duplicate = launch { account.restore() }
        val foreground = launch { account.revalidate() }
        advanceUntilIdle()
        request.finish(first)
        original.join()
        duplicate.join()
        foreground.join()
        assertEquals(1, storage.reads)
        assertEquals(1, requests)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        account.close()
    }

    @Test
    fun revalidateDuringCacheOnlyRestoreStillValidatesSession() = runTest {
        val storage = AccountTestStorage()
        storage.saved = SavedSession(first, AuthCredential("saved"))
        val read = AccountTestRequest<Unit>()
        storage.beforeRead = { read.awaitValue() }
        var validations = 0
        val account = makeTestAccount(backgroundScope, storage, validate = {
            validations += 1
            first
        })
        val cached = launch { account.restoreCachedContent() }
        read.started.await()
        val revalidate = launch { account.revalidate() }
        advanceUntilIdle()
        read.finish(Unit)
        cached.join()
        revalidate.join()
        assertEquals(1, storage.reads)
        assertEquals(1, validations)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        account.close()
    }
}
