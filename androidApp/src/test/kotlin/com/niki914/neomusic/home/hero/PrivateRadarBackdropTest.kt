package com.niki914.neomusic.home.hero

import org.junit.Assert.assertEquals
import org.junit.Test

class PrivateRadarBackdropTest {

    @Test
    fun decodeNormalizedRgbTreatsBytesAsUnsigned() {
        val decoded = HeartCornerWaveEngine.decodeNormalizedRgb(
            byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte()),
        )

        assertEquals(0.0, decoded[0], 1e-9)
        assertEquals(127.0 / 255.0, decoded[1], 1e-9)
        assertEquals(128.0 / 255.0, decoded[2], 1e-9)
        assertEquals(1.0, decoded[3], 1e-9)
    }
}
