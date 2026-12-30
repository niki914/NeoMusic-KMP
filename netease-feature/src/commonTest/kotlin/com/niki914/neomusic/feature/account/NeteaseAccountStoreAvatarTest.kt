package com.niki914.neomusic.feature.account

import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.persistence.AtomicJsonStore
import com.niki914.neomusic.feature.persistence.dto.AvatarSnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.persistence.withTempDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseAccountStoreAvatarTest {
    private val first = UserProfile(userId = 1L, nickname = "First", avatarUrl = null)

    @Test
    fun missingOrMismatchedStartupSnapshotIsCleared() = runTest {
        val url = "https://example.com/startup.png"
        val snapshot = AccountAvatarSnapshot(first.userId, url, byteArrayOf(11, 12, 13))
        val storage = AccountTestStorage().apply { avatarSnapshot = snapshot }
        val account = makeTestAccount(backgroundScope, storage, validate = {
            fail("Missing credential must not validate")
        }, startupAvatar = snapshot)
        assertContentEquals(byteArrayOf(11, 12, 13), account.currentState.avatarBytes)
        account.restore()
        assertNull(account.currentState.avatarBytes)
        assertNull(storage.avatarSnapshot)
        assertEquals(1, storage.cacheClears)
        account.close()

        val other = UserProfile(userId = 2L, nickname = "Other", avatarUrl = url)
        val noAvatar = UserProfile(userId = 1L, nickname = "NoAvatar", avatarUrl = null)
        for (target in listOf(other, noAvatar)) {
            val s = AccountTestStorage().apply {
                avatarSnapshot = snapshot
                saved = SavedSession(target, AuthCredential("saved"))
            }
            val a = makeTestAccount(backgroundScope, s, validate = { target }, startupAvatar = snapshot)
            a.restore()
            advanceUntilIdle()
            assertNull(a.currentState.avatarBytes)
            assertNull(s.avatarSnapshot)
            assertEquals(1, s.cacheClears)
            a.close()
        }
    }

    @Test
    fun startupSnapshotSurvivesTransientKeychainReadFailure() = runTest {
        val url = "https://example.com/startup.png"
        val bytes = byteArrayOf(11, 12, 13)
        val snapshot = AccountAvatarSnapshot(first.userId, url, bytes)
        val storage = AccountTestStorage().apply {
            avatarSnapshot = snapshot
            readError = DomainError.CredentialStoreFailure(-1)
        }
        val account = makeTestAccount(backgroundScope, storage, validate = {
            fail("Failed credential read must not validate")
        }, startupAvatar = snapshot)
        account.restore()
        assertNull(account.currentState.profile)
        assertContentEquals(bytes, account.currentState.avatarBytes)
        assertContentEquals(bytes, storage.avatarSnapshot?.imageBytes)
        assertEquals(AccountValidationState.UNVERIFIED, account.currentState.validationState)
        assertEquals(0, storage.cacheClears)
        assertEquals(0, storage.deletions)
        account.close()
    }

    @Test
    fun sameOwnerStartupSnapshotSurvivesUrlChangeAndRejectsLatePreviousUrl() = runTest {
        val oldUrl = "https://p4.music.126.net/avatar.png"
        val newUrl = "https://p3.music.126.net/avatar.png"
        val original = byteArrayOf(11, 12, 13)
        val stale = byteArrayOf(31, 32, 33)
        val refreshed = byteArrayOf(21, 22, 23)
        val oldProfile = UserProfile(1L, "First", oldUrl)
        val newProfile = UserProfile(1L, "First", newUrl)
        val snapshot = AccountAvatarSnapshot(1L, oldUrl, original)
        val storage = AccountTestStorage().apply {
            avatarSnapshot = snapshot
            saved = SavedSession(oldProfile, AuthCredential("saved"))
        }
        val validation = AccountTestRequest<UserProfile>()
        val oldImage = AccountTestRequest<ByteArray>()
        val newImage = AccountTestRequest<ByteArray>()
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { validation.awaitValue() },
            avatar = { url -> if (url == oldUrl) oldImage.awaitValue(allowFinishOnCancel = true) else newImage.awaitValue() },
            startupAvatar = snapshot,
        )
        val restore = launch { account.restore() }
        validation.started.await()
        oldImage.started.await()
        assertContentEquals(original, account.currentState.avatarBytes)
        validation.finish(newProfile)
        oldImage.cancelled.await()
        assertContentEquals(original, account.currentState.avatarBytes)
        oldImage.finish(stale)
        newImage.started.await()
        restore.join()
        assertContentEquals(original, account.currentState.avatarBytes)
        newImage.finish(refreshed)
        testScheduler.runCurrent()
        assertContentEquals(refreshed, account.currentState.avatarBytes)
        assertEquals(newUrl, storage.avatarSnapshot?.avatarUrl)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        account.close()
    }

    @Test
    fun avatarSanityCheckRejectsHtmlXmlAndJsonAndFailureKeepsAccountValid() = runTest {
        assertFalse(AccountAvatarCoordinator.isValidImageData(ByteArray(0)))
        assertFalse(AccountAvatarCoordinator.isValidImageData("  <!DOCTYPE html>".encodeToByteArray()))
        assertFalse(AccountAvatarCoordinator.isValidImageData("<html>error</html>".encodeToByteArray()))
        assertFalse(AccountAvatarCoordinator.isValidImageData("<?xml version=\"1.0\"?>".encodeToByteArray()))
        assertFalse(AccountAvatarCoordinator.isValidImageData("{\"code\":404}".encodeToByteArray()))
        assertFalse(AccountAvatarCoordinator.isValidImageData("{ \"code\": 404 }".encodeToByteArray()))
        assertFalse(AccountAvatarCoordinator.isValidImageData("[{\"code\":404}]".encodeToByteArray()))
        assertTrue(AccountAvatarCoordinator.isValidImageData(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))

        val storage = AccountTestStorage()
        val profile = UserProfile(1L, "First", "https://example.com/a.png")
        val account = makeTestAccount(
            backgroundScope,
            storage,
            validate = { profile },
            avatar = { throw DomainError.Network(-1009, "offline") },
        )
        account.completeLogin(AuthCredential("first"))
        advanceUntilIdle()
        assertEquals(profile, account.currentState.profile)
        assertEquals(AccountValidationState.VALID, account.currentState.validationState)
        assertNull(account.currentState.error)
        assertNull(account.currentState.avatarBytes)
        account.close()
    }

    @Test
    fun coldRestartRestoresSnapshotFromAtomicJsonStore() {
        withTempDirectory { dir ->
            runTest {
                val fs = platformFileSystem(dir)
                val jsonStore = AtomicJsonStore(fs, "avatar-snapshot.json")
                val avatarUrl = "https://example.com/avatar.png"
                val avatarBytes = byteArrayOf(1, 2, 3, 4, 5)
                val profile = UserProfile(1L, "Cold", avatarUrl)
                val filePort = object : StartupAvatarPort {
                    override suspend fun loadSnapshot(): AccountAvatarSnapshot? {
                        val raw = jsonStore.readTextWithFallback() ?: return null
                        val dto = FeatureJson.decodeFromString(AvatarSnapshotDto.serializer(), raw)
                        val bytes = dto.decodeImageBytesOrNull() ?: return null
                        return AccountAvatarSnapshot(dto.userId, dto.avatarUrl, bytes)
                    }

                    override suspend fun saveSnapshot(imageBytes: ByteArray, profile: UserProfile) {
                        val dto = AvatarSnapshotDto.fromImageBytes(profile.userId, profile.avatarUrl, imageBytes)
                        jsonStore.writeText(FeatureJson.encodeToString(AvatarSnapshotDto.serializer(), dto))
                    }

                    override suspend fun clearSnapshot() {
                        jsonStore.delete()
                    }
                }
                val storage = AccountTestStorage().apply {
                    saved = SavedSession(profile, AuthCredential("cold"))
                }
                val firstInstance = makeTestAccount(
                    backgroundScope,
                    storage,
                    validate = { profile },
                    avatar = { avatarBytes },
                    startupAvatarPort = filePort,
                )
                firstInstance.restore()
                advanceUntilIdle()
                assertContentEquals(avatarBytes, firstInstance.currentState.avatarBytes)
                firstInstance.close()

                val secondInstance = makeTestAccount(
                    backgroundScope,
                    storage,
                    validate = { profile },
                    avatar = { throw DomainError.Network(-1009, "offline") },
                    startupAvatarPort = filePort,
                )
                secondInstance.restoreCachedContent()
                assertContentEquals(avatarBytes, secondInstance.currentState.avatarBytes)
                secondInstance.close()
            }
        }
    }
}
