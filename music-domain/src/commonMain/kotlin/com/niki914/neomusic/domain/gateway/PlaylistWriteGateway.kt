package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.*

interface PlaylistWriteGateway {
    suspend fun createPlaylist(name: String, isPublic: Boolean, credential: AuthCredential): Long
    suspend fun writePlaylist(
        change: PlaylistChange,
        id: Long,
        ownerId: Long,
        credential: AuthCredential,
        cachedDetail: PlaylistDetail? = null,
        prefetchedTracks: List<Track> = emptyList(),
    ): PlaylistDetail?
    suspend fun setPlaylistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential)
    suspend fun setLiked(id: Long, liked: Boolean, credential: AuthCredential)
    suspend fun setLikedInPlaylist(playlistId: Long, trackId: Long, liked: Boolean, credential: AuthCredential)
    suspend fun setArtistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential)
    suspend fun setAlbumSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential)
}
