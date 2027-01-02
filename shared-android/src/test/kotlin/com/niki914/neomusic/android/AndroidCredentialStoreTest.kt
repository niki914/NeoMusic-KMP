package com.niki914.neomusic.android

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private suspend inline fun <reified T : Throwable> assertFailsWithSuspend(
    block: suspend () -> Unit,
) {
    try {
        block()
    } catch (error: Throwable) {
        if (error is T) return
        fail("Expected ${T::class.simpleName} but caught $error")
    }
    fail("Expected ${T::class.simpleName} but nothing was thrown")
}

class AndroidCredentialStoreTest {
    private lateinit var storageFile: File
    private lateinit var secretKey: SecretKey

    private val session = SavedSession(
        profile = UserProfile(
            userId = 42L,
            nickname = "Niki",
            avatarUrl = "https://p1.music.126.net/avatar.jpg",
        ),
        credential = AuthCredential("music-u-token", "csrf-token"),
    )

    private fun newStore() = AndroidCredentialStore(
        storageFile = storageFile,
        cipher = AesGcmSessionCipher(secretKey),
    )

    @Before
    fun setUp() {
        val dir = Files.createTempDirectory("android-credential-store-test").toFile()
        storageFile = File(dir, "session.enc")
        secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    @After
    fun tearDown() {
        storageFile.parentFile?.deleteRecursively()
    }

    @Test
    fun encryptsToDiskAndRoundTripsAcrossFreshInstance() = runBlocking {
        val store = newStore()
        assertNull(store.read())

        store.save(session)

        assertTrue(storageFile.exists())
        val raw = storageFile.readBytes()
        assertTrue("payload must carry the v1 header", raw.isNotEmpty() && raw[0] == 0x01.toByte())
        val rawText = raw.decodeToString()
        assertFalse("plaintext token must not appear on disk", rawText.contains("music-u-token"))
        assertFalse("plaintext csrf must not appear on disk", rawText.contains("csrf-token"))

        val restored = newStore().read()
        assertEquals(session, restored)
    }

    @Test
    fun rejectsTamperedCiphertext() = runBlocking {
        val store = newStore()
        store.save(session)

        val tampered = storageFile.readBytes()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        storageFile.writeBytes(tampered)

        assertFailsWithSuspend<DomainError.InvalidSavedSession> { newStore().read() }
    }

    @Test
    fun rejectsTruncatedPayload() = runBlocking {
        storageFile.writeBytes(byteArrayOf(0x01, 0x00, 0x01))
        assertFailsWithSuspend<DomainError.InvalidSavedSession> { newStore().read() }
    }

    @Test
    fun providerGeneratedIvRoundTrips() {
        val cipher = ProviderIvAesGcmSessionCipher(secretKey)
        val plaintext = "session-plaintext".encodeToByteArray()

        val payload = cipher.encrypt(plaintext)
        val secondPayload = cipher.encrypt(plaintext)

        assertTrue("payload must carry the v1 header", payload.isNotEmpty() && payload[0] == 0x01.toByte())
        assertEquals(1 + 12 + plaintext.size + 16, payload.size)
        assertFalse("provider IVs must differ per encryption", payload.contentEquals(secondPayload))
        assertTrue(plaintext.contentEquals(cipher.decrypt(payload)))
        assertTrue(plaintext.contentEquals(cipher.decrypt(secondPayload)))
        assertTrue(plaintext.contentEquals(AesGcmSessionCipher(secretKey).decrypt(payload)))
    }

    @Test
    fun deletesCleanly() = runBlocking {
        val store = newStore()
        store.save(session)
        assertTrue(storageFile.exists())

        store.delete()

        assertFalse(storageFile.exists())
        assertNull(newStore().read())
    }

    @Test
    fun cachesReadInMemoryUntilDeleted() = runBlocking {
        var decryptCalls = 0
        val delegate = AesGcmSessionCipher(secretKey)
        val countingCipher = object : SessionCipher {
            override fun encrypt(plaintext: ByteArray): ByteArray = delegate.encrypt(plaintext)
            override fun decrypt(payload: ByteArray): ByteArray {
                decryptCalls++
                return delegate.decrypt(payload)
            }
        }
        val writer = newStore()
        writer.save(session)

        val reader = AndroidCredentialStore(storageFile = storageFile, cipher = countingCipher)
        assertEquals(session, reader.read())
        assertEquals(session, reader.read())
        assertEquals(1, decryptCalls)

        reader.delete()
        assertNull(reader.read())
        assertEquals(1, decryptCalls)
    }
}
