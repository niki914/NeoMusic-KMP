package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable

@Serializable
data class CollectionInfo(
    val kind: CollectionKind,
    val id: Long,
    val title: String = "",
    val author: String = "",
    val description: String = "",
    val cover: String = "",
    val updateTimeMs: Long = 0L,
    val trackCount: Int = 0,
    val playCount: Long = 0L,
    val subscribed: Boolean = false,
    val company: String = "",
    val albumType: String = "",
    val primaryArtistId: Long = 0L,
    val primaryArtistName: String = "",
    val artistNames: List<String> = emptyList(),
    val artistIds: List<Long> = emptyList(),
    val explicit: Boolean = false,
)

data class CollectionDetail(
    val info: CollectionInfo,
    val songs: List<Song>,
)

fun albumDisplayTitle(title: String, albumType: String?): String =
    if (title.isNotEmpty() && albumType.equals("Single", ignoreCase = true) &&
        !title.endsWith(" - Single", ignoreCase = true)
    ) "$title - Single" else title
