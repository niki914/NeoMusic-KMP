package com.niki914.neomusic.protocol.crypto

expect object NeteaseCrypto {
    fun aes128EcbEncrypt(plaintext: ByteArray, key: ByteArray): ByteArray
    fun aes128EcbDecrypt(ciphertext: ByteArray, key: ByteArray): ByteArray
    fun aes128CbcEncrypt(plaintext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray
    fun aes128CbcDecrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray
    fun md5HexLower(data: ByteArray): String
    fun randomBytes(count: Int): ByteArray
}

private const val LOWER_HEX = "0123456789abcdef"
private const val UPPER_HEX = "0123456789ABCDEF"

fun ByteArray.toHexString(uppercase: Boolean = false): String {
    val lut = if (uppercase) UPPER_HEX else LOWER_HEX
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        out[i * 2] = lut[v ushr 4]
        out[i * 2 + 1] = lut[v and 0x0F]
    }
    return out.concatToString()
}

fun String.hexToByteArray(): ByteArray {
    require(length % 2 == 0) { "Hex string must have even length" }
    return ByteArray(length / 2) { i ->
        val hi = hexDigitValue(this[i * 2])
        val lo = hexDigitValue(this[i * 2 + 1])
        ((hi shl 4) or lo).toByte()
    }
}

private fun hexDigitValue(ch: Char): Int = when (ch) {
    in '0'..'9' -> ch - '0'
    in 'a'..'f' -> ch - 'a' + 10
    in 'A'..'F' -> ch - 'A' + 10
    else -> throw IllegalArgumentException("Invalid hex digit: $ch")
}
