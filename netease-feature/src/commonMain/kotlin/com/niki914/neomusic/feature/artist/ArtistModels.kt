package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.SavedSession

enum class ArtistDetailPart(val keyPrefix: String) {
    PROFILE("artist"),
    BIOGRAPHY("biography"),
    RELEASES("releases"),
    SIMILAR("similar");

    fun key(id: Long): String = "$keyPrefix:$id"
}

data class PortraitMetadata(
    val url: String?,
    val checkedAtMs: Long,
)

data class ArtistState(
    val userId: Long? = null,
    val isReady: Boolean = false,
    val sessionRevision: Long = 0L,
    val details: Map<Long, ArtistDetail> = emptyMap(),
    val releases: Map<Long, List<Album>> = emptyMap(),
    val similar: Map<Long, List<ArtistRef>> = emptyMap(),
    val albums: Map<Long, AlbumDetail> = emptyMap(),
    val subscribedArtists: List<ArtistRef> = emptyList(),
    val subscribedAlbums: List<Album> = emptyList(),
    val unhydratedSubscribedArtistIds: Set<Long> = emptySet(),
    val unhydratedSubscribedAlbumIds: Set<Long> = emptySet(),
    val errors: Map<String, String> = emptyMap(),
    val portraitMetadata: Map<Long, PortraitMetadata> = emptyMap(),
    val portraitFiles: Map<Long, String> = emptyMap(),
) {
    val subscribedArtistIds: Set<Long>
        get() = subscribedArtists.mapTo(mutableSetOf()) { it.id } + unhydratedSubscribedArtistIds

    val subscribedAlbumIds: Set<Long>
        get() = subscribedAlbums.mapTo(mutableSetOf()) { it.id } + unhydratedSubscribedAlbumIds

    fun isArtistSubscribed(id: Long): Boolean =
        subscribedArtists.any { it.id == id } || id in unhydratedSubscribedArtistIds

    fun isAlbumSubscribed(id: Long): Boolean =
        subscribedAlbums.any { it.id == id } || id in unhydratedSubscribedAlbumIds
}

sealed interface ArtistIntent {
    data class Activate(val session: SavedSession?, val refresh: Boolean = true) : ArtistIntent
    data object Invalidate : ArtistIntent
    data class Refresh(val force: Boolean = false) : ArtistIntent
    data class LoadArtist(val id: Long, val force: Boolean = false) : ArtistIntent
    data class LoadArtistSongs(val id: Long, val force: Boolean = false) : ArtistIntent
    data class RetryArtistDetail(val part: ArtistDetailPart, val id: Long) : ArtistIntent
    data class LoadAlbum(val id: Long, val force: Boolean = false) : ArtistIntent
    data class LoadTrack(val id: Long) : ArtistIntent
    data class SetArtistSubscribed(val id: Long, val subscribed: Boolean) : ArtistIntent
    data class SetAlbumSubscribed(val id: Long, val subscribed: Boolean) : ArtistIntent
    data class PrepareLibraryPortrait(val artistId: Long) : ArtistIntent
}

sealed interface ArtistEffect {
    data object Reset : ArtistEffect
    data class ArtistUpdated(val artistId: Long) : ArtistEffect
    data class AlbumUpdated(val albumId: Long) : ArtistEffect
    data class TrackUpdated(val trackId: Long) : ArtistEffect
    data class SubscribedArtistsUpdated(val ids: Set<Long>) : ArtistEffect
    data class SubscribedAlbumsUpdated(val ids: Set<Long>) : ArtistEffect
    data class ErrorChanged(val key: String) : ArtistEffect
    data class ArtworkChanged(val urls: Set<String>) : ArtistEffect
    data class ArtworkFailed(val url: String) : ArtistEffect
}
