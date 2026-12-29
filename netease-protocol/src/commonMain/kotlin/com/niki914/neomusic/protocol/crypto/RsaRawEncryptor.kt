package com.niki914.neomusic.protocol.crypto

import com.niki914.neomusic.domain.model.DomainError

object RsaRawEncryptor {
    private const val LIMBS = 32
    private const val MODULUS_HEX =
        "e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b72515" +
            "2b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ec" +
            "bda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d8" +
            "13cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    private val modulus: IntArray = fromBe(MODULUS_HEX.hexToByteArray())

    fun encryptSecret(secret: ByteArray): String {
        if (secret.size != 16) throw DomainError.RequestEncoding("WEAPI RSA secret must be 16 bytes, got ${secret.size}")
        val block = ByteArray(128)
        for (i in 0 until 16) block[112 + i] = secret[15 - i]
        return encryptBlock(block).toHexString(uppercase = false)
    }

    fun encryptBlock(block: ByteArray): ByteArray {
        if (block.size != 128) throw DomainError.RequestEncoding("RSA raw block must be 128 bytes, got ${block.size}")
        val raw = fromBe(block)
        val base = if (cmp(raw, modulus) >= 0) raw.copyOf().also { subInPlace(it, modulus) } else raw
        var acc = base
        repeat(16) { acc = modMul(acc, acc, modulus) }
        return toBe(modMul(acc, base, modulus))
    }

    private fun fromBe(b: ByteArray): IntArray = IntArray(LIMBS) { i ->
        val o = b.size - 4 * (i + 1)
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
    }

    private fun toBe(limbs: IntArray): ByteArray = ByteArray(128).also { b ->
        for (i in 0 until LIMBS) {
            val o = 128 - 4 * (i + 1); val w = limbs[i]
            b[o] = (w ushr 24).toByte(); b[o + 1] = (w ushr 16).toByte()
            b[o + 2] = (w ushr 8).toByte(); b[o + 3] = w.toByte()
        }
    }

    private fun modMul(a: IntArray, b: IntArray, m: IntArray): IntArray {
        val prod = IntArray(LIMBS * 2)
        for (i in 0 until LIMBS) {
            val ai = a[i].toLong() and 0xFFFFFFFFL
            if (ai == 0L) continue
            var carry = 0L
            for (j in 0 until LIMBS) {
                val sum = ai * (b[j].toLong() and 0xFFFFFFFFL) + (prod[i + j].toLong() and 0xFFFFFFFFL) + carry
                prod[i + j] = sum.toInt(); carry = sum ushr 32
            }
            var k = i + LIMBS
            while (carry != 0L && k < prod.size) {
                val sum = (prod[k].toLong() and 0xFFFFFFFFL) + carry
                prod[k] = sum.toInt(); carry = sum ushr 32; k++
            }
        }
        val rem = IntArray(LIMBS)
        for (bit in (LIMBS * 64 - 1) downTo 0) {
            var carry = 0
            for (i in rem.indices) { val v = rem[i]; rem[i] = (v shl 1) or carry; carry = v ushr 31 }
            rem[0] = rem[0] or ((prod[bit ushr 5] ushr (bit and 31)) and 1)
            if (carry != 0 || cmp(rem, m) >= 0) subInPlace(rem, m)
        }
        return rem
    }

    private fun cmp(a: IntArray, b: IntArray): Int {
        for (i in a.lastIndex downTo 0) {
            val av = a[i].toLong() and 0xFFFFFFFFL; val bv = b[i].toLong() and 0xFFFFFFFFL
            if (av != bv) return if (av < bv) -1 else 1
        }
        return 0
    }

    private fun subInPlace(a: IntArray, b: IntArray) {
        var borrow = 0L
        for (i in a.indices) {
            val diff = (a[i].toLong() and 0xFFFFFFFFL) - (b[i].toLong() and 0xFFFFFFFFL) - borrow
            a[i] = diff.toInt(); borrow = if (diff < 0L) 1L else 0L
        }
    }
}
