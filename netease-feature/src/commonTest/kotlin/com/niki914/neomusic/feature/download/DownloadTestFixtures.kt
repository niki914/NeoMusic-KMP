package com.niki914.neomusic.feature.download

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.gateway.PlaybackGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadJob
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadSource
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.domain.model.Playlist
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
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.KeyValueStore
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.dto.DownloadSnapshotDto
import com.niki914.neomusic.feature.persistence.dto.FeatureJson
import com.niki914.neomusic.feature.persistence.dto.toDto
import com.niki914.neomusic.feature.persistence.platformFileSystem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.encodeToString

internal class FixedClock(private val nowMs: Long = 1_700_000_000_000L) : FeatureClock {
    override fun nowEpochMillis(): Long = nowMs
}

internal class FakeDownloadTransport : DownloadTransport {
    val eventFlow = MutableSharedFlow<DownloadTransportEvent>(extraBufferCapacity = 64)
    val activePolicies = mutableMapOf<String, Boolean?>()
    val started = mutableListOf<Triple<String, String, Boolean>>()
    val cancelledBatches = mutableListOf<Set<String>>()
    override val events: Flow<DownloadTransportEvent> = eventFlow
    override suspend fun activeTransferPolicies(): Map<String, Boolean?> = activePolicies.toMap()
    override suspend fun startDownload(jobId: String, url: String, allowsCellular: Boolean) {
        activePolicies[jobId] = allowsCellular
        started.add(Triple(jobId, url, allowsCellular))
    }
    override suspend fun cancel(jobIds: Set<String>) {
        cancelledBatches.add(jobIds)
        for (id in jobIds) {
            if (activePolicies.remove(id) != null) {
                eventFlow.emit(DownloadTransportEvent.Failed(id, "cancelled", isCancelled = true))
            }
        }
    }
}

internal class FakeAudioPostProcessor(
    private val fs: PlatformFileSystem,
    private val ext: String = "flac",
    private val onProcess: (suspend (String, String, DownloadTrack, ByteArray?, String) -> ProcessedAudioResult)? = null,
) : AudioPostProcessor {
    override suspend fun process(
        jobId: String,
        stagedRelativePath: String,
        declaredType: String,
        metadata: DownloadTrack,
        coverBytes: ByteArray?,
        processingDirRelativePath: String,
    ): ProcessedAudioResult {
        if (onProcess != null) return onProcess.invoke(jobId, stagedRelativePath, metadata, coverBytes, processingDirRelativePath)
        val out = "$processingDirRelativePath/processed.$ext"
        fs.writeBytesAtomically(out, checkNotNull(fs.readBytes(stagedRelativePath)))
        return ProcessedAudioResult(out, ext)
    }
}

internal class FakePlaybackGateway(
    private val tracksHandler: suspend (List<Long>) -> List<DownloadTrack> = { ids -> ids.map(::sampleDownloadTrack) },
    private val sourceHandler: suspend (Long, AudioQuality) -> DownloadSource = { id, q ->
        DownloadSource("https://example.invalid/$id.flac", "flac", q, null)
    },
) : PlaybackGateway {
    override suspend fun stream(id: Long, quality: AudioQuality, credential: AuthCredential): PlaybackStream =
        throw UnsupportedOperationException()
    override suspend fun downloadSource(id: Long, quality: AudioQuality, credential: AuthCredential): DownloadSource =
        sourceHandler(id, quality)
    override suspend fun downloadTracks(ids: List<Long>, credential: AuthCredential): List<DownloadTrack> =
        tracksHandler(ids)
    override suspend fun reportPlaybackStart(trackId: Long, sourceId: Long?, credential: AuthCredential) = Unit
    override suspend fun reportPlaybackDuration(
        trackId: Long,
        sourceId: Long?,
        sourceType: PlaybackReportSource,
        seconds: Int,
        endReason: PlaybackReportEndReason,
        downloaded: Boolean,
        wifi: Boolean,
        credential: AuthCredential,
    ) = Unit
}

internal class FakeLyricsGateway(
    private val raw: RawLyrics = RawLyrics("", ""),
) : LyricsGateway {
    override suspend fun fetchRawLyrics(trackId: Long, credential: AuthCredential?): RawLyrics = raw
    override suspend fun fetchWordTimedLyrics(trackId: Long, cachedOnly: Boolean): LyricDocument? = null
}

