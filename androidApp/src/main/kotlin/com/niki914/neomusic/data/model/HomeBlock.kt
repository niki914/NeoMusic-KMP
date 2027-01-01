package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable

@Serializable
data class HomeBlock(
    val code: String = "",
    val title: String = "",
    val showType: String = "",
    val playlists: List<Playlist> = emptyList(),
    val collections: List<CollectionInfo> = emptyList(),
    val columns: List<List<Song>> = emptyList(),
) {
    val songs: List<Song> get() = columns.flatten()
}
