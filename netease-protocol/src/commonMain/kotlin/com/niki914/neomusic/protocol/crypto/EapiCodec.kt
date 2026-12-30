package com.niki914.neomusic.protocol.crypto

import com.niki914.neomusic.domain.model.DomainError
import kotlinx.serialization.json.JsonObject

object EapiCodec {
    private val EAPI_KEY = "e82ckenh8dichen8".encodeToByteArray()
    const val DELIMITER = "-36cd479b6b5-"

    fun encodePayload(apiPath: String, payload: JsonObject): String {
        if (!apiPath.startsWith("/api/") || apiPath.length <= 5) {
            throw DomainError.RequestEncoding("Invalid EAPI path: $apiPath")
        }
        val json = SortedJson.encodeToString(payload)
        val digest = NeteaseCrypto.md5HexLower("nobody${apiPath}use${json}md5forencrypt".encodeToByteArray())
        val framed = "${apiPath}${DELIMITER}${json}${DELIMITER}${digest}"
        val encrypted = NeteaseCrypto.aes128EcbEncrypt(framed.encodeToByteArray(), EAPI_KEY)
        return "params=${encrypted.toHexString(uppercase = true)}"
    }

    fun decryptPayload(hexCiphertext: String): String {
        val bytes = try {
            hexCiphertext.hexToByteArray()
        } catch (e: IllegalArgumentException) {
            throw DomainError.InvalidResponse("Invalid EAPI hex ciphertext", e)
        }
        return NeteaseCrypto.aes128EcbDecrypt(bytes, EAPI_KEY).decodeToString()
    }

    fun decryptRecommendResponse(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) return bytes
        val firstNonWhitespace = bytes.firstOrNull {
            it != 0x20.toByte() && it != 0x09.toByte() && it != 0x0A.toByte() && it != 0x0D.toByte()
        }
        if (firstNonWhitespace == '{'.code.toByte() || firstNonWhitespace == '['.code.toByte()) {
            return bytes
        }
        return try {
            NeteaseCrypto.aes128EcbDecrypt(bytes, EAPI_KEY)
        } catch (_: DomainError) {
            bytes
        }
    }
}
