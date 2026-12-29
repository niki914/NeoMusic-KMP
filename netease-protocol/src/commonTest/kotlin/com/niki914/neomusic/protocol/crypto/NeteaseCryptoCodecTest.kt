package com.niki914.neomusic.protocol.crypto

import com.niki914.neomusic.domain.model.DomainError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NeteaseCryptoCodecTest {
    @Test
    fun aesRoundTripsEcbAndCbcAndRejectsInvalidInputs() {
        val key = "0123456789abcdef".encodeToByteArray()
        val iv = "0102030405060708".encodeToByteArray()
        val plain = "Netease shared AES fixture".encodeToByteArray()

        val ecb = NeteaseCrypto.aes128EcbEncrypt(plain, key)
        assertContentEquals(plain, NeteaseCrypto.aes128EcbDecrypt(ecb, key))
        assertFailsWith<DomainError.InvalidResponse> { NeteaseCrypto.aes128EcbDecrypt(byteArrayOf(0), key) }
        assertFailsWith<DomainError.InvalidResponse> { NeteaseCrypto.aes128EcbDecrypt(ByteArray(0), key) }

        val cbc = NeteaseCrypto.aes128CbcEncrypt(plain, key, iv)
        assertContentEquals(plain, NeteaseCrypto.aes128CbcDecrypt(cbc, key, iv))
        assertFailsWith<DomainError.InvalidResponse> { NeteaseCrypto.aes128CbcDecrypt(byteArrayOf(0), key, iv) }
        assertFailsWith<DomainError.RequestEncoding> { NeteaseCrypto.aes128EcbEncrypt(plain, byteArrayOf(1, 2)) }
        assertFailsWith<DomainError.RequestEncoding> { NeteaseCrypto.aes128CbcEncrypt(plain, key, byteArrayOf(1)) }
    }

    @Test
    fun md5AndRsaMatchKnownVectors() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", NeteaseCrypto.md5HexLower("abc".encodeToByteArray()))
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", NeteaseCrypto.md5HexLower(ByteArray(0)))

        val expectedRsa =
            "35701388baf89fed412e11269b9c76625d095ecaf17f03fa018abe19ea2d38b9" +
                "49debf242ee39a71ca1f6cda71b1b86a45aa909ee27f7e78e267d34e732f0de9" +
                "48206c3340a788d0003372183e2f753c1f78b66ac23d134ac1fc9b993156520e" +
                "a826b8aa89a962d4491b4b8d7e08738e1da9b07aa39bf4a7ef0b1c210728cd52"
        val actualRsa = RsaRawEncryptor.encryptSecret("0123456789abcdef".encodeToByteArray())
        assertEquals(256, actualRsa.length)
        assertEquals(expectedRsa, actualRsa)
    }

    @Test
    fun eapiFramesSortedJsonWithMd5UppercaseHexAndDecryptsRecommend() {
        val payload = buildJsonObject {
            put("e_r", false)
            put("header", buildJsonObject {
                put("os", "pc")
                put("MUSIC_U", "fixture-token")
            })
        }
        val body = EapiCodec.encodePayload("/api/w/nuser/account/get", payload)
        assertTrue(body.startsWith("params="))
        assertFalse(body.contains("fixture-token"))
        val hex = body.removePrefix("params=")
        assertEquals(hex.uppercase(), hex)

        val parts = EapiCodec.decryptPayload(hex).split(EapiCodec.DELIMITER)
        assertEquals(3, parts.size)
        assertEquals("/api/w/nuser/account/get", parts[0])
        assertEquals("""{"e_r":false,"header":{"MUSIC_U":"fixture-token","os":"pc"}}""", parts[1])
        val expectedDigest = NeteaseCrypto.md5HexLower("nobody${parts[0]}use${parts[1]}md5forencrypt".encodeToByteArray())
        assertEquals(expectedDigest, parts[2])
        assertFailsWith<DomainError.RequestEncoding> { EapiCodec.encodePayload("/bad", payload) }

        val plainJson = " \n{\"code\":200}".encodeToByteArray()
        assertContentEquals(plainJson, EapiCodec.decryptRecommendResponse(plainJson))
        val encrypted = NeteaseCrypto.aes128EcbEncrypt("""{"code":200}""".encodeToByteArray(), "e82ckenh8dichen8".encodeToByteArray())
        assertEquals("""{"code":200}""", EapiCodec.decryptRecommendResponse(encrypted).decodeToString())
        val invalid = byteArrayOf(1, 2, 3)
        assertContentEquals(invalid, EapiCodec.decryptRecommendResponse(invalid))
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun weapiDoubleEncryptsWithPercentEncodingAndRsaSecret() {
        val secret = "0123456789abcdef"
        val payload = buildJsonObject {
            put("z", 1)
            put("csrf_token", "fixture-csrf")
        }
        val body = WeapiCodec.encodePayload(payload, secret)
        assertTrue(body.startsWith("params=") && body.contains("&encSecKey="))
        val encodedParams = body.substringAfter("params=").substringBefore("&encSecKey=")
        val encSecKey = body.substringAfter("&encSecKey=")
        assertEquals(RsaRawEncryptor.encryptSecret(secret.encodeToByteArray()), encSecKey)
        assertFalse(encodedParams.any { it == '+' || it == '/' || it == '=' })

        val paramsB64 = percentDecode(encodedParams)
        val iv = "0102030405060708".encodeToByteArray()
        val firstB64 = NeteaseCrypto.aes128CbcDecrypt(Base64.decode(paramsB64), secret.encodeToByteArray(), iv).decodeToString()
        val plainJson = NeteaseCrypto.aes128CbcDecrypt(Base64.decode(firstB64), "0CoJUm6Qyw8W8jud".encodeToByteArray(), iv).decodeToString()
        assertEquals("""{"csrf_token":"fixture-csrf","z":1}""", plainJson)
        assertEquals("fixture-csrf", Json.parseToJsonElement(plainJson).jsonObject["csrf_token"]?.jsonPrimitive?.content)
        val generated = WeapiCodec.generateSecret()
        assertEquals(16, generated.length)
        assertTrue(generated.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' })
    }

    private fun percentDecode(input: String): String = buildString {
        var i = 0
        while (i < input.length) {
            if (input[i] == '%' && i + 2 < input.length) {
                append(input.substring(i + 1, i + 3).toInt(16).toChar())
                i += 3
            } else {
                append(input[i++])
            }
        }
    }
}
