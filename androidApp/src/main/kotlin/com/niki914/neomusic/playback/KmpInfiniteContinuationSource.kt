package com.niki914.neomusic.playback

import com.niki914.neomusic.android.AndroidCredentialStore
import com.niki914.neomusic.android.NeoMusicAndroidRuntime
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.domain.gateway.CredentialStore
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.mapper.toCirroSong
import java.io.File
import kotlinx.coroutines.CancellationException

class KmpInfiniteContinuationSource(
    private val runtime: NeoMusicAndroidRuntime,
    private val credentialStore: CredentialStore = AndroidCredentialStore(
        File(runtime.paths.rootDir, "session.enc"),
    ),
) {
    private var likedPlaylistCache: Pair<Long, Long>? = null

    private suspend fun activeCredential(): AuthCredential? = try {
        credentialStore.read()?.credential
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun likedPlaylistId(credential: AuthCredential): Long {
        val userId = runtime.accountStore.state.value.profile?.userId
            ?: throw DomainError.AuthenticationRequired
        likedPlaylistCache?.takeIf { it.first == userId }?.let { return it.second }
        val playlistId = runtime.catalogGateway.playlists(userId, credential)
            .firstOrNull { it.isFavorites }?.id
            ?: throw IllegalStateException("no favorite playlist")
        likedPlaylistCache = userId to playlistId
        return playlistId
    }

    suspend fun fetchIntelligenceTracks(playlistId: Long, seedSongId: Long): List<Song> {
        val credential = activeCredential() ?: throw DomainError.AuthenticationRequired
        val resolvedPlaylistId = playlistId.takeIf { it > 0L } ?: likedPlaylistId(credential)
        return runtime.catalogGateway
            .intelligenceModeTracks(resolvedPlaylistId, seedSongId, credential)
            .map { it.toCirroSong() }
    }

    suspend fun fetchPersonalFm(): List<Song> {
        val credential = activeCredential() ?: throw DomainError.AuthenticationRequired
        return runtime.catalogGateway.personalFm(credential).map { it.toCirroSong() }
    }

    suspend fun fetchTrack(songId: Long): Song =
        runtime.catalogGateway.trackDetail(songId, activeCredential()).toCirroSong()
}
