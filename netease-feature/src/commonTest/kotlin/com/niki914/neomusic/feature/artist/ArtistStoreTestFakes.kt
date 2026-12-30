package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistChange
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
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkEvictionEvent
import com.niki914.neomusic.feature.infra.FeatureClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

internal val artistTestSession = SavedSession(
    profile = UserProfile(userId = 1L, nickname = "Tester"),
    credential = AuthCredential("token-1", "csrf-1"),
)

internal suspend fun NeteaseArtistStore.shutdownForTest() {
    waitForCacheWrites()
    invalidate()
    close()
}

internal class MutableClock(var nowMs: Long = 1_000_000L) : FeatureClock {
    override fun nowEpochMillis(): Long = nowMs
}

internal class FakeArtistCatalogGateway : CatalogGateway {
    var artistDetailHandler: suspend (Long, AuthCredential?) -> ArtistDetail = { id, _ ->
        ArtistDetail(ArtistRef(id, "Artist $id"), "Bio $id", emptyList())
    }
    var artistPortraitHandler: suspend (Long, AuthCredential?) -> String? = { id, _ ->
        "https://p1.music.126.net/portrait-$id.jpg"
    }
    var artistBiographyHandler: suspend (Long, AuthCredential?) -> String = { id, _ -> "Bio $id" }
    var artistAlbumsHandler: suspend (Long, AuthCredential?) -> List<Album> = { _, _ -> emptyList() }
    var similarArtistsHandler: suspend (Long, AuthCredential?) -> List<ArtistRef> = { _, _ -> emptyList() }
    var albumDetailHandler: suspend (Long, AuthCredential?) -> AlbumDetail = { id, _ ->
        AlbumDetail(Album(id, "Album $id", "Artist", artists = listOf(ArtistRef(1L, "Artist"))), emptyList())
    }
    var subscribedArtistsHandler: suspend (AuthCredential) -> List<ArtistRef> = { emptyList() }
    var subscribedAlbumsHandler: suspend (AuthCredential) -> List<Album> = { emptyList() }
    var trackDetailHandler: suspend (Long, AuthCredential?) -> Track = { id, _ ->
        Track(
            id = id,
            title = "Track $id",
            artist = "Artist",
            album = "Album",
            durationSeconds = 180.0,
            artists = listOf(ArtistRef(1L, "Artist")),
            albumId = 10L,
        )
    }

    var artistDetailCalls = 0
    var albumDetailCalls = 0
    var subscribedArtistsCalls = 0
    var subscribedAlbumsCalls = 0
    val portraitCallOrder = mutableListOf<Long>()

    override suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist> = emptyList()
    override suspend fun playlistDetail(id: Long, credential: AuthCredential?, trackLimit: Int?, prefetched: List<Track>): PlaylistDetail = error("unused")
    override suspend fun loadMorePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?, limit: Int): PlaylistDetail = error("unused")
    override suspend fun completePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?): PlaylistDetail = error("unused")
    override suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track> = emptyList()
    override suspend fun trackDetail(id: Long, credential: AuthCredential?): Track = trackDetailHandler(id, credential)
    override suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long> = emptySet()
    override suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist> = emptyList()
    override suspend fun dailyRecommendations(credential: AuthCredential): List<Track> = emptyList()
    override suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>> = emptyList<StyleTag>() to emptyList()
    override suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory> = emptyList()
    override suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential) {}
    override suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean, cursor: String?): HomeFeed = error("unused")
    override suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean): HomeFeed = error("unused")
    override suspend fun homeCharts(credential: AuthCredential?): HomeBlock = error("unused")
    override suspend fun newTracks(credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock?): HomeBlock = error("unused")
    override suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun similarArtistStationTracks(artistIds: List<Long>, credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun intelligenceModeTracks(playlistId: Long, seedTrackId: Long, credential: AuthCredential): List<Track> = emptyList()
    override suspend fun personalFm(credential: AuthCredential, mode: String, limit: Int): List<Track> = emptyList()
    override suspend fun similarRoamingFm(sourceType: SimilarRoamingSourceType, sourceIds: List<Long>, credential: AuthCredential, limit: Int): List<Track> = emptyList()

    override suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail {
        artistDetailCalls += 1
        return artistDetailHandler(id, credential)
    }

    override suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String? {
        portraitCallOrder.add(id)
        return artistPortraitHandler(id, credential)
    }

    override suspend fun artistBiography(id: Long, credential: AuthCredential?): String = artistBiographyHandler(id, credential)
    override suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album> = artistAlbumsHandler(id, credential)
    override suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef> = similarArtistsHandler(id, credential)

    override suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail {
        albumDetailCalls += 1
        return albumDetailHandler(id, credential)
    }

    override suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef> {
        subscribedArtistsCalls += 1
        return subscribedArtistsHandler(credential)
    }

    override suspend fun subscribedAlbums(credential: AuthCredential): List<Album> {
        subscribedAlbumsCalls += 1
        return subscribedAlbumsHandler(credential)
    }

    override suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory> = emptyList()
    override suspend fun playlistsByCategory(category: String, offset: Int, limit: Int, credential: AuthCredential?): SearchPage = error("unused")
    override suspend fun search(query: String, kind: SearchKind, offset: Int, credential: AuthCredential?): SearchPage = error("unused")
    override suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions = error("unused")
}

internal class FakeArtistWriteGateway : PlaylistWriteGateway {
    var artistSubHandler: suspend (Long, Boolean, AuthCredential) -> Unit = { _, _, _ -> }
    var albumSubHandler: suspend (Long, Boolean, AuthCredential) -> Unit = { _, _, _ -> }

    override suspend fun createPlaylist(name: String, isPublic: Boolean, credential: AuthCredential): Long = error("unused")
    override suspend fun writePlaylist(change: PlaylistChange, id: Long, ownerId: Long, credential: AuthCredential, cachedDetail: PlaylistDetail?, prefetchedTracks: List<Track>): PlaylistDetail? = null
    override suspend fun setPlaylistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) {}
    override suspend fun setLiked(id: Long, liked: Boolean, credential: AuthCredential) {}
    override suspend fun setLikedInPlaylist(playlistId: Long, trackId: Long, liked: Boolean, credential: AuthCredential) {}
    override suspend fun setArtistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) = artistSubHandler(id, subscribed, credential)
    override suspend fun setAlbumSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) = albumSubHandler(id, subscribed, credential)
}

internal class FakeArtworkCache : ArtworkCachePort {
    private val _evictions = MutableSharedFlow<ArtworkEvictionEvent>()
    override val evictions: Flow<ArtworkEvictionEvent> = _evictions
    val cachedPaths = mutableMapOf<String, String>()
    val fetchedMaxPixels = mutableMapOf<String, Int>()

    override fun cachedUrl(url: String, scope: String): String? = cachedPaths["$scope|$url"]
    override fun cachedFilePath(url: String, scope: String): String? = cachedPaths["$scope|$url"]
    override suspend fun fetch(url: String, scope: String, demand: ArtworkDemand, maxPixelSize: Int): String {
        fetchedMaxPixels[url] = maxPixelSize
        val path = "/cache/$scope/${url.substringAfterLast('/')}"
        cachedPaths["$scope|$url"] = path
        return path
    }
}
