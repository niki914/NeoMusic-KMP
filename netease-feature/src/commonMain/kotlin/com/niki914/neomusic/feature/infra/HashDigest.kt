package com.niki914.neomusic.feature.infra

object HashDigest {
    private const val HEX_DIGITS = "0123456789abcdef"

    private val SHA256_K = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
        0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
        0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
        0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
        0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
        0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
        0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
        0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
        0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    private val MD5_SHIFTS = intArrayOf(
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    )

    private val MD5_K = intArrayOf(
        0xd76aa478.toInt(), 0xe8c7b756.toInt(), 0x242070db, 0xc1bdceee.toInt(),
        0xf57c0faf.toInt(), 0x4787c62a, 0xa8304613.toInt(), 0xfd469501.toInt(),
        0x698098d8, 0x8b44f7af.toInt(), 0xffff5bb1.toInt(), 0x895cd7be.toInt(),
        0x6b901122, 0xfd987193.toInt(), 0xa679438e.toInt(), 0x49b40821,
        0xf61e2562.toInt(), 0xc040b340.toInt(), 0x265e5a51, 0xe9b6c7aa.toInt(),
        0xd62f105d.toInt(), 0x02441453, 0xd8a1e681.toInt(), 0xe7d3fbc8.toInt(),
        0x21e1cde6, 0xc33707d6.toInt(), 0xf4d50d87.toInt(), 0x455a14ed,
        0xa9e3e905.toInt(), 0xfcefa3f8.toInt(), 0x676f02d9, 0x8d2a4c8a.toInt(),
        0xfffa3942.toInt(), 0x8771f681.toInt(), 0x6d9d6122, 0xfde5380c.toInt(),
        0xa4beea44.toInt(), 0x4bdecfa9, 0xf6bb4b60.toInt(), 0xbebfbc70.toInt(),
        0x289b7ec6, 0xeaa127fa.toInt(), 0xd4ef3085.toInt(), 0x04881d05,
        0xd9d4d039.toInt(), 0xe6db99e5.toInt(), 0x1fa27cf8, 0xc4ac5665.toInt(),
        0xf4292244.toInt(), 0x432aff97, 0xab9423a7.toInt(), 0xfc93a039.toInt(),
        0x655b59c3, 0x8f0ccc92.toInt(), 0xffeff47d.toInt(), 0x85845dd1.toInt(),
        0x6fa87e4f, 0xfe2ce6e0.toInt(), 0xa3014314.toInt(), 0x4e0811a1,
        0xf7537e82.toInt(), 0xbd3af235.toInt(), 0x2ad7d2bb, 0xeb86d391.toInt(),
    )

    fun sha256Hex(text: String): String = sha256Hex(text.encodeToByteArray())

