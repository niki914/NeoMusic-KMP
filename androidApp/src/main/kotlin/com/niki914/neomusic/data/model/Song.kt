package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable

@Serializable
data class Song(
    // WHY: NetEase song ids exceed Int range (e.g. 3402673449), so Long prevents silent truncation to another track
    val id: Long,
    val name: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    val cover: String = "",
    val durationMs: Long = 0,
    val fee: Int = 0,
    val albumId: Long = 0L,
    val artistIds: List<Long> = emptyList(),

    // WHY: playable follows privileges (st < 0 or pl == 0); durationMs 0 still plays for licensed tracks
    val playable: Boolean = true,
    val explicit: Boolean = false,
    val albumExplicit: Boolean = false,
) {
    val artistText: String get() = artists.joinToString(" & ")
}
