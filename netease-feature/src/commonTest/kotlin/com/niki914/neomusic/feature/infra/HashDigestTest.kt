package com.niki914.neomusic.feature.infra

import kotlin.test.Test
import kotlin.test.assertEquals

class HashDigestTest {

    @Test
    fun sha256MatchesFips180Vectors() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            HashDigest.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            HashDigest.sha256Hex("abc"),
        )
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            HashDigest.sha256Hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
    }

    @Test
    fun md5MatchesRfc1321Vectors() {
        assertEquals(
            "d41d8cd98f00b204e9800998ecf8427e",
            HashDigest.md5Hex(ByteArray(0)),
        )
        assertEquals(
            "900150983cd24fb0d6963f7d28e17f72",
            HashDigest.md5Hex("abc".encodeToByteArray()),
        )
        assertEquals(
            "d174ab98d277d9f5a5611c2c9f419d9f",
            HashDigest.md5Hex("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".encodeToByteArray()),
        )
    }

    @Test
    fun incrementalMd5MatchesSingleShotAcrossChunkBoundaries() {
        val payload = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".repeat(5).encodeToByteArray()
        val expected = HashDigest.md5Hex(payload)

        val incremental = HashDigest.IncrementalMd5()
        incremental.update(payload, offset = 0, length = 7)
        incremental.update(payload, offset = 7, length = 56)
        incremental.update(payload, offset = 63, length = 1)
        incremental.update(payload, offset = 64, length = 0)
        incremental.update(payload, offset = 64, length = 128)
        incremental.update(payload, offset = 192, length = payload.size - 192)

        assertEquals(expected, incremental.digestHex())
        assertEquals(expected, incremental.digestHex())
    }

    @Test
    fun incrementalMd5HandlesExactBlockAndPaddingBoundaries() {
        val bytes55 = ByteArray(55) { (it + 1).toByte() }
        val bytes56 = ByteArray(56) { (it + 1).toByte() }
        val bytes64 = ByteArray(64) { (it + 1).toByte() }

        for (sample in listOf(bytes55, bytes56, bytes64)) {
            val incremental = HashDigest.IncrementalMd5()
            incremental.update(sample, 0, 20)
            incremental.update(sample, 20, sample.size - 20)
            assertEquals(HashDigest.md5Hex(sample), incremental.digestHex())
        }
    }
}
