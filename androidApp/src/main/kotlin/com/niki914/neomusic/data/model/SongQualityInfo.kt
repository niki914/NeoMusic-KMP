package com.niki914.neomusic.data.model

data class SongQualityInfo(
    val songId: Long,
    // WHY: vivid size fields exist without entitlement (stream returns code -110), so sizes guide display only
    val sizes: Map<AudioQuality, Long>,
) {
    fun supports(quality: AudioQuality): Boolean = quality in sizes

    val displayQualities: List<AudioQuality>
        get() = buildList {
            AudioQuality.supported.filter {
                it != AudioQuality.DOLBY && (sizes[it] ?: 0L) > 0L
            }.maxByOrNull { it.bitrate }?.let { add(it) }
            if ((sizes[AudioQuality.DOLBY] ?: 0L) > 0L) add(AudioQuality.DOLBY)
        }

    companion object {
        val Empty = SongQualityInfo(0L, emptyMap())
    }
}
