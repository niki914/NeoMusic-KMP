package com.niki914.neomusic.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.niki914.neomusic.domain.gateway.CredentialStore
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SessionCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(payload: ByteArray): ByteArray
}

class AndroidKeystoreSessionCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : SessionCipher {
    override fun encrypt(plaintext: ByteArray): ByteArray =
        encryptWithProviderIv(getOrCreateKey(), plaintext)

    override fun decrypt(payload: ByteArray): ByteArray =
        decryptWithKey(getOrCreateKey(), payload)

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            .apply { init(spec) }
            .generateKey()
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "com.niki914.neomusic.session.v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_SIZE_BITS = 256
    }
}

internal class AesGcmSessionCipher(
    private val secretKey: SecretKey,
) : SessionCipher {
    override fun encrypt(plaintext: ByteArray): ByteArray =
        encryptWithKey(secretKey, plaintext)

    override fun decrypt(payload: ByteArray): ByteArray =
        decryptWithKey(secretKey, payload)
}

internal class ProviderIvAesGcmSessionCipher(
    private val secretKey: SecretKey,
) : SessionCipher {
    override fun encrypt(plaintext: ByteArray): ByteArray =
        encryptWithProviderIv(secretKey, plaintext)

    override fun decrypt(payload: ByteArray): ByteArray =
        decryptWithKey(secretKey, payload)
}

private const val WIRE_VERSION: Byte = 0x01
private const val IV_SIZE_BYTES = 12
private const val TAG_SIZE_BITS = 128
private const val MIN_PAYLOAD_SIZE = 1 + IV_SIZE_BYTES + TAG_SIZE_BITS / 8
private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
private const val STORE_FAILURE_STATUS = -1

private val secureRandom = SecureRandom()

private fun encryptWithKey(key: SecretKey, plaintext: ByteArray): ByteArray {
    val iv = ByteArray(IV_SIZE_BYTES).also { secureRandom.nextBytes(it) }
    val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
    val ciphertext = cipher.doFinal(plaintext)
    return payloadOf(iv, ciphertext)
}

private fun encryptWithProviderIv(key: SecretKey, plaintext: ByteArray): ByteArray {
    val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    require(iv.size == IV_SIZE_BYTES) { "Provider IV size ${iv.size}, expected $IV_SIZE_BYTES" }
    val ciphertext = cipher.doFinal(plaintext)
    return payloadOf(iv, ciphertext)
}

private fun payloadOf(iv: ByteArray, ciphertext: ByteArray): ByteArray =
    ByteArray(1 + IV_SIZE_BYTES + ciphertext.size).also { payload ->
        payload[0] = WIRE_VERSION
        iv.copyInto(payload, destinationOffset = 1)
        ciphertext.copyInto(payload, destinationOffset = 1 + IV_SIZE_BYTES)
    }

private fun decryptWithKey(key: SecretKey, payload: ByteArray): ByteArray {
    if (payload.size < MIN_PAYLOAD_SIZE) {
        throw AEADBadTagException("Truncated session payload: ${payload.size} bytes")
    }
    if (payload[0] != WIRE_VERSION) {
        throw AEADBadTagException("Unsupported session payload version: ${payload[0]}")
    }
    val iv = payload.copyOfRange(1, 1 + IV_SIZE_BYTES)
    val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
    return cipher.doFinal(payload, 1 + IV_SIZE_BYTES, payload.size - 1 - IV_SIZE_BYTES)
}

