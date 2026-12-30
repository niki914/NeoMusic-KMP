package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.*

interface CatalogGateway {
    @Throws(Exception::class)
    suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist>
    @Throws(Exception::class)
    suspend fun playlistDetail(
        id: Long,
        credential: AuthCredential?,
        trackLimit: Int? = null,
        prefetched: List<Track> = emptyList(),
    ): PlaylistDetail
    @Throws(Exception::class)
    suspend fun loadMorePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
        limit: Int = PlaylistDetail.INITIAL_PAGE_SIZE,
    ): PlaylistDetail
    @Throws(Exception::class)
    suspend fun completePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?): PlaylistDetail
    @Throws(Exception::class)
    suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track>
    @Throws(Exception::class)
    suspend fun trackDetail(id: Long, credential: AuthCredential?): Track
    @Throws(Exception::class)
    suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long>
    @Throws(Exception::class)
    suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist>
    @Throws(Exception::class)
    suspend fun dailyRecommendations(credential: AuthCredential): List<Track>
    @Throws(Exception::class)
    suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>>
    @Throws(Exception::class)
    suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory>
    @Throws(Exception::class)
    suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential)
    @Throws(Exception::class)
    suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean = false, cursor: String? = null): HomeFeed
    @Throws(Exception::class)
    suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean = false): HomeFeed
    @Throws(Exception::class)
    suspend fun homeCharts(credential: AuthCredential?): HomeBlock
    @Throws(Exception::class)
    suspend fun newTracks(credential: AuthCredential?, limit: Int = 12): List<Track>
    @Throws(Exception::class)
    suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock? = null): HomeBlock
    @Throws(Exception::class)
    suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int = 50): List<Track>
    @Throws(Exception::class)
    suspend fun similarArtistStationTracks(
        artistIds: List<Long>,
        credential: AuthCredential?,
        limit: Int = 20,
    ): List<Track>
    @Throws(Exception::class)
    suspend fun intelligenceModeTracks(playlistId: Long, seedTrackId: Long, credential: AuthCredential): List<Track>
    @Throws(Exception::class)
    suspend fun personalFm(credential: AuthCredential, mode: String = "EXPLORE", limit: Int = 30): List<Track>
    @Throws(Exception::class)
    suspend fun similarRoamingFm(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        credential: AuthCredential,
        limit: Int = 9,
    ): List<Track>
    @Throws(Exception::class)
    suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail
    @Throws(Exception::class)
    suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String?
    @Throws(Exception::class)
    suspend fun artistBiography(id: Long, credential: AuthCredential?): String
    @Throws(Exception::class)
    suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album>
    @Throws(Exception::class)
    suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef>
    @Throws(Exception::class)
    suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail
    @Throws(Exception::class)
    suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef>
    @Throws(Exception::class)
    suspend fun subscribedAlbums(credential: AuthCredential): List<Album>
    @Throws(Exception::class)
    suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory>
    @Throws(Exception::class)
    suspend fun playlistsByCategory(
        category: String,
        offset: Int = 0,
        limit: Int = 50,
        credential: AuthCredential?,
    ): SearchPage
    @Throws(Exception::class)
    suspend fun search(query: String, kind: SearchKind, offset: Int = 0, credential: AuthCredential?): SearchPage
    @Throws(Exception::class)
    suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions
}
