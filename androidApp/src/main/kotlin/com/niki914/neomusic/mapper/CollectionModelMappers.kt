package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.CollectionDetail
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.domain.model.Album as DomainAlbum
import com.niki914.neomusic.domain.model.AlbumDetail as DomainAlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail as DomainArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef as DomainArtistRef
import com.niki914.neomusic.domain.model.Playlist as DomainPlaylist
import com.niki914.neomusic.domain.model.PlaylistDetail as DomainPlaylistDetail

fun DomainPlaylistDetail.toCirroCollectionDetail(
    subscribed: Boolean,
    isChart: Boolean = false,
): CollectionDetail {
    val chart = isChart || playlist.isOfficialChart
    return CollectionDetail(
        info = CollectionInfo(
            kind = if (chart) CollectionKind.CHART else CollectionKind.PLAYLIST,
            id = playlist.id,
            title = playlist.title,
            author = playlist.creator,
            description = playlist.description.orEmpty(),
            cover = displayArtworkUrl(isChart = chart).orEmpty(),
            updateTimeMs = playlist.updateTimeMs ?: 0L,
            trackCount = playlist.trackCount,
            playCount = 0L,
            subscribed = subscribed || playlist.isSubscribed == true,
        ),
        songs = tracks.map { it.toCirroSong() },
    )
}

fun DomainAlbumDetail.toCirroCollectionDetail(subscribed: Boolean): CollectionDetail =
    CollectionDetail(
        info = album.toCirroCollectionInfo(subscribed = subscribed).copy(
            description = "",
            trackCount = album.trackCount.takeIf { it > 0 } ?: tracks.size,
        ),
        songs = tracks.map { it.toCirroSong() },
    )

fun DomainArtistDetail.toCirroCollectionDetail(subscribed: Boolean): CollectionDetail =
    CollectionDetail(
        info = artist.toCirroCollectionInfo(subscribed = subscribed).copy(
            description = biography,
            trackCount = tracks.size,
        ),
        songs = tracks.map { it.toCirroSong() },
    )

fun DomainAlbum.toCirroCollectionInfo(subscribed: Boolean = false): CollectionInfo {
    val primary = artists?.firstOrNull()
    return CollectionInfo(
        kind = CollectionKind.ALBUM,
        id = id,
        title = title,
        author = artist,
        cover = artworkUrl.orEmpty(),
        updateTimeMs = publishTimeMs ?: 0L,
        trackCount = trackCount,
        subscribed = subscribed,
        albumType = type,
        primaryArtistId = primary?.id ?: 0L,
        primaryArtistName = primary?.name ?: artist,
        artistNames = artists?.map { it.name }.orEmpty(),
        artistIds = artists?.map { it.id }.orEmpty(),
    )
}

fun DomainArtistRef.toCirroCollectionInfo(subscribed: Boolean = false): CollectionInfo =
    CollectionInfo(
        kind = CollectionKind.ARTIST,
        id = id,
        title = name,
        cover = artworkUrl.orEmpty(),
        subscribed = subscribed,
    )

fun DomainPlaylist.toCirroCollectionInfo(
    subscribed: Boolean = false,
    isChart: Boolean = false,
): CollectionInfo {
    val chart = isChart || isOfficialChart
    return CollectionInfo(
        kind = if (chart) CollectionKind.CHART else CollectionKind.PLAYLIST,
        id = id,
        title = title,
        author = creator,
        description = description.orEmpty(),
        cover = artworkUrl.orEmpty(),
        updateTimeMs = updateTimeMs ?: 0L,
        trackCount = trackCount,
        subscribed = subscribed || isSubscribed == true,
    )
}
