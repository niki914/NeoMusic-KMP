package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.*

interface PlaylistWriteGateway {
    @Throws(Exception::class)
    suspend fun createPlaylist(name: String, isPublic: Boolean, credential: AuthCredential): Long
    @Throws(Exception::class)
    suspend fun writePlaylist(
        change: PlaylistChange,
        id: Long,
        ownerId: Long,
        credential: AuthCredential,
        cachedDetail: PlaylistDetail? = null,
        prefetchedTracks: List<Track> = emptyList(),
    ): PlaylistDetail?
    @Throws(Exception::class)
    suspend fun setPlaylistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential)
    @Throws(Exception::class)
    suspend fun setLiked(id: Long, liked: Boolean, credential: AuthCredential)
    @Throws(Exception::class)
    suspend fun setLikedInPlaylist(playlistId: Long, trackId: Long, liked: Boolean, credential: AuthCredential)
    @Throws(Exception::class)
    suspend fun setArtistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential)
    @Throws(Exception::class)
    suspend fun setAlbumSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential)
}
