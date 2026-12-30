package com.niki914.neomusic.protocol.crypto

import com.niki914.neomusic.domain.model.DomainError
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

actual object NeteaseCrypto {
    private const val AES_BLOCK_SIZE = 16
    private val secureRandom = SecureRandom()

    actual fun aes128EcbEncrypt(plaintext: ByteArray, key: ByteArray): ByteArray =
        aesCrypt(plaintext, key, iv = null, encrypt = true)

    actual fun aes128EcbDecrypt(ciphertext: ByteArray, key: ByteArray): ByteArray =
        aesCrypt(ciphertext, key, iv = null, encrypt = false)

    actual fun aes128CbcEncrypt(plaintext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        aesCrypt(plaintext, key, iv = iv, encrypt = true)

    actual fun aes128CbcDecrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        aesCrypt(ciphertext, key, iv = iv, encrypt = false)

    actual fun md5HexLower(data: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(data).toHexString(uppercase = false)

    actual fun randomBytes(count: Int): ByteArray {
        require(count >= 0) { "count must be non-negative" }
        if (count == 0) return ByteArray(0)
        return ByteArray(count).also(secureRandom::nextBytes)
    }

    private fun aesCrypt(data: ByteArray, key: ByteArray, iv: ByteArray?, encrypt: Boolean): ByteArray {
        if (key.size != AES_BLOCK_SIZE) {
            throw DomainError.RequestEncoding("Invalid AES key length: ${key.size}")
        }
        if (iv != null && iv.size != AES_BLOCK_SIZE) {
            throw DomainError.RequestEncoding("Invalid AES IV length: ${iv.size}")
        }
        if (!encrypt && (data.isEmpty() || data.size % AES_BLOCK_SIZE != 0)) {
            throw DomainError.InvalidResponse("Invalid AES ciphertext length: ${data.size}")
        }
        return try {
            val transformation = if (iv == null) "AES/ECB/PKCS5Padding" else "AES/CBC/PKCS5Padding"
            val cipher = Cipher.getInstance(transformation)
            val mode = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
            val keySpec = SecretKeySpec(key, "AES")
            if (iv == null) {
                cipher.init(mode, keySpec)
            } else {
                cipher.init(mode, keySpec, IvParameterSpec(iv))
            }
            cipher.doFinal(data)
        } catch (e: GeneralSecurityException) {
            if (encrypt) {
                throw DomainError.RequestEncoding("AES encryption failed", e)
            } else {
                throw DomainError.InvalidResponse("AES decryption failed", e)
            }
        }
    }
}
