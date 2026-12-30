package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.SearchCategory
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchSuggestions
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.UuidGenerator

internal class StubFeatureClock(var nowMs: Long = 1_765_440_000_000L) : FeatureClock {
    override fun nowEpochMillis(): Long = nowMs
}

internal class SequentialUuidGenerator : UuidGenerator {
    private var counter = 0
    override fun nextUuid(): String {
        counter += 1
        val tail = counter.toString().padStart(12, '0')
        return "00000000-0000-4000-8000-$tail"
    }
}

internal fun testSession(userId: Long = 7L, token: String = "fixture-session"): SavedSession =
    SavedSession(
        profile = UserProfile(userId = userId, nickname = "Listener", avatarUrl = null),
        credential = AuthCredential(token),
    )

internal fun testTrack(
    id: Long,
    title: String = "Song $id",
    artist: String = "Artist 1",
    album: String = "Album 1",
    artworkUrl: String? = null,
    unavailable: Boolean = false,
    artists: List<ArtistRef>? = null,
): Track = Track(
    id = id,
    title = title,
    artist = artist,
    album = album,
    artworkUrl = artworkUrl,
    durationSeconds = 180.0,
    unavailable = unavailable,
    artists = artists,
)

internal fun testPlaylist(
    id: Long,
    title: String = "Playlist $id",
    creator: String = "Creator",
    creatorId: Long = 1L,
    artworkUrl: String? = null,
    trackCount: Int = 1,
    updateFrequency: String? = null,
): Playlist = Playlist(
    id = id,
    title = title,
    creator = creator,
    creatorId = creatorId,
    artworkUrl = artworkUrl,
    trackCount = trackCount,
    isFavorites = false,
    updateFrequency = updateFrequency,
)

internal fun testResource(
    type: String,
    id: Long,
    title: String,
    subtitle: String? = null,
    imageUrl: String? = null,
): HomeResource = HomeResource(
    resourceType = type,
    resourceId = id.toString(),
    uiElement = HomeElement(
        mainTitle = HomeTextTitle(title),
        subTitle = subtitle?.let(::HomeTextTitle),
        image = imageUrl?.let(::HomeImage),
    ),
)

internal fun testBlock(
    code: String,
    title: String,
    creatives: List<HomeCreative>,
): HomeBlock = HomeBlock(
    blockCode = code,
    uiElement = HomeElement(subTitle = HomeTextTitle(title)),
    creatives = creatives,
)

internal open class FakeHomeCatalogGateway : CatalogGateway {
    var homeRecommendFeedHandler: suspend (AuthCredential?, Boolean) -> HomeFeed = { _, _ ->
        HomeFeed(blocks = emptyList(), hasMore = false, cursor = null)
    }
    var homeChartsHandler: suspend (AuthCredential?) -> HomeBlock = {
        HomeBlock(blockCode = "NEOMUSIC_CHARTS", creatives = emptyList())
    }
    var homeRecommendationsHandler: suspend (AuthCredential?) -> List<Playlist> = { emptyList() }
    var followedReleasesHandler: suspend (AuthCredential, HomeBlock?) -> HomeBlock = { _, _ ->
        HomeBlock(blockCode = "NEOMUSIC_FOLLOWED_RELEASES", creatives = emptyList())
    }
    var newTracksHandler: suspend (AuthCredential?, Int) -> List<Track> = { _, _ -> emptyList() }
    var dailyHandler: suspend (AuthCredential) -> List<Track> = { emptyList() }
    var styleDailyHandler: suspend (AuthCredential) -> Pair<List<StyleTag>, List<Track>> = {
        emptyList<StyleTag>() to emptyList()
    }
    var styleConfigsHandler: suspend (AuthCredential) -> List<StyleCategory> = { emptyList() }
    var saveStyleTagHandler: suspend (Long, List<Long>, AuthCredential) -> Unit = { _, _, _ -> }
    var playlistDetailHandler: suspend (Long, AuthCredential?, Int?, List<Track>) -> PlaylistDetail = { id, _, limit, _ ->
        val tracks = if (limit != null && limit > 0) listOf(testTrack(id)) else emptyList()
        PlaylistDetail(playlist = testPlaylist(id), tracks = tracks)
    }
    var tracksHandler: suspend (List<Long>, AuthCredential?) -> List<Track> = { ids, _ ->
        ids.map { testTrack(it) }
    }
    var similarTracksHandler: suspend (Long, AuthCredential?, Int) -> List<Track> = { _, _, _ -> emptyList() }
    var similarArtistStationHandler: suspend (List<Long>, AuthCredential?, Int) -> List<Track> = { _, _, _ -> emptyList() }
    var intelligenceModeHandler: suspend (Long, Long, AuthCredential) -> List<Track> = { _, _, _ -> emptyList() }
    var personalFmHandler: suspend (AuthCredential, String, Int) -> List<Track> = { _, _, _ -> emptyList() }
    var similarRoamingFmHandler: suspend (SimilarRoamingSourceType, List<Long>, AuthCredential, Int) -> List<Track> = { _, _, _, _ ->
        emptyList()
    }
    var artistDetailHandler: suspend (Long, AuthCredential?) -> ArtistDetail = { id, _ ->
        ArtistDetail(ArtistRef(id, "Artist $id"), "", emptyList())
    }
    var similarArtistsHandler: suspend (Long, AuthCredential?) -> List<ArtistRef> = { _, _ -> emptyList() }