class AndroidCredentialStore(
    private val storageFile: File,
    private val cipher: SessionCipher = AndroidKeystoreSessionCipher(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CredentialStore {
    private val mutex = Mutex()

    @Volatile
    private var cachedLoaded: Boolean = false

    @Volatile
    private var cachedSession: SavedSession? = null

    @Serializable
    private data class SavedSessionDto(
        val userId: Long,
        val nickname: String,
        val avatarUrl: String? = null,
        val token: String,
        val csrfToken: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(): SavedSession? {
        if (cachedLoaded) return cachedSession
        return mutex.withLock {
            if (cachedLoaded) return@withLock cachedSession
            val loaded = withContext(ioDispatcher) {
                if (!storageFile.exists()) return@withContext null
                val payload = try {
                    storageFile.readBytes()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw DomainError.CredentialStoreFailure(
                        STORE_FAILURE_STATUS,
                        "Failed to read saved session: ${error.message}",
                    )
                }
                val plaintext = try {
                    cipher.decrypt(payload)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: AEADBadTagException) {
                    throw DomainError.InvalidSavedSession
                } catch (error: Exception) {
                    throw DomainError.CredentialStoreFailure(
                        STORE_FAILURE_STATUS,
                        "Failed to decrypt saved session: ${error.message}",
                    )
                }
                val dto = try {
                    json.decodeFromString<SavedSessionDto>(plaintext.decodeToString())
                } catch (error: CancellationException) {
                    throw error
                } catch (_: SerializationException) {
                    throw DomainError.InvalidSavedSession
                } catch (_: IllegalArgumentException) {
                    throw DomainError.InvalidSavedSession
                }
                if (dto.userId <= 0L) throw DomainError.InvalidSavedSession
                val credential = try {
                    AuthCredential(dto.token, dto.csrfToken)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: DomainError) {
                    throw DomainError.InvalidSavedSession
                }
                SavedSession(
                    profile = UserProfile(
                        userId = dto.userId,
                        nickname = dto.nickname,
                        avatarUrl = dto.avatarUrl,
                    ),
                    credential = credential,
                )
            }
            cachedSession = loaded
            cachedLoaded = true
            loaded
        }
    }

    override suspend fun save(session: SavedSession) {
        mutex.withLock {
            withContext(ioDispatcher) {
                val dto = SavedSessionDto(
                    userId = session.profile.userId,
                    nickname = session.profile.nickname,
                    avatarUrl = session.profile.avatarUrl,
                    token = session.credential.token,
                    csrfToken = session.credential.csrfToken,
                )
                val payload = try {
                    cipher.encrypt(json.encodeToString(dto).encodeToByteArray())
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw DomainError.CredentialStoreFailure(
                        STORE_FAILURE_STATUS,
                        "Failed to encrypt saved session: ${error.message}",
                    )
                }
                try {
                    writeAtomically(payload)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw DomainError.CredentialStoreFailure(
                        STORE_FAILURE_STATUS,
                        "Failed to write saved session: ${error.message}",
                    )
                }
            }
            cachedSession = session
            cachedLoaded = true
        }
    }

    override suspend fun delete() {
        mutex.withLock {
            withContext(ioDispatcher) {
                try {
                    storageFile.delete()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw DomainError.CredentialStoreFailure(
                        STORE_FAILURE_STATUS,
                        "Failed to delete saved session: ${error.message}",
                    )
                }
                if (storageFile.exists()) {
                    throw DomainError.CredentialStoreFailure(
                        STORE_FAILURE_STATUS,
                        "Failed to delete stored session",
                    )
                }
            }
            cachedSession = null
            cachedLoaded = true
        }
    }

    private fun writeAtomically(payload: ByteArray) {
        val parent = storageFile.parentFile ?: File(".")
        parent.mkdirs()
        // WHY: Rename requires the temp file in the target directory; UUID suffix avoids concurrent collisions.
        val temp = File(parent, ".${storageFile.name}.tmp-${UUID.randomUUID()}")
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(payload)
                stream.fd.sync()
            }
            try {
                Files.move(
                    temp.toPath(),
                    storageFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    companion object {
        fun create(
            context: Context,
            fileName: String = "session.enc",
        ): AndroidCredentialStore = AndroidCredentialStore(
            storageFile = File(File(context.applicationContext.filesDir, "NeoMusic"), fileName),
        )
    }
}
