package com.niki914.neomusic.feature.infra

import kotlin.random.Random

interface UuidGenerator {
    fun nextUuid(): String
}

object RandomUuidGenerator : UuidGenerator {
    private const val HEX_DIGITS = "0123456789abcdef"

    override fun nextUuid(): String {
        val bytes = Random.nextBytes(16)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val chars = CharArray(36)
        var out = 0
        for (i in bytes.indices) {
            if (i == 4 || i == 6 || i == 8 || i == 10) {
                chars[out++] = '-'
            }
            val value = bytes[i].toInt() and 0xFF
            chars[out++] = HEX_DIGITS[value ushr 4]
            chars[out++] = HEX_DIGITS[value and 0x0F]
        }
        return chars.concatToString()
    }
}
