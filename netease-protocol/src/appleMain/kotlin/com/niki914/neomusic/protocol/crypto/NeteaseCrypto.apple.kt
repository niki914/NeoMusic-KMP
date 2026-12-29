package com.niki914.neomusic.protocol.crypto

import com.niki914.neomusic.domain.model.DomainError
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CC_MD5
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault
import platform.posix.size_tVar

@OptIn(ExperimentalForeignApi::class)
actual object NeteaseCrypto {
    private const val AES_BLOCK_SIZE = 16
    private const val MD5_DIGEST_LENGTH = 16

    actual fun aes128EcbEncrypt(plaintext: ByteArray, key: ByteArray): ByteArray =
        aesCrypt(plaintext, key, iv = null, encrypt = true)

    actual fun aes128EcbDecrypt(ciphertext: ByteArray, key: ByteArray): ByteArray =
        aesCrypt(ciphertext, key, iv = null, encrypt = false)

    actual fun aes128CbcEncrypt(plaintext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        aesCrypt(plaintext, key, iv = iv, encrypt = true)

    actual fun aes128CbcDecrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        aesCrypt(ciphertext, key, iv = iv, encrypt = false)

    @Suppress("DEPRECATION")
    actual fun md5HexLower(data: ByteArray): String {
        val digest = ByteArray(MD5_DIGEST_LENGTH)
        digest.usePinned { digestPinned ->
            val outPtr = digestPinned.addressOf(0).reinterpret<UByteVar>()
            if (data.isEmpty()) {
                CC_MD5(null, 0u, outPtr)
            } else {
                data.usePinned { dataPinned ->
                    CC_MD5(dataPinned.addressOf(0), data.size.toUInt(), outPtr)
                }
            }
        }
        return digest.toHexString(uppercase = false)
    }

    actual fun randomBytes(count: Int): ByteArray {
        require(count >= 0) { "count must be non-negative" }
        if (count == 0) return ByteArray(0)
        val out = ByteArray(count)
        val status = out.usePinned { pinned ->
            SecRandomCopyBytes(kSecRandomDefault, count.convert(), pinned.addressOf(0))
        }
        if (status != errSecSuccess) {
            throw DomainError.RequestEncoding("SecRandomCopyBytes failed: $status")
        }
        return out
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
        val operation = (if (encrypt) kCCEncrypt else kCCDecrypt).toUInt()
        val options = kCCOptionPKCS7Padding.toUInt() or (if (iv == null) kCCOptionECBMode.toUInt() else 0u)
        val output = ByteArray(data.size + AES_BLOCK_SIZE)
        var moved = 0
        val status = memScoped {
            val outLength = alloc<size_tVar>()
            output.usePinned { outPinned ->
                key.usePinned { keyPinned ->
                    val run = { ivPtr: CPointer<*>? ->
                        if (data.isEmpty()) {
                            CCCrypt(operation, kCCAlgorithmAES.toUInt(), options, keyPinned.addressOf(0), key.size.convert(),
                                ivPtr, null, 0.convert(), outPinned.addressOf(0), output.size.convert(), outLength.ptr)
                        } else {
                            data.usePinned { dataPinned ->
                                CCCrypt(operation, kCCAlgorithmAES.toUInt(), options, keyPinned.addressOf(0), key.size.convert(),
                                    ivPtr, dataPinned.addressOf(0), data.size.convert(), outPinned.addressOf(0), output.size.convert(), outLength.ptr)
                            }
                        }
                    }
                    val result = if (iv == null) run(null) else iv.usePinned { run(it.addressOf(0)) }
                    moved = outLength.value.toInt()
                    result
                }
            }
        }
        if (status != kCCSuccess) {
            throw if (encrypt) {
                DomainError.RequestEncoding("AES encryption failed: $status")
            } else {
                DomainError.InvalidResponse("AES decryption failed: $status")
            }
        }
        return if (moved == output.size) output else output.copyOf(moved)
    }
}
