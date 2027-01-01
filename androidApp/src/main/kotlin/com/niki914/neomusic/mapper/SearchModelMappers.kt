package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.SearchCandidates
import com.niki914.neomusic.data.model.SearchResultKind
import com.niki914.neomusic.data.model.SearchResultsPage
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchResource
import com.niki914.neomusic.domain.model.SearchSuggestions

fun SearchResultKind.toDomainSearchKind(): SearchKind = when (this) {
    SearchResultKind.BEST -> SearchKind.COMBINED
    SearchResultKind.SONGS -> SearchKind.SONG
    SearchResultKind.ARTISTS -> SearchKind.ARTIST
    SearchResultKind.ALBUMS -> SearchKind.ALBUM
    SearchResultKind.PLAYLISTS -> SearchKind.PLAYLIST
}

fun SearchKind.toUiSearchResultKind(): SearchResultKind = when (this) {
    SearchKind.COMBINED -> SearchResultKind.BEST
    SearchKind.SONG -> SearchResultKind.SONGS
    SearchKind.ARTIST -> SearchResultKind.ARTISTS
    SearchKind.ALBUM -> SearchResultKind.ALBUMS
    SearchKind.PLAYLIST -> SearchResultKind.PLAYLISTS
}

fun SearchSuggestions.toCirroSearchCandidates(): SearchCandidates =
    resources.toCirroSearchCandidates(keywords)

fun SearchPage.toCirroSearchResultsPage(): SearchResultsPage = SearchResultsPage(
    candidates = groups.flatMap { it.items }.toCirroSearchCandidates(emptyList()),
    hasMore = hasMore,
)

private fun List<SearchResource>.toCirroSearchCandidates(keywords: List<String>): SearchCandidates {
    val songs = mutableListOf<Song>()
    val collections = mutableListOf<CollectionInfo>()
    val order = mutableListOf<String>()
    val itemOrder = mutableListOf<String>()
    val seenSongs = mutableSetOf<Long>()
    val seenCollections = mutableSetOf<Pair<CollectionKind, Long>>()

    for (resource in this) {
        val song = resource.toCirroSongOrNull()
        if (song != null) {
            if (!seenSongs.add(song.id)) continue
            songs.add(song)
            if ("songs" !in order) order.add("songs")
            itemOrder.add("song:${song.id}")
            continue
        }
        val info = resource.toCirroCollectionInfoOrNull() ?: continue
        if (!seenCollections.add(info.kind to info.id)) continue
        collections.add(info)
        val key = when (info.kind) {
            CollectionKind.ARTIST -> "artists"
            CollectionKind.ALBUM -> "albums"
            else -> "playlists"
        }
        if (key !in order) order.add(key)
        itemOrder.add("${info.kind}:${info.id}")
    }

    return SearchCandidates(
        keywords = keywords,
        songs = songs,
        collections = collections,
        order = order,
        itemOrder = itemOrder,
    )
}

private fun SearchResource.toCirroSongOrNull(): Song? {
    if (kind != SearchKind.SONG && track == null) return null
    track?.let { return it.toCirroSong() }
    if (resourceId <= 0L || title.isBlank()) return null
    return Song(
        id = resourceId,
        name = title,
        artists = subtitle.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty(),
        cover = artworkUrl.orEmpty(),
    )
}

private fun SearchResource.toCirroCollectionInfoOrNull(): CollectionInfo? {
    val kind = when (kind) {
        SearchKind.ARTIST -> CollectionKind.ARTIST
        SearchKind.ALBUM -> CollectionKind.ALBUM
        SearchKind.PLAYLIST -> CollectionKind.PLAYLIST
        else -> return null
    }
    if (resourceId <= 0L) return null
    return CollectionInfo(
        kind = kind,
        id = resourceId,
        title = title,
        author = if (kind == CollectionKind.ARTIST && subtitle.trim() == "艺人") "" else subtitle,
        cover = artworkUrl.orEmpty(),
    )
}
