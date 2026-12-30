package com.niki914.neomusic.protocol.crypto

import com.niki914.neomusic.domain.model.DomainError
import kotlinx.serialization.json.JsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

object WeapiCodec {
    private val FIRST_KEY = "0CoJUm6Qyw8W8jud".encodeToByteArray()
    private val IV = "0102030405060708".encodeToByteArray()
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private const val UPPER_HEX = "0123456789ABCDEF"

    fun generateSecret(): String {
        val out = CharArray(16)
        var i = 0
        while (i < 16) {
            val buf = NeteaseCrypto.randomBytes(16 - i)
            for (b in buf) {
                val v = b.toInt() and 0xFF
                if (v < 248 && i < 16) {
                    out[i++] = ALPHABET[v % 62]
                }
            }
        }
        return out.concatToString()
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun encodePayload(payload: JsonObject, secret: String = generateSecret()): String {
        val secretBytes = secret.encodeToByteArray()
        if (secretBytes.size != 16) {
            throw DomainError.RequestEncoding("WEAPI secret must be 16 bytes, got ${secretBytes.size}")
        }
        val jsonBytes = SortedJson.encodeToString(payload).encodeToByteArray()
        val first = Base64.encode(NeteaseCrypto.aes128CbcEncrypt(jsonBytes, FIRST_KEY, IV)).encodeToByteArray()
        val params = Base64.encode(NeteaseCrypto.aes128CbcEncrypt(first, secretBytes, IV))
        val encodedParams = percentEncodeUnreserved(params)
        val encSecKey = RsaRawEncryptor.encryptSecret(secretBytes)
        return "params=$encodedParams&encSecKey=$encSecKey"
    }

    internal fun percentEncodeUnreserved(input: String): String {
        val bytes = input.encodeToByteArray()
        val out = StringBuilder(bytes.size)
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (isUnreserved(c)) {
                out.append(c.toChar())
            } else {
                out.append('%')
                out.append(UPPER_HEX[c ushr 4])
                out.append(UPPER_HEX[c and 0x0F])
            }
        }
        return out.toString()
    }

    private fun isUnreserved(c: Int): Boolean =
        c in 'A'.code..'Z'.code ||
            c in 'a'.code..'z'.code ||
            c in '0'.code..'9'.code ||
            c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
}
