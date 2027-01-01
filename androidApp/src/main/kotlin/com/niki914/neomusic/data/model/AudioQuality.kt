package com.niki914.neomusic.data.model

// WHY: NetEase server downgrades level values (hires yields lossless, dolby yields jyeffect), so playable tier comes from the response echo
enum class AudioQuality(
    val wire: String,
    val displayName: String,
    val alias: String,
    val bitrate: Int,
) {
    DOLBY("dolby", "杜比全景声", "Dolby Atmos", 2_999_000),
    VIVID("vivid", "臻音全景声", "Audio Vivid", 5_999_000),
    SKY("sky", "沉浸环绕声", "Surround Audio", 4_099_000),
    JY_MASTER("jymaster", "超清母带", "Master", 4_999_000),
    JY_EFFECT("jyeffect", "高清臻音", "Spatial Audio", 3_999_000),
    HIRES("hires", "高解析度无损", "Hi-Res", 1_999_000),
    LOSSLESS("lossless", "无损", "SQ", 999_000),
    EXHIGH("exhigh", "极高", "HQ", 320_000),
    HIGHER("higher", "较高", "", 192_000),
    STANDARD("standard", "标准", "", 128_000),
    ;

    val spec: String
        get() {
            val kbps = "约 ${bitrate / 1000} kbps"
            return if (alias.isEmpty()) kbps else "$alias · $kbps"
        }

    companion object {
        // WHY: DOLBY stays enum-only for recognising server responses; P0-SPEC section 3 excludes it from requestable tiers
        val supported: List<AudioQuality> = listOf(STANDARD, EXHIGH, LOSSLESS, HIRES)

        fun fromWire(value: String): AudioQuality? = entries.find { it.wire == value }
    }
}
