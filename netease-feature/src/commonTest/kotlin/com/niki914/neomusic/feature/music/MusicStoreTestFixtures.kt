package com.niki914.neomusic.feature.music

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.gateway.PlaybackGateway
import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DownloadSource
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistChange
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.RawLyrics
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

internal class FakeMusicClock(var nowMs: Long = 1_700_000_000_000L) : FeatureClock {
    override fun nowEpochMillis(): Long = nowMs
}

internal class FakeUuidGenerator : UuidGenerator {
    private var next = 1
    override fun nextUuid(): String = "00000000-0000-4000-8000-${(next++).toString().padStart(12, '0')}"
}

internal object MusicTestSamples {
    fun session(userId: Long = 1L, token: String = "token-$userId"): SavedSession = SavedSession(
        profile = UserProfile(userId = userId, nickname = "User $userId", avatarUrl = null),
        credential = AuthCredential(token = token, csrfToken = "csrf-$userId"),
    )

    fun playlist(
        id: Long,
        title: String = "Playlist $id",
        creatorId: Long = 1L,
        isFavorites: Boolean = false,
        isSubscribed: Boolean? = null,
        trackCount: Int = 1,
        privacy: Int? = 0,
        specialType: Int? = 0,
        artworkUrl: String? = "https://p1.music.126.net/p$id.jpg",
    ): Playlist = Playlist(
        id = id,
        title = title,
        creator = "Creator $creatorId",
        creatorId = creatorId,
        artworkUrl = artworkUrl,
        trackCount = trackCount,
        isFavorites = isFavorites,
        isSubscribed = isSubscribed,
        privacy = privacy,
        specialType = specialType,
    )

    fun track(
        id: Long,
        title: String = "Track $id",
        artworkUrl: String? = "https://p1.music.126.net/t$id.jpg",
        unavailable: Boolean = false,
    ): Track = Track(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album $id",
        artworkUrl = artworkUrl,
        durationSeconds = 180.0,
        unavailable = unavailable,
    )
}

internal class FakeCatalogGateway : CatalogGateway {
    var playlistsHandler: suspend (Long, AuthCredential) -> List<Playlist> = { _, _ -> emptyList() }
    var likedIdsHandler: suspend (Long, AuthCredential) -> Set<Long> = { _, _ -> emptySet() }
    var detailHandler: suspend (Long, AuthCredential?, Int?, List<Track>) -> PlaylistDetail =
        { id, _, _, _ -> error("No detail handler for $id") }
    var loadMoreHandler: suspend (PlaylistDetail, AuthCredential?, Int) -> PlaylistDetail =
        { d, _, _ -> d }
    var completeHandler: suspend (PlaylistDetail, AuthCredential?) -> PlaylistDetail =
        { d, _ -> d }
    var tracksHandler: suspend (List<Long>, AuthCredential?) -> List<Track> = { _, _ -> emptyList() }

    val trackBatches = mutableListOf<List<Long>>()
    var playlistsCalls = 0
    var likedIdsCalls = 0
    var detailCalls = 0

    override suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist> {
        playlistsCalls += 1
        return playlistsHandler(userId, credential)
    }

    override suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long> {
        likedIdsCalls += 1
        return likedIdsHandler(userId, credential)
    }

    override suspend fun playlistDetail(
        id: Long,
        credential: AuthCredential?,
        trackLimit: Int?,
        prefetched: List<Track>,
    ): PlaylistDetail {
        detailCalls += 1
        return detailHandler(id, credential, trackLimit, prefetched)
    }

    override suspend fun loadMorePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
        limit: Int,
    ): PlaylistDetail = loadMoreHandler(detail, credential, limit)

    override suspend fun completePlaylistTracks(
        detail: PlaylistDetail,
        credential: AuthCredential?,
    ): PlaylistDetail = completeHandler(detail, credential)

    override suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track> {
        trackBatches.add(ids)
        return tracksHandler(ids, credential)
    }

    override suspend fun trackDetail(id: Long, credential: AuthCredential?): Track = error("unused")
    override suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist> = emptyList()
    override suspend fun dailyRecommendations(credential: AuthCredential): List<Track> = emptyList()
    override suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>> = error("unused")
    override suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory> = emptyList()
    override suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential) = Unit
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
    override suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail = error("unused")
    override suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String? = null
    override suspend fun artistBiography(id: Long, credential: AuthCredential?): String = ""
    override suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album> = emptyList()
    override suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef> = emptyList()
    override suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail = error("unused")
    override suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef> = emptyList()
    override suspend fun subscribedAlbums(credential: AuthCredential): List<Album> = emptyList()
    override suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory> = emptyList()
    override suspend fun playlistsByCategory(category: String, offset: Int, limit: Int, credential: AuthCredential?): SearchPage = error("unused")
    override suspend fun search(query: String, kind: SearchKind, offset: Int, credential: AuthCredential?): SearchPage = error("unused")
    override suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions = error("unused")
}

