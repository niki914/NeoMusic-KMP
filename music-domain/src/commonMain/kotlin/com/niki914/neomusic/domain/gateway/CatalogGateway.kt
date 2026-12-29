package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.*

interface CatalogGateway {
    suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist>
    suspend fun playlistDetail(
        id: Long,
        credential: AuthCredential?,
        trackLimit: Int? = null,
        prefetched: List<Track> = emptyList(),
    ): PlaylistDetail
    suspend fun loadMorePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
        limit: Int = PlaylistDetail.INITIAL_PAGE_SIZE,
    ): PlaylistDetail
    suspend fun completePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?): PlaylistDetail
    suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track>
    suspend fun trackDetail(id: Long, credential: AuthCredential?): Track
    suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long>
    suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist>
    suspend fun dailyRecommendations(credential: AuthCredential): List<Track>
    suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>>
    suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory>
    suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential)
    suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean = false, cursor: String? = null): HomeFeed
    suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean = false): HomeFeed
    suspend fun homeCharts(credential: AuthCredential?): HomeBlock
    suspend fun newTracks(credential: AuthCredential?, limit: Int = 12): List<Track>
    suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock? = null): HomeBlock
    suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int = 50): List<Track>
    suspend fun similarArtistStationTracks(
        artistIds: List<Long>,
        credential: AuthCredential?,
        limit: Int = 20,
    ): List<Track>
    suspend fun intelligenceModeTracks(playlistId: Long, seedTrackId: Long, credential: AuthCredential): List<Track>
    suspend fun personalFm(credential: AuthCredential, mode: String = "EXPLORE", limit: Int = 30): List<Track>
    suspend fun similarRoamingFm(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        credential: AuthCredential,
        limit: Int = 9,
    ): List<Track>
    suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail
    suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String?
    suspend fun artistBiography(id: Long, credential: AuthCredential?): String
    suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album>
    suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef>
    suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail
    suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef>
    suspend fun subscribedAlbums(credential: AuthCredential): List<Album>
    suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory>
    suspend fun playlistsByCategory(
        category: String,
        offset: Int = 0,
        limit: Int = 50,
        credential: AuthCredential?,
    ): SearchPage
    suspend fun search(query: String, kind: SearchKind, offset: Int = 0, credential: AuthCredential?): SearchPage
    suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions
}