    val recommendFeedRefreshFlags = mutableListOf<Boolean>()
    val queriedSimilarTrackIds = mutableListOf<Long>()
    val similarRoamingFmCalls = mutableListOf<Pair<SimilarRoamingSourceType, List<Long>>>()
    val queriedSimilarArtistIds = mutableListOf<Long>()
    val queriedArtistDetailIds = mutableListOf<Long>()
    var personalFmCallCount = 0
    var followedCalls = 0
    var recommendationsCalls = 0
    var newTracksCalls = 0
    var dailyCalls = 0

    override suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist> = emptyList()
    override suspend fun playlistDetail(
        id: Long,
        credential: AuthCredential?,
        trackLimit: Int?,
        prefetched: List<Track>,
    ): PlaylistDetail = playlistDetailHandler(id, credential, trackLimit, prefetched)
    override suspend fun loadMorePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
        limit: Int,
    ): PlaylistDetail = detail
    override suspend fun completePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?): PlaylistDetail = detail
    override suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track> = tracksHandler(ids, credential)
    override suspend fun trackDetail(id: Long, credential: AuthCredential?): Track = testTrack(id)
    override suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long> = emptySet()
    override suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist> {
        recommendationsCalls += 1
        return homeRecommendationsHandler(credential)
    }
    override suspend fun dailyRecommendations(credential: AuthCredential): List<Track> {
        dailyCalls += 1
        return dailyHandler(credential)
    }
    override suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>> =
        styleDailyHandler(credential)
    override suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory> =
        styleConfigsHandler(credential)
    override suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential) =
        saveStyleTagHandler(categoryId, tagIds, credential)
    override suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean, cursor: String?): HomeFeed =
        homeRecommendFeedHandler(credential, refresh)
    override suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean): HomeFeed {
        recommendFeedRefreshFlags.add(refresh)
        return homeRecommendFeedHandler(credential, refresh)
    }
    override suspend fun homeCharts(credential: AuthCredential?): HomeBlock = homeChartsHandler(credential)
    override suspend fun newTracks(credential: AuthCredential?, limit: Int): List<Track> {
        newTracksCalls += 1
        return newTracksHandler(credential, limit)
    }
    override suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock?): HomeBlock {
        followedCalls += 1
        return followedReleasesHandler(credential, cached)
    }
    override suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int): List<Track> {
        queriedSimilarTrackIds.add(id)
        return similarTracksHandler(id, credential, limit)
    }
    override suspend fun similarArtistStationTracks(
        artistIds: List<Long>,
        credential: AuthCredential?,
        limit: Int,
    ): List<Track> = similarArtistStationHandler(artistIds, credential, limit)
    override suspend fun intelligenceModeTracks(
        playlistId: Long,
        seedTrackId: Long,
        credential: AuthCredential,
    ): List<Track> = intelligenceModeHandler(playlistId, seedTrackId, credential)
    override suspend fun personalFm(credential: AuthCredential, mode: String, limit: Int): List<Track> {
        personalFmCallCount += 1
        return personalFmHandler(credential, mode, limit)
    }
    override suspend fun similarRoamingFm(
        sourceType: SimilarRoamingSourceType,
        sourceIds: List<Long>,
        credential: AuthCredential,
        limit: Int,
    ): List<Track> {
        similarRoamingFmCalls.add(sourceType to sourceIds)
        return similarRoamingFmHandler(sourceType, sourceIds, credential, limit)
    }
    override suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail {
        queriedArtistDetailIds.add(id)
        return artistDetailHandler(id, credential)
    }
    override suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String? = null
    override suspend fun artistBiography(id: Long, credential: AuthCredential?): String = ""
    override suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album> = emptyList()
    override suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef> {
        queriedSimilarArtistIds.add(id)
        return similarArtistsHandler(id, credential)
    }
    override suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail =
        AlbumDetail(Album(id, "Album $id", "Artist"), emptyList())
    override suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef> = emptyList()
    override suspend fun subscribedAlbums(credential: AuthCredential): List<Album> = emptyList()
    override suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory> = emptyList()
    override suspend fun playlistsByCategory(
        category: String,
        offset: Int,
        limit: Int,
        credential: AuthCredential?,
    ): SearchPage = SearchPage(emptyList(), offset, false)
    override suspend fun search(query: String, kind: SearchKind, offset: Int, credential: AuthCredential?): SearchPage =
        SearchPage(emptyList(), offset, false)
    override suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions =
        SearchSuggestions(emptyList(), emptyList())
}
