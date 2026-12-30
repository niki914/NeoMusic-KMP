package com.niki914.neomusic.feature.persistence.dto

import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.domain.model.Track
import kotlinx.serialization.Serializable

@Serializable
internal data class ArtistRefDto(
    val id: Long,
    val name: String,
    val artworkUrl: String? = null,
) {
    fun toDomain(): ArtistRef = ArtistRef(
        id = id,
        name = name,
        artworkUrl = artworkUrl,
    )
}

internal fun ArtistRef.toDto(): ArtistRefDto = ArtistRefDto(
    id = id,
    name = name,
    artworkUrl = artworkUrl,
)

@Serializable
internal data class TrackDto(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String? = null,
    val durationSeconds: Double,
    val unavailable: Boolean = false,
    val artists: List<ArtistRefDto>? = null,
    val albumId: Long? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
) {
    fun toDomain(): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = artworkUrl,
        durationSeconds = durationSeconds,
        unavailable = unavailable,
        artists = artists?.map { it.toDomain() },
        albumId = albumId,
        trackNumber = trackNumber,
        discNumber = discNumber,
    )
}

internal fun Track.toDto(): TrackDto = TrackDto(
    id = id,
    title = title,
    artist = artist,
    album = album,
    artworkUrl = artworkUrl,
    durationSeconds = durationSeconds,
    unavailable = unavailable,
    artists = artists?.map { it.toDto() },
    albumId = albumId,
    trackNumber = trackNumber,
    discNumber = discNumber,
)

@Serializable
internal data class PlaylistDto(
    val id: Long,
    val title: String,
    val creator: String,
    val creatorId: Long,
    val artworkUrl: String? = null,
    val trackCount: Int,
    val isFavorites: Boolean,
    val isSubscribed: Boolean? = null,
    val createTimeMs: Long? = null,
    val updateTimeMs: Long? = null,
    val description: String? = null,
    val updateFrequency: String? = null,
    val privacy: Int? = null,
    val specialType: Int? = null,
    val coverId: Long? = null,
) {
    fun toDomain(): Playlist = Playlist(
        id = id,
        title = title,
        creator = creator,
        creatorId = creatorId,
        artworkUrl = artworkUrl,
        trackCount = trackCount,
        isFavorites = isFavorites,
        isSubscribed = isSubscribed,
        createTimeMs = createTimeMs,
        updateTimeMs = updateTimeMs,
        description = description,
        updateFrequency = updateFrequency,
        privacy = privacy,
        specialType = specialType,
        coverId = coverId,
    )
}

internal fun Playlist.toDto(): PlaylistDto = PlaylistDto(
    id = id,
    title = title,
    creator = creator,
    creatorId = creatorId,
    artworkUrl = artworkUrl,
    trackCount = trackCount,
    isFavorites = isFavorites,
    isSubscribed = isSubscribed,
    createTimeMs = createTimeMs,
    updateTimeMs = updateTimeMs,
    description = description,
    updateFrequency = updateFrequency,
    privacy = privacy,
    specialType = specialType,
    coverId = coverId,
)

@Serializable
internal data class PlaylistDetailDto(
    val playlist: PlaylistDto,
    val tracks: List<TrackDto>,
    val addedTimesMs: Map<Long, Long> = emptyMap(),
    val trackIds: List<Long>? = null,
    val loadedTrackCount: Int? = null,
) {
    fun toDomain(): PlaylistDetail = PlaylistDetail(
        playlist = playlist.toDomain(),
        tracks = tracks.map { it.toDomain() },
        addedTimesMs = addedTimesMs,
        trackIds = trackIds,
        loadedTrackCount = loadedTrackCount,
    )
}

internal fun PlaylistDetail.toDto(): PlaylistDetailDto = PlaylistDetailDto(
    playlist = playlist.toDto(),
    tracks = tracks.map { it.toDto() },
    addedTimesMs = addedTimesMs,
    trackIds = trackIds,
    loadedTrackCount = loadedTrackCount,
)

@Serializable
internal data class AlbumDto(
    val id: Long,
    val title: String,
    val artist: String,
    val artworkUrl: String? = null,
    val publishTimeMs: Long? = null,
    val type: String = "",
    val trackCount: Int = 0,
    val artists: List<ArtistRefDto>? = null,
    val releaseYear: Int? = null,
) {
    fun toDomain(): Album = Album(
        id = id,
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
        publishTimeMs = publishTimeMs,
        type = type,
        trackCount = trackCount,
        artists = artists?.map { it.toDomain() },
        releaseYear = releaseYear,
    )
}

internal fun Album.toDto(): AlbumDto = AlbumDto(
    id = id,
    title = title,
    artist = artist,
    artworkUrl = artworkUrl,
    publishTimeMs = publishTimeMs,
    type = type,
    trackCount = trackCount,
    artists = artists?.map { it.toDto() },
    releaseYear = releaseYear,
)

@Serializable
internal data class ArtistDetailDto(
    val artist: ArtistRefDto,
    val biography: String,
    val tracks: List<TrackDto>,
) {
    fun toDomain(): ArtistDetail = ArtistDetail(
        artist = artist.toDomain(),
        biography = biography,
        tracks = tracks.map { it.toDomain() },
    )
}

internal fun ArtistDetail.toDto(): ArtistDetailDto = ArtistDetailDto(
    artist = artist.toDto(),
    biography = biography,
    tracks = tracks.map { it.toDto() },
)

@Serializable
internal data class AlbumDetailDto(
    val album: AlbumDto,
    val tracks: List<TrackDto>,
) {
    fun toDomain(): AlbumDetail = AlbumDetail(
        album = album.toDomain(),
        tracks = tracks.map { it.toDomain() },
    )
}

internal fun AlbumDetail.toDto(): AlbumDetailDto = AlbumDetailDto(
    album = album.toDto(),
    tracks = tracks.map { it.toDto() },
)

@Serializable
internal data class RawLyricsDto(
    val original: String,
    val translation: String,
    val timingChecked: Boolean? = null,
    val timingVersion: Int? = null,
) {
    fun toDomain(): RawLyrics = RawLyrics(
        original = original,
        translation = translation,
        timingChecked = timingChecked,
        timingVersion = timingVersion,
    )
}

internal fun RawLyrics.toDto(): RawLyricsDto = RawLyricsDto(
    original = original,
    translation = translation,
    timingChecked = timingChecked,
    timingVersion = timingVersion,
)
