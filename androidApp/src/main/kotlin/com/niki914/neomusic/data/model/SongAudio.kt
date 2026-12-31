package com.niki914.neomusic.data.model

data class SongAudio(
    val url: String,
    val level: String,
    val type: String,
    val sizeBytes: Long,
    val expiresInSeconds: Long,
    val gainDb: Double? = null,
    val peak: Double? = null,
    val md5: String = "",
)