internal class FakePlaylistWriteGateway : PlaylistWriteGateway {
    var createHandler: suspend (String, Boolean, AuthCredential) -> Long = { _, _, _ -> 100L }
    var writeHandler: suspend (PlaylistChange, Long, Long, AuthCredential, PlaylistDetail?, List<Track>) -> PlaylistDetail? =
        { _, _, _, _, _, _ -> null }
    var subscribeHandler: suspend (Long, Boolean, AuthCredential) -> Unit = { _, _, _ -> }
    var setLikedHandler: suspend (Long, Boolean, AuthCredential) -> Unit = { _, _, _ -> }
    var setLikedInPlaylistHandler: suspend (Long, Long, Boolean, AuthCredential) -> Unit = { _, _, _, _ -> }

    val callLog = mutableListOf<String>()
    var lastPrefetched: List<Track> = emptyList()

    override suspend fun createPlaylist(name: String, isPublic: Boolean, credential: AuthCredential): Long {
        callLog.add("create:$name")
        return createHandler(name, isPublic, credential)
    }

    override suspend fun writePlaylist(
        change: PlaylistChange,
        id: Long,
        ownerId: Long,
        credential: AuthCredential,
        cachedDetail: PlaylistDetail?,
        prefetchedTracks: List<Track>,
    ): PlaylistDetail? {
        callLog.add("write:$id:${change.diagnosticKind}")
        lastPrefetched = prefetchedTracks
        return writeHandler(change, id, ownerId, credential, cachedDetail, prefetchedTracks)
    }

    override suspend fun setPlaylistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) {
        callLog.add("subscribe:$id:$subscribed")
        subscribeHandler(id, subscribed, credential)
    }

    override suspend fun setLiked(id: Long, liked: Boolean, credential: AuthCredential) {
        callLog.add("like:$id:$liked")
        setLikedHandler(id, liked, credential)
    }

    override suspend fun setLikedInPlaylist(playlistId: Long, trackId: Long, liked: Boolean, credential: AuthCredential) {
        callLog.add("likeFallback:$playlistId:$trackId:$liked")
        setLikedInPlaylistHandler(playlistId, trackId, liked, credential)
    }

    override suspend fun setArtistSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) = Unit
    override suspend fun setAlbumSubscribed(id: Long, subscribed: Boolean, credential: AuthCredential) = Unit
}

internal class FakePlaybackGateway : PlaybackGateway {
    var streamHandler: suspend (Long, AudioQuality, AuthCredential) -> PlaybackStream = { id, quality, _ ->
        PlaybackStream("https://example.com/$id.flac", expiresAtMs = 999_999L, quality = quality, fileExtension = "flac")
    }
    var reportStartHandler: suspend (Long, Long?, AuthCredential) -> Unit = { _, _, _ -> }
    var reportDurationHandler: suspend (Long, Long?, PlaybackReportSource, Int, PlaybackReportEndReason, Boolean, Boolean, AuthCredential) -> Unit =
        { _, _, _, _, _, _, _, _ -> }

    val startReports = mutableListOf<Pair<Long, Long?>>()
    val durationReports = mutableListOf<Long>()

    override suspend fun stream(id: Long, quality: AudioQuality, credential: AuthCredential): PlaybackStream =
        streamHandler(id, quality, credential)

    override suspend fun downloadSource(id: Long, quality: AudioQuality, credential: AuthCredential): DownloadSource =
        error("unused")

    override suspend fun downloadTracks(ids: List<Long>, credential: AuthCredential): List<DownloadTrack> = emptyList()

    override suspend fun reportPlaybackStart(trackId: Long, sourceId: Long?, credential: AuthCredential) {
        startReports.add(trackId to sourceId)
        reportStartHandler(trackId, sourceId, credential)
    }

    override suspend fun reportPlaybackDuration(
        trackId: Long,
        sourceId: Long?,
        sourceType: PlaybackReportSource,
        seconds: Int,
        endReason: PlaybackReportEndReason,
        downloaded: Boolean,
        wifi: Boolean,
        credential: AuthCredential,
    ) {
        durationReports.add(trackId)
        reportDurationHandler(trackId, sourceId, sourceType, seconds, endReason, downloaded, wifi, credential)
    }
}

internal class FakeLyricsGateway : LyricsGateway {
    var rawHandler: suspend (Long, AuthCredential?) -> RawLyrics = { _, _ -> RawLyrics("", "") }
    var fetchCalls = 0

    override suspend fun fetchRawLyrics(trackId: Long, credential: AuthCredential?): RawLyrics {
        fetchCalls += 1
        return rawHandler(trackId, credential)
    }

    override suspend fun fetchWordTimedLyrics(trackId: Long, cachedOnly: Boolean): LyricDocument? = null
}
