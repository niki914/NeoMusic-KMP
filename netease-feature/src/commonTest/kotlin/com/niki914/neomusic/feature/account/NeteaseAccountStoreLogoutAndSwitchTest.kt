package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.RestoredPlaybackIdentity
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseAccountStoreLogoutAndSwitchTest {
    private val first = UserProfile(userId = 1L, nickname = "First", avatarUrl = null)
    private val second = UserProfile(userId = 2L, nickname = "Second", avatarUrl = null)

    @Test
    fun logoutDuringSaveWaitsForRollbackThenDeletesCredential() = runTest {
        val storage = AccountTestStorage()
        val write = AccountTestRequest<Unit>()
        storage.beforeSave = { write.awaitValue(allowFinishOnCancel = true) }
        val account = makeTestAccount(backgroundScope, storage, validate = { first })
        val login = launch {
            try {
                account.completeLogin(AuthCredential("first"))
            } catch (_: CancellationException) {
            }
        }
        write.started.await()
        val logout = launch { account.logout() }
        write.cancelled.await()
        assertEquals(0, storage.deletions)
        assertTrue(account.currentState.isLoggingOut)
        write.finish(Unit)
        login.join()
        logout.join()
        assertNull(storage.saved)
        assertNull(account.currentState.profile)
        assertEquals(AccountValidationState.SIGNED_OUT, account.currentState.validationState)
        account.close()
    }

    @Test
    fun logoutFlushesPendingPlaybackReportsAndPurgesOwnerDiskState() = runTest {
        val storage = AccountTestStorage()
        val music = FakeMusicSessionPort()
        val home = FakeRefreshableSessionPort()
        val artists = FakeRefreshableSessionPort()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { first },
            music = music,
            home = home,
            artists = artists,
        )
        account.completeLogin(AuthCredential("first"))
        testScheduler.runCurrent()
        assertEquals(1, music.loginRefreshes)
        assertEquals(1, home.loginRefreshes)
        assertEquals(1, artists.loginRefreshes)

        account.logout()
        assertEquals(1, music.flushCalls)
        assertEquals(listOf(first.userId), music.purgedOwners)
        assertNull(music.currentUserId)
        assertEquals(RestoredPlaybackIdentity.SignedOut, account.currentState.restoredPlaybackIdentity)
        account.close()
    }

    @Test
    fun failedLogoutRestoresChildStoresAndSession() = runTest {
        val storage = AccountTestStorage().apply {
            saved = SavedSession(first, AuthCredential("first"))
        }
        val music = FakeMusicSessionPort()
        val search = FakeSessionStore()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { first },
            music = music,
            search = search,
        )
        account.restoreCachedContent()
        storage.deleteError = DomainError.CredentialStoreFailure(-1)
        assertFailsWith<DomainError.CredentialStoreFailure> { account.logout() }
        assertEquals(first, account.currentState.profile)
        assertEquals(first.userId, music.currentUserId)
        assertEquals(first.userId, search.activeUserId)
        assertEquals(RestoredPlaybackIdentity.SignedIn("1"), account.currentState.restoredPlaybackIdentity)
        assertNotNull(account.currentState.error)

        storage.deleteError = null
        account.logout()
        assertNull(music.currentUserId)
        assertNull(search.activeUserId)
        assertEquals(RestoredPlaybackIdentity.SignedOut, account.currentState.restoredPlaybackIdentity)
        account.close()
    }

    @Test
    fun logoutWaitsForCacheReadAndSnapshotWrite() = runTest {
        val storage = AccountTestStorage().apply {
            saved = SavedSession(first, AuthCredential("saved"))
        }
        val read = AccountTestRequest<Unit>()
        storage.beforeRead = { read.awaitValue(allowFinishOnCancel = true) }
        val account = makeTestAccount(backgroundScope, storage, validate = { first })
        val restore = launch { account.restoreCachedContent() }
        read.started.await()
        val logout = launch { account.logout() }
        read.cancelled.await()
        assertTrue(account.currentState.isLoggingOut)
        assertEquals(0, storage.deletions)
        read.finish(Unit)
        restore.join()
        logout.join()
        assertNull(account.currentState.profile)
        assertNull(storage.saved)
        assertEquals(AccountValidationState.SIGNED_OUT, account.currentState.validationState)
        account.close()

        val snapStorage = AccountTestStorage()
        val profile = UserProfile(1L, "First", "https://example.com/first.png")
        snapStorage.saved = SavedSession(profile, AuthCredential("saved"))
        val write = AccountTestRequest<Unit>()
        snapStorage.beforeSnapshotSave = { write.awaitValue(allowFinishOnCancel = true) }
        val snapAccount = makeTestAccount(backgroundScope, snapStorage, validate = { profile }, avatar = { byteArrayOf(9, 8, 7) })
        snapAccount.restore()
        write.started.await()
        val snapLogout = launch { snapAccount.logout() }
        write.cancelled.await()
        assertEquals(0, snapStorage.deletions)
        write.finish(Unit)
        snapLogout.join()
        assertEquals(listOf("saved:1", "cleared"), snapStorage.avatarEvents)
        assertNull(snapStorage.avatarSnapshot)
        assertNull(snapAccount.currentState.avatarBytes)
        snapAccount.close()
    }

    @Test
    fun logoutWaitsForAvatarAndFailureDoesNotInvalidateAccount() = runTest {
        val storage = AccountTestStorage()
        val image = AccountTestRequest<ByteArray>()
        val profile = UserProfile(1L, "First", "https://example.com/a.png")
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { profile },
            avatar = { image.awaitValue(allowFinishOnCancel = true) },
        )
        account.completeLogin(AuthCredential("first"))
        image.started.await()
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        assertFalse(account.currentState.isAuthenticating)
        val logout = launch { account.logout() }
        image.cancelled.await()
        assertEquals(0, storage.deletions)
        image.fail(DomainError.Network(-1009, "offline"))
        logout.join()
        assertNull(account.currentState.avatarBytes)
        assertNull(account.currentState.error)
        assertNull(account.currentState.profile)
        account.close()
    }

    @Test
    fun accountSwitchWaitsForOldAvatarAndPurgesOldOwner() = runTest {
        val storage = AccountTestStorage()
        val firstUrl = "https://example.com/first.png"
        val secondUrl = "https://example.com/second.png"
        val firstProfile = UserProfile(1L, "First", firstUrl)
        val secondProfile = UserProfile(2L, "Second", secondUrl)
        val firstCred = AuthCredential("first")
        val music = FakeMusicSessionPort()
        val image = AccountTestRequest<ByteArray>()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { if (it == firstCred) firstProfile else secondProfile },
            avatar = { url -> if (url == firstUrl) image.awaitValue(allowFinishOnCancel = true) else byteArrayOf(21, 22) },
            music = music,
        )
        account.completeLogin(firstCred)
        image.started.await()
        val switchJob = launch { account.completeLogin(AuthCredential("second")) }
        image.cancelled.await()
        assertEquals(firstProfile, account.currentState.profile)
        image.finish(byteArrayOf(11, 12))
        switchJob.join()
        advanceUntilIdle()
        assertEquals(secondProfile, account.currentState.profile)
        assertContentEquals(byteArrayOf(21, 22), account.currentState.avatarBytes)
        assertEquals(listOf(firstProfile.userId), music.purgedOwners)
        account.close()
    }

    @Test
    fun switchWaitsForOldRevalidationAndRejectsLateProfile() = runTest {
        val storage = AccountTestStorage()
        val request = AccountTestRequest<UserProfile>()
        val firstCred = AuthCredential("first")
        var gated = false
        val account = makeTestAccount(backgroundScope, storage, validate = { cred ->
            if (cred != firstCred) second
            else if (gated) request.awaitValue(allowFinishOnCancel = true)
            else first
        })
        account.completeLogin(firstCred)
        gated = true
        val validation = launch { account.revalidate() }
        request.started.await()
        val replacement = launch { account.completeLogin(AuthCredential("second")) }
        request.cancelled.await()
        assertEquals(first, account.currentState.profile)
        assertEquals(1, storage.writes.size)
        request.finish(UserProfile(1L, "Late", null))
        validation.join()
        replacement.join()
        assertEquals(second, account.currentState.profile)
        assertEquals(listOf(first, second), storage.writes.map { it.profile })
        account.close()
    }

    @Test
    fun switchWaitsForPendingSnapshotWriteBeforePublishingNewAvatar() = runTest {
        val storage = AccountTestStorage()
        val firstUrl = "https://example.com/first.png"
        val secondUrl = "https://example.com/second.png"
        val firstProfile = UserProfile(1L, "First", firstUrl)
        val secondProfile = UserProfile(2L, "Second", secondUrl)
        val firstCred = AuthCredential("first")
        storage.saved = SavedSession(firstProfile, firstCred)
        val write = AccountTestRequest<Unit>()
        storage.beforeSnapshotSave = { snapshot ->
            if (snapshot.userId == firstProfile.userId) write.awaitValue(allowFinishOnCancel = true)
        }
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { if (it == firstCred) firstProfile else secondProfile },
            avatar = { if (it == firstUrl) byteArrayOf(11, 12) else byteArrayOf(21, 22) },
        )
        account.restore()
        write.started.await()
        val replacement = launch { account.completeLogin(AuthCredential("second")) }
        write.cancelled.await()
        assertEquals(firstProfile, account.currentState.profile)
        assertEquals(0, storage.cacheClears)
        write.finish(Unit)
        replacement.join()
        advanceUntilIdle()
        assertEquals(secondProfile, account.currentState.profile)
        assertContentEquals(byteArrayOf(21, 22), account.currentState.avatarBytes)
        assertEquals(listOf("saved:1", "cleared", "saved:2"), storage.avatarEvents)
        account.close()
    }

    @Test
    fun dispatchLogoutInterruptsInFlightRestore() = runTest {
        val storage = AccountTestStorage().apply {
            saved = SavedSession(first, AuthCredential("saved"))
        }
        val validation = AccountTestRequest<UserProfile>()
        val account = makeTestAccount(backgroundScope, storage, validate = {
            validation.awaitValue(allowFinishOnCancel = true)
        })
        val effects = mutableListOf<AccountEffect>()
        val collector = launch { account.effects.collect { effects += it } }
        account.dispatch(AccountIntent.Restore)
        validation.started.await()
        account.dispatch(AccountIntent.Logout)
        validation.cancelled.await()
        validation.finish(first)
        testScheduler.runCurrent()
        assertNull(account.currentState.profile)
        assertNull(storage.saved)
        assertTrue(effects.contains(AccountEffect.LogoutSucceeded))
        collector.cancel()
        account.close()
    }

    @Test
    fun purgeFailureAfterCredentialDeleteKeepsAccountSignedOut() = runTest {
        val storage = AccountTestStorage()
        val music = FakeMusicSessionPort()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { first },
            music = music,
        )
        account.completeLogin(AuthCredential("first"))
        music.purgeError = IllegalStateException("disk busy")

        account.logout()

        assertNull(storage.saved)
        assertNull(account.currentState.profile)
        assertEquals(AccountValidationState.SIGNED_OUT, account.currentState.validationState)
        assertNull(account.currentState.error)
        assertEquals(listOf(first.userId), music.purgedOwners)
        assertEquals(listOf("first"), storage.clearedCookies)
        account.close()
    }
}
