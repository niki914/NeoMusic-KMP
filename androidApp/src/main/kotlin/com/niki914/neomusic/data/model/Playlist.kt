package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable

@Serializable
data class Playlist(
    val id: Long,
    val name: String = "",
    val cover: String = "",
    val playCount: Long = 0L,
    val trackCount: Int = 0,
    val creator: String = "",
    val isChart: Boolean = false,
)
