package com.niki914.neomusic.protocol.gateway

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.SearchCategory
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchSuggestions
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import com.niki914.neomusic.protocol.transport.currentTimeMillis

class NeteaseCatalogGateway(
    private val client: NeteaseHttpClient,
    private val onAuthenticationRequired: (suspend () -> Unit)? = null,
    private val clockMillis: () -> Long = ::currentTimeMillis,
) : CatalogGateway {
    private val libraryClient = NeteaseLibraryClient(client)
    private val artistClient = NeteaseArtistClient(client)
    private val homeFeedClient = NeteaseHomeFeedClient(client, artistClient, onAuthenticationRequired, clockMillis)
    private val searchClient = NeteaseSearchClient(client, onAuthenticationRequired)

    override suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist> =
        libraryClient.playlists(userId, credential)

    override suspend fun playlistDetail(
        id: Long,
        credential: AuthCredential?,
        trackLimit: Int?,
        prefetched: List<Track>,
    ): PlaylistDetail = libraryClient.playlistDetail(id, credential, trackLimit, prefetched)

    override suspend fun loadMorePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
        limit: Int,
    ): PlaylistDetail = libraryClient.loadMorePlaylistTracks(detail, credential, limit)

    override suspend fun completePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?): PlaylistDetail =
        libraryClient.completePlaylistTracks(detail, credential)

    override suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track> =
        libraryClient.tracks(ids, credential)

    override suspend fun trackDetail(id: Long, credential: AuthCredential?): Track =
        libraryClient.trackDetail(id, credential)

    override suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long> =
        libraryClient.likedIds(userId, credential)

    override suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist> =
        libraryClient.homeRecommendations(credential)

    override suspend fun dailyRecommendations(credential: AuthCredential): List<Track> =
        libraryClient.dailyRecommendations(credential)

    override suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>> =
        libraryClient.styleDailyRecommendations(credential)

    override suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory> =
        libraryClient.styleDailyConfigs(credential)

    override suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential) =
        libraryClient.saveStyleDailyTag(categoryId, tagIds, credential)

    override suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean, cursor: String?): HomeFeed =
        homeFeedClient.homeFeed(credential, refresh, cursor)

    override suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean): HomeFeed =
        homeFeedClient.homeRecommendFeed(credential, refresh)

    override suspend fun homeCharts(credential: AuthCredential?): HomeBlock =
        homeFeedClient.homeCharts(credential)

    override suspend fun newTracks(credential: AuthCredential?, limit: Int): List<Track> =
        homeFeedClient.newTracks(credential, limit)

    override suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock?): HomeBlock =
        homeFeedClient.followedArtistReleases(credential, cached)

    override suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int): List<Track> =
        homeFeedClient.similarTracks(id, credential, limit)

    override suspend fun similarArtistStationTracks(
        artistIds: List<Long>,
        credential: AuthCredential?,
        limit: Int,
    ): List<Track> = homeFeedClient.similarArtistStationTracks(artistIds, credential, limit)

    override suspend fun intelligenceModeTracks(playlistId: Long, seedTrackId: Long, credential: AuthCredential): List<Track> =
        homeFeedClient.intelligenceModeTracks(playlistId, seedTrackId, credential)

    override suspend fun personalFm(credential: AuthCredential, mode: String, limit: Int): List<Track> =
        homeFeedClient.personalFm(credential, mode, limit)

    override suspend fun similarRoamingFm(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        credential: AuthCredential,
        limit: Int,
    ): List<Track> = homeFeedClient.similarRoamingFm(sourceType, sourceIds, credential, limit)

    override suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail =
        artistClient.artistDetail(id, credential)

    override suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String? =
        artistClient.artistPortraitUrl(id, credential)

    override suspend fun artistBiography(id: Long, credential: AuthCredential?): String =
        artistClient.artistBiography(id, credential)

    override suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album> =
        artistClient.artistAlbums(id, credential)

    override suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef> =
        artistClient.similarArtists(id, credential)

    override suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail =
        artistClient.albumDetail(id, credential)

    override suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef> =
        artistClient.subscribedArtists(credential)

    override suspend fun subscribedAlbums(credential: AuthCredential): List<Album> =
        artistClient.subscribedAlbums(credential)

    override suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory> =
        searchClient.searchCategories(credential)

    override suspend fun playlistsByCategory(
        category: String,
        offset: Int,
        limit: Int,
        credential: AuthCredential?,
    ): SearchPage = searchClient.playlistsByCategory(category, offset, limit, credential)

    override suspend fun search(query: String, kind: SearchKind, offset: Int, credential: AuthCredential?): SearchPage =
        searchClient.search(query, kind, offset, credential)

    override suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions =
        searchClient.searchSuggestions(query, credential)
}
