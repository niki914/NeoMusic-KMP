package com.niki914.neomusic.search

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.SearchCandidates
import com.niki914.neomusic.data.model.SearchResultKind

internal typealias SearchCategory = SearchResultKind

internal fun SearchCategory.filter(candidates: SearchCandidates): SearchCandidates {
    val (resultKey, collectionKind) = when (this) {
        SearchCategory.BEST -> return candidates
        SearchCategory.ARTISTS -> "artists" to CollectionKind.ARTIST
        SearchCategory.ALBUMS -> "albums" to CollectionKind.ALBUM
        SearchCategory.PLAYLISTS -> "playlists" to CollectionKind.PLAYLIST
        SearchCategory.SONGS -> "songs" to null
    }
    return candidates.copy(
        keywords = emptyList(),
        songs = if (this == SearchCategory.SONGS) candidates.songs else emptyList(),
        collections = candidates.collections.filter { it.kind == collectionKind },
        order = listOf(resultKey),
    )
}