    fun sha256Hex(bytes: ByteArray): String {
        val bitLength = bytes.size.toLong() * 8L
        val padLength = ((56 - ((bytes.size + 1) % 64)) + 64) % 64
        val padded = ByteArray(bytes.size + 1 + padLength + 8)
        bytes.copyInto(padded, 0, 0, bytes.size)
        padded[bytes.size] = 0x80.toByte()
        val lengthOffset = padded.size - 8
        for (i in 0 until 8) {
            padded[lengthOffset + i] = ((bitLength ushr (56 - i * 8)) and 0xFFL).toByte()
        }

        var h0 = 0x6a09e667
        var h1 = 0xbb67ae85.toInt()
        var h2 = 0x3c6ef372
        var h3 = 0xa54ff53a.toInt()
        var h4 = 0x510e527f
        var h5 = 0x9b05688c.toInt()
        var h6 = 0x1f83d9ab
        var h7 = 0x5be0cd19
        val w = IntArray(64)

        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                val base = offset + i * 4
                w[i] = ((padded[base].toInt() and 0xFF) shl 24) or
                    ((padded[base + 1].toInt() and 0xFF) shl 16) or
                    ((padded[base + 2].toInt() and 0xFF) shl 8) or
                    (padded[base + 3].toInt() and 0xFF)
            }
            for (i in 16 until 64) {
                val x = w[i - 15]
                val s0 = rotateRight(x, 7) xor rotateRight(x, 18) xor (x ushr 3)
                val y = w[i - 2]
                val s1 = rotateRight(y, 17) xor rotateRight(y, 19) xor (y ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }

            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            var f = h5
            var g = h6
            var h = h7

            for (i in 0 until 64) {
                val s1 = rotateRight(e, 6) xor rotateRight(e, 11) xor rotateRight(e, 25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = h + s1 + ch + SHA256_K[i] + w[i]
                val s0 = rotateRight(a, 2) xor rotateRight(a, 13) xor rotateRight(a, 22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj

                h = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }

            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            h5 += f
            h6 += g
            h7 += h
            offset += 64
        }

        val out = ByteArray(32)
        writeBigEndianInt(h0, out, 0)
        writeBigEndianInt(h1, out, 4)
        writeBigEndianInt(h2, out, 8)
        writeBigEndianInt(h3, out, 12)
        writeBigEndianInt(h4, out, 16)
        writeBigEndianInt(h5, out, 20)
        writeBigEndianInt(h6, out, 24)
        writeBigEndianInt(h7, out, 28)
        return toLowerHex(out)
    }

    fun md5Hex(bytes: ByteArray): String = IncrementalMd5().apply {
        update(bytes)
    }.digestHex()

    class IncrementalMd5 {
        private var a = 0x67452301
        private var b = 0xefcdab89.toInt()
        private var c = 0x98badcfe.toInt()
        private var d = 0x10325476
        private var totalBytes = 0L
        private val buffer = ByteArray(64)
        private var bufferLength = 0
        private val words = IntArray(16)

        fun update(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
            require(offset >= 0 && length >= 0 && offset + length <= bytes.size) {
                "Invalid byte range: offset=$offset length=$length size=${bytes.size}"
            }
            if (length == 0) return
            totalBytes += length.toLong()
            var pos = offset
            var remaining = length

            if (bufferLength > 0) {
                val toCopy = minOf(64 - bufferLength, remaining)
                bytes.copyInto(buffer, bufferLength, pos, pos + toCopy)
                bufferLength += toCopy
                pos += toCopy
                remaining -= toCopy
                if (bufferLength == 64) {
                    compress(buffer, 0, words)
                    bufferLength = 0
                }
            }

            while (remaining >= 64) {
                compress(bytes, pos, words)
                pos += 64
                remaining -= 64
            }

            if (remaining > 0) {
                bytes.copyInto(buffer, 0, pos, pos + remaining)
                bufferLength = remaining
            }
        }

        fun digestHex(): String {
            val savedA = a
            val savedB = b
            val savedC = c
            val savedD = d
            val savedWords = IntArray(16)
            val tail = ByteArray(if (bufferLength < 56) 64 else 128)
            buffer.copyInto(tail, 0, 0, bufferLength)
            tail[bufferLength] = 0x80.toByte()

            val bitLength = totalBytes * 8L
            val lengthOffset = tail.size - 8
            for (i in 0 until 8) {
                tail[lengthOffset + i] = ((bitLength ushr (i * 8)) and 0xFFL).toByte()
            }

            val finalState = intArrayOf(savedA, savedB, savedC, savedD)
            var offset = 0
            while (offset < tail.size) {
                compressInto(tail, offset, savedWords, finalState)
                offset += 64
            }

            val out = ByteArray(16)
            writeLittleEndianInt(finalState[0], out, 0)
            writeLittleEndianInt(finalState[1], out, 4)
            writeLittleEndianInt(finalState[2], out, 8)
            writeLittleEndianInt(finalState[3], out, 12)
            return toLowerHex(out)
        }

        private fun compress(block: ByteArray, offset: Int, scratch: IntArray) {
            val state = intArrayOf(a, b, c, d)
            compressInto(block, offset, scratch, state)
            a = state[0]
            b = state[1]
            c = state[2]
            d = state[3]
        }

        private fun compressInto(block: ByteArray, offset: Int, scratch: IntArray, state: IntArray) {
            for (i in 0 until 16) {
                val base = offset + i * 4
                scratch[i] = (block[base].toInt() and 0xFF) or
                    ((block[base + 1].toInt() and 0xFF) shl 8) or
                    ((block[base + 2].toInt() and 0xFF) shl 16) or
                    ((block[base + 3].toInt() and 0xFF) shl 24)
            }

            var aa = state[0]
            var bb = state[1]
            var cc = state[2]
            var dd = state[3]

            for (i in 0 until 64) {
                val f: Int
                val g: Int
                when {
                    i < 16 -> {
                        f = (bb and cc) or (bb.inv() and dd)
                        g = i
                    }
                    i < 32 -> {
                        f = (dd and bb) or (dd.inv() and cc)
                        g = (5 * i + 1) % 16
                    }
                    i < 48 -> {
                        f = bb xor cc xor dd
                        g = (3 * i + 5) % 16
                    }
                    else -> {
                        f = cc xor (bb or dd.inv())
                        g = (7 * i) % 16
                    }
                }
                val temp = dd
                dd = cc
                cc = bb
                val sum = aa + f + MD5_K[i] + scratch[g]
                bb += rotateLeft(sum, MD5_SHIFTS[i])
                aa = temp
            }

            state[0] += aa
            state[1] += bb
            state[2] += cc
            state[3] += dd
        }
    }

    private fun rotateRight(value: Int, bits: Int): Int =
        (value ushr bits) or (value shl (32 - bits))

    private fun rotateLeft(value: Int, bits: Int): Int =
        (value shl bits) or (value ushr (32 - bits))

    private fun writeBigEndianInt(value: Int, target: ByteArray, offset: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun writeLittleEndianInt(value: Int, target: ByteArray, offset: Int) {
        target[offset] = value.toByte()
        target[offset + 1] = (value ushr 8).toByte()
        target[offset + 2] = (value ushr 16).toByte()
        target[offset + 3] = (value ushr 24).toByte()
    }

    private fun toLowerHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val value = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX_DIGITS[value ushr 4]
            chars[i * 2 + 1] = HEX_DIGITS[value and 0x0F]
        }
        return chars.concatToString()
    }
}