internal class FakeCatalogGateway : CatalogGateway {
    var albumHandler: suspend (Long) -> AlbumDetail = { id ->
        AlbumDetail(Album(id, "Album $id", "Artist"), listOf(sampleTrack(12L)))
    }
    var playlistHandler: suspend (Long) -> PlaylistDetail = { id ->
        PlaylistDetail(Playlist(id, "Playlist $id", "User", 1L, null, 1, false), listOf(sampleTrack(12L)))
    }
    override suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail = albumHandler(id)
    override suspend fun playlistDetail(
        id: Long,
        credential: AuthCredential?,
        trackLimit: Int?,
        prefetched: List<Track>,
    ): PlaylistDetail = playlistHandler(id)
    override suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist> = emptyList()
    override suspend fun loadMorePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?, limit: Int): PlaylistDetail = detail
    override suspend fun completePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?): PlaylistDetail = detail
    override suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track> = emptyList()
    override suspend fun trackDetail(id: Long, credential: AuthCredential?): Track = sampleTrack(id)
    override suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long> = emptySet()
    override suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist> = emptyList()
    override suspend fun dailyRecommendations(credential: AuthCredential): List<Track> = emptyList()
    override suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>> = emptyList<StyleTag>() to emptyList()
    override suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory> = emptyList()
    override suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential) = Unit
    override suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean, cursor: String?): HomeFeed = throw UnsupportedOperationException()
    override suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean): HomeFeed = throw UnsupportedOperationException()
    override suspend fun homeCharts(credential: AuthCredential?): HomeBlock = throw UnsupportedOperationException()
    override suspend fun newTracks(credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock?): HomeBlock = throw UnsupportedOperationException()
    override suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun similarArtistStationTracks(artistIds: List<Long>, credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun intelligenceModeTracks(playlistId: Long, seedTrackId: Long, credential: AuthCredential): List<Track> = emptyList()
    override suspend fun personalFm(credential: AuthCredential, mode: String, limit: Int): List<Track> = emptyList()
    override suspend fun similarRoamingFm(sourceType: SimilarRoamingSourceType, sourceIds: List<Long>, credential: AuthCredential, limit: Int): List<Track> = emptyList()
    override suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail = throw UnsupportedOperationException()
    override suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String? = null
    override suspend fun artistBiography(id: Long, credential: AuthCredential?): String = ""
    override suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album> = emptyList()
    override suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef> = emptyList()
    override suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef> = emptyList()
    override suspend fun subscribedAlbums(credential: AuthCredential): List<Album> = emptyList()
    override suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory> = emptyList()
    override suspend fun playlistsByCategory(category: String, offset: Int, limit: Int, credential: AuthCredential?): SearchPage = throw UnsupportedOperationException()
    override suspend fun search(query: String, kind: SearchKind, offset: Int, credential: AuthCredential?): SearchPage = throw UnsupportedOperationException()
    override suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions = throw UnsupportedOperationException()
}

internal fun sampleTrack(id: Long = 12L, title: String = "Song", album: String = "Album", albumId: Long? = 3L): Track =
    Track(id, title, "Artist", album, null, 60.0, false, listOf(ArtistRef(7L, "Artist")), albumId, 2, 1)

internal fun sampleDownloadTrack(id: Long = 12L, title: String = "Song"): DownloadTrack =
    DownloadTrack(sampleTrack(id, title), "Album Artist", 2, 1, 2024)

internal fun sampleSession(userId: Long = 1L, token: String = "tok-$userId"): SavedSession =
    SavedSession(UserProfile(userId, "User $userId", null), AuthCredential(token))

internal fun writeSnapshot(
    fs: PlatformFileSystem,
    records: List<DownloadRecord> = emptyList(),
    collections: List<DownloadCollection> = emptyList(),
    jobs: List<DownloadJob> = emptyList(),
) {
    val dto = DownloadSnapshotDto(records.map { it.toDto() }, collections.map { it.toDto() }, jobs.map { it.toDto() })
    fs.writeTextAtomically("index.json", FeatureJson.encodeToString(dto))
}

internal fun stageJob(
    fs: PlatformFileSystem,
    jobId: String = "11111111-1111-4111-8111-111111111111",
    ownerId: Long = 1L,
    trackId: Long = 12L,
    expectedSize: Long? = null,
    payload: ByteArray = "fLaC-fixture".encodeToByteArray(),
): DownloadJob {
    val filename = "$jobId.transfer"
    fs.writeBytesAtomically("Transfers/$filename", payload)
    return DownloadJob(
        id = jobId,
        ownerId = ownerId,
        metadata = sampleDownloadTrack(trackId),
        requestedQuality = AudioQuality.LOSSLESS,
        actualQuality = AudioQuality.LOSSLESS,
        type = "flac",
        expectedSize = expectedSize,
        stagedFilename = filename,
    )
}

internal fun makeDownloadStore(
    dir: String,
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    kv: KeyValueStore = InMemoryKeyValueStore(),
    transport: DownloadTransport = FakeDownloadTransport(),
    playback: PlaybackGateway = FakePlaybackGateway(),
    catalog: CatalogGateway = FakeCatalogGateway(),
    lyrics: LyricsGateway = FakeLyricsGateway(),
    postProcessor: AudioPostProcessor? = null,
    indexWriter: (suspend (String) -> Unit)? = null,
): NeteaseDownloadStore {
    val downloadFs = platformFileSystem(dir)
    val musicFs = platformFileSystem("$dir/Music")
    return NeteaseDownloadStore(
        playbackGateway = playback,
        catalogGateway = catalog,
        lyricsGateway = lyrics,
        downloadFs = downloadFs,
        musicFs = musicFs,
        preferences = kv,
        transport = transport,
        postProcessor = postProcessor ?: FakeAudioPostProcessor(downloadFs),
        scope = scope,
        clock = FixedClock(),
        ioDispatcher = dispatcher,
        indexWriter = indexWriter,
    )
}
