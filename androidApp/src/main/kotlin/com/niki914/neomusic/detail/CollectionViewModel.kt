// githooks:ignore-file file-token-limit
package com.niki914.neomusic.detail

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.albumDisplayTitle
import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.PlaylistDetail as DomainPlaylistDetail
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import com.niki914.neomusic.feature.artist.ArtistDetailPart
import com.niki914.neomusic.feature.artist.ArtistState
import com.niki914.neomusic.feature.artist.NeteaseArtistStore
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.feature.home.NeteaseHomeStore
import com.niki914.neomusic.feature.music.MusicState
import com.niki914.neomusic.feature.music.NeteaseMusicStore
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.home.dataOrNull
import com.niki914.neomusic.mapper.toCirroCollectionDetail
import com.niki914.neomusic.mapper.toCirroCollectionInfo
import com.niki914.neomusic.mapper.toCirroSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

typealias CollectionUiState = CollectionViewModel.UiState

private const val LoadAttempts = 3
private const val LoadRetryBaseDelayMs = 800L

class CollectionViewModel(
    private val musicStateFlow: StateFlow<MusicState>,
    private val homeStateFlow: StateFlow<HomeState>,
    private val artistStateFlow: StateFlow<ArtistState>,
    private val accountStateFlow: StateFlow<AccountState>,
    val kind: CollectionKind,
    val id: Long,
    private val titleHint: String,
    private val loadPlaylistRequest: suspend (Long) -> Unit,
    private val loadMorePlaylistRequest: suspend (Long) -> Unit,
    private val loadHomeDetailRequest: suspend (Long, Boolean) -> DomainPlaylistDetail,
    private val loadMoreHomeDetailRequest: suspend (Long) -> DomainPlaylistDetail,
    private val setPlaylistSubscribedRequest: suspend (Long, Boolean) -> Unit,
    private val loadAlbumRequest: suspend (Long) -> Unit,
    private val setAlbumSubscribedRequest: suspend (Long, Boolean) -> Unit,
    private val loadArtistRequest: suspend (Long) -> Unit,
    private val loadArtistSongsRequest: suspend (Long) -> Unit,
    private val setArtistSubscribedRequest: suspend (Long, Boolean) -> Unit,
    private val dailyRecommendationsRequest: suspend (AuthCredential) -> List<Track>,
    private val artistBiographyRequest: suspend (Long, AuthCredential?) -> String,
    private val similarTracksRequest: suspend (Long, AuthCredential?) -> List<Track>,
    private val credentialProvider: suspend () -> AuthCredential?,
    private val scope: CoroutineScope,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
) : ViewModel() {

    constructor(
        musicStore: NeteaseMusicStore,
        homeStore: NeteaseHomeStore,
        artistStore: NeteaseArtistStore,
        accountStore: NeteaseAccountStore,
        catalogGateway: CatalogGateway,
        credentialProvider: suspend () -> AuthCredential?,
        kind: CollectionKind,
        id: Long,
        titleHint: String = "",
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        musicStateFlow = musicStore.state,
        homeStateFlow = homeStore.state,
        artistStateFlow = artistStore.state,
        accountStateFlow = accountStore.state,
        kind = kind,
        id = id,
        titleHint = titleHint,
        loadPlaylistRequest = { musicStore.loadPlaylist(it) },
        loadMorePlaylistRequest = { musicStore.loadMorePlaylist(it) },
        loadHomeDetailRequest = { pid, force -> homeStore.detail(pid, force = force) },
        loadMoreHomeDetailRequest = { pid -> homeStore.loadMoreDetail(pid) },
        setPlaylistSubscribedRequest = { pid, subscribed -> musicStore.setPlaylistSubscribed(pid, subscribed) },
        loadAlbumRequest = { artistStore.loadAlbum(it) },
        setAlbumSubscribedRequest = { pid, subscribed -> artistStore.setAlbumSubscribed(pid, subscribed) },
        loadArtistRequest = { artistStore.loadArtist(it) },
        loadArtistSongsRequest = { artistStore.loadArtistSongs(it) },
        setArtistSubscribedRequest = { pid, subscribed -> artistStore.setArtistSubscribed(pid, subscribed) },
        dailyRecommendationsRequest = { credential -> catalogGateway.dailyRecommendations(credential) },
        artistBiographyRequest = { pid, credential -> catalogGateway.artistBiography(pid, credential) },
        similarTracksRequest = { sid, credential -> catalogGateway.similarTracks(sid, credential, limit = 50) },
        credentialProvider = credentialProvider,
        scope = scope,
    )

    data class UiState(
        val info: Section<CollectionInfo> = Section.Loading,
        val songs: Section<List<Song>> = Section.Loading,
        val moreWorks: Section<List<CollectionInfo>> = Section.Loading,
        val similarAlbums: Section<List<CollectionInfo>> = Section.Loading,
        val historyDaily: Section<List<CollectionInfo>> = Section.Ready(emptyList()),
        val artistAlbums: Section<List<CollectionInfo>> = Section.Loading,
        val similarArtists: Section<List<CollectionInfo>> = Section.Loading,
        val biography: String = "",
        val likedIds: Set<Long> = emptySet(),
        val isFavorites: Boolean = false,
        val hasMore: Boolean = false,
        val loadingMore: Boolean = false,
        val subBusy: Boolean = false,
        val dailyRefreshBusy: Boolean = false,
        val dailyRefreshed: Boolean = false,
    )

    private val vmJob = SupervisorJob(scope.coroutineContext[Job])
    private val vmScope = CoroutineScope(scope.coroutineContext + vmJob)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _messages = Channel<String>(capacity = Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private val _authRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val authRequired: SharedFlow<Unit> = _authRequired.asSharedFlow()

    private val playlistLoadFinished = MutableStateFlow(false)
    private val dailyTracks = MutableStateFlow<List<Track>?>(null)
    private val dailyError = MutableStateFlow<String?>(null)
    private val biographyText = MutableStateFlow("")
    private val similarAlbumsState = MutableStateFlow<Section<List<CollectionInfo>>>(Section.Loading)
    private val loadError = MutableStateFlow<String?>(null)
    private val subscribedOverride = MutableStateFlow<Boolean?>(null)
    private val subBusyState = MutableStateFlow(false)
    private val loadingMoreState = MutableStateFlow(false)
    private val dailyBusyState = MutableStateFlow(false)
    private val dailyRefreshedState = MutableStateFlow(false)

    private var loadJob: Job? = null
    private var similarJob: Job? = null
    private var moreWorksArtistId: Long = 0L
    private var similarRequested = false
    private var recommendationTracks: List<Song> = emptyList()

    val displayTitle: String
        get() {
            val info = (_state.value.info as? Section.Ready)?.data
            val title = titleHint.ifEmpty { info?.title.orEmpty() }
            return if (kind == CollectionKind.ALBUM) albumDisplayTitle(title, info?.albumType) else title
        }

    init {
        vmScope.launch {
            @Suppress("UNCHECKED_CAST")
            combine(
                musicStateFlow,
                homeStateFlow,
                artistStateFlow,
                dailyTracks,
                biographyText,
                similarAlbumsState,
                loadError,
                dailyError,
                subscribedOverride,
                subBusyState,
                loadingMoreState,
                dailyBusyState,
                dailyRefreshedState,
                playlistLoadFinished,
            ) { values ->
                project(
                    music = values[0] as MusicState,
                    home = values[1] as HomeState,
                    artist = values[2] as ArtistState,
                    daily = values[3] as List<Track>?,
                    biography = values[4] as String,
                    similarAlbums = values[5] as Section<List<CollectionInfo>>,
                    error = values[6] as String?,
                    dailyErr = values[7] as String?,
                    subscribed = values[8] as Boolean?,
                    subBusy = values[9] as Boolean,
                    loadingMore = values[10] as Boolean,
                    dailyBusy = values[11] as Boolean,
                    dailyRefreshed = values[12] as Boolean,
                    playlistLoadFinished = values[13] as Boolean,
                )
            }.collect { next ->
                maybeLoadAlbumSections()
                _state.value = next
            }
        }
        startLoad(force = false)
    }

    fun load() {
        if (_state.value.dailyRefreshBusy) return
        loadJob?.cancel()
        similarJob?.cancel()
        subscribedOverride.value = null
        loadError.value = null
        moreWorksArtistId = 0L
        similarRequested = false
        startLoad(force = true)
    }

    fun loadHistoryDaily() = Unit

    fun refreshDaily() {
        if (kind != CollectionKind.DAILY || id != 0L || _state.value.dailyRefreshBusy) return
        loadJob?.cancel()
        vmScope.launch {
            when (loadDailyInternal()) {
                DailyOutcome.SUCCESS -> dailyRefreshedState.value = true
                DailyOutcome.AUTH_REQUIRED -> Unit
                DailyOutcome.FAILED -> _messages.trySend(dailyError.value ?: "刷新失败")
            }
        }
    }


    fun toggleSubscribed() {
        val info = (_state.value.info as? Section.Ready)?.data ?: return
        if (_state.value.subBusy) return
        if (kind == CollectionKind.DAILY || kind == CollectionKind.RADIO) return
        if ((kind == CollectionKind.PLAYLIST || kind == CollectionKind.CHART) && isFavoritesPlaylist()) return
        val next = !info.subscribed
        vmScope.launch {
            subBusyState.value = true
            try {
                when (kind) {
                    CollectionKind.PLAYLIST, CollectionKind.CHART ->
                        setPlaylistSubscribedRequest(id, next)
                    CollectionKind.ALBUM -> setAlbumSubscribedRequest(id, next)
                    CollectionKind.ARTIST -> setArtistSubscribedRequest(id, next)
                    else -> Unit
                }
                if (kind == CollectionKind.PLAYLIST || kind == CollectionKind.CHART) {
                    subscribedOverride.value = next
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DomainError.AuthenticationRequired) {
                _authRequired.tryEmit(Unit)
            } catch (error: Exception) { // githooks:ignore bare-catch subscribe failures surface as messages
                _messages.trySend(error.message?.takeIf { it.isNotBlank() } ?: "操作失败")
            } finally {
                subBusyState.value = false
            }
        }
    }

    fun loadMore() {
        if (kind != CollectionKind.PLAYLIST && kind != CollectionKind.CHART) return
        if (loadingMoreState.value || !_state.value.hasMore) return
        val useMusicStore = !musicStateFlow.value.playlistTracks[id].isNullOrEmpty() &&
            id in musicStateFlow.value.morePlaylistIds
        val useHomeStore = !useMusicStore &&
            homeStateFlow.value.cachedDetails[id]?.isComplete == false
        if (!useMusicStore && !useHomeStore) return
        vmScope.launch {
            loadingMoreState.value = true
            try {
                if (useMusicStore) {
                    loadMorePlaylistRequest(id)
                } else {
                    loadMoreHomeDetailRequest(id)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DomainError.AuthenticationRequired) {
                _authRequired.tryEmit(Unit)
            } catch (error: Exception) { // githooks:ignore bare-catch pagination failures surface as messages
                _messages.trySend(error.message?.takeIf { it.isNotBlank() } ?: "加载失败")
            } finally {
                loadingMoreState.value = false
            }
        }
    }

    fun loadMoreWorks() {
        val artistId = _state.value.info.dataOrNull?.primaryArtistId ?: return
        if (artistId <= 0L) return
        vmScope.launch {
            try {
                loadArtistRequest(artistId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) { // githooks:ignore bare-catch more-works failures keep the section loading
            }
        }
    }

    fun loadSimilarSongs() {
        val seed = recommendationSeed(recommendationTracks)
        if (seed == null) {
            similarAlbumsState.value = Section.Ready(emptyList())
            return
        }
        similarJob?.cancel()
        similarJob = vmScope.launch {
            val result = retrying { similarTracksRequest(seed, credentialProvider()) }
            similarAlbumsState.value = result.fold(
                onSuccess = { tracks ->
                    val songs = tracks.map { it.toCirroSong() }
                    Section.Ready(recommendationAlbums(albumSimilarSongs(songs, id, recommendationTracks)))
                },
                onFailure = { Section.Failed(it.message ?: "加载失败") },
            )
        }
    }

    fun close() {
        vmJob.cancel()
    }

    override fun onCleared() {
        close()
    }

    private fun startLoad(force: Boolean) {
        loadJob?.cancel()
        loadJob = vmScope.launch {
            when (kind) {
                CollectionKind.PLAYLIST, CollectionKind.CHART -> loadPlaylistInternal(force)
                CollectionKind.ALBUM -> {
                    val result = retrying { loadAlbumRequest(id) }
                    result.exceptionOrNull()?.let { loadError.value = it.message ?: "加载失败" }
                }
                CollectionKind.ARTIST -> loadArtistInternal()
                CollectionKind.DAILY -> {
                    if (id == 0L) {
                        loadDailyInternal()
                    } else {
                        loadError.value = "暂不支持该每日推荐"
                    }
                }
                CollectionKind.RADIO -> loadError.value = "暂不支持"
            }
        }
    }

    private suspend fun loadPlaylistInternal(force: Boolean) {
        playlistLoadFinished.value = false
        try {
            val isLibraryPlaylist = musicStateFlow.value.playlists.any { it.id == id }
            if (isLibraryPlaylist) {
                val storeResult = retrying { loadPlaylistRequest(id) }
                storeResult.onFailure { error ->
                    if (musicStateFlow.value.playlistTracks[id].isNullOrEmpty()) {
                        loadError.value = error.message ?: "加载失败"
                    }
                }
            } else {
                val homeResult = retrying { loadHomeDetailRequest(id, force) }
                homeResult.onFailure { error ->
                    if (homeStateFlow.value.cachedDetails[id] == null) {
                        loadError.value = error.message ?: "加载失败"
                    }
                }
            }
        } finally {
            // WHY: a cancelled load (superseded by load()) must not mark the fresh load finished
            if (currentCoroutineContext().isActive) {
                playlistLoadFinished.value = true
            }
        }
    }

    private suspend fun loadArtistInternal() {
        vmScope.launch {
            val result = retrying { artistBiographyRequest(id, credentialProvider()) }
            result.onSuccess { biographyText.value = it }
        }
        val detail = retrying { loadArtistRequest(id) }
        val songs = retrying { loadArtistSongsRequest(id) }
        val failure = detail.exceptionOrNull() ?: songs.exceptionOrNull()
        if (failure != null && artistStateFlow.value.details[id] == null) {
            loadError.value = failure.message ?: "加载失败"
        }
    }

    private enum class DailyOutcome { SUCCESS, AUTH_REQUIRED, FAILED }

    private suspend fun loadDailyInternal(): DailyOutcome {
        if (dailyBusyState.value) return DailyOutcome.FAILED
        dailyBusyState.value = true
        try {
            val credential = credentialProvider()
            if (credential == null) {
                _authRequired.tryEmit(Unit)
                dailyError.value = "请先登录网易云音乐"
                return DailyOutcome.AUTH_REQUIRED
            }
            val tracks = dailyRecommendationsRequest(credential)
            dailyTracks.value = tracks
            dailyError.value = null
            return DailyOutcome.SUCCESS
        } catch (error: CancellationException) {
            throw error
        } catch (error: DomainError.AuthenticationRequired) {
            _authRequired.tryEmit(Unit)
            dailyError.value = "请先登录网易云音乐"
            return DailyOutcome.AUTH_REQUIRED
        } catch (error: Exception) { // githooks:ignore bare-catch daily failures surface as section errors
            dailyError.value = error.message?.takeIf { it.isNotBlank() } ?: "加载失败"
            return DailyOutcome.FAILED
        } finally {
            dailyBusyState.value = false
        }
    }

    private fun maybeLoadAlbumSections() {
        if (kind != CollectionKind.ALBUM) return
        val artist = artistStateFlow.value
        val tracks = artist.albums[id]?.tracks
        if (tracks != null && !similarRequested) {
            similarRequested = true
            recommendationTracks = tracks.map { it.toCirroSong() }
            loadSimilarSongs()
        }
        val primaryArtistId = artist.albums[id]?.album?.artists?.firstOrNull()?.id ?: 0L
        if (primaryArtistId > 0L && primaryArtistId !in artist.releases &&
            moreWorksArtistId != primaryArtistId
        ) {
            moreWorksArtistId = primaryArtistId
            vmScope.launch {
                try {
                    loadArtistRequest(primaryArtistId)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) { // githooks:ignore bare-catch more-works failures keep the section loading
                }
            }
        }
    }

    private fun isFavoritesPlaylist(): Boolean {
        musicStateFlow.value.playlists.firstOrNull { it.id == id }?.let { return it.isFavorites }
        return homeStateFlow.value.cachedDetails[id]?.playlist?.isFavorites == true
    }

    @Suppress("UNCHECKED_CAST")
    private fun project(
        music: MusicState,
        home: HomeState,
        artist: ArtistState,
        daily: List<Track>?,
        biography: String,
        similarAlbums: Section<List<CollectionInfo>>,
        error: String?,
        dailyErr: String?,
        subscribed: Boolean?,
        subBusy: Boolean,
        loadingMore: Boolean,
        dailyBusy: Boolean,
        dailyRefreshed: Boolean,
        playlistLoadFinished: Boolean,
    ): UiState {
        val likedIds = music.likedIds + music.favoritesTrackIds.toSet()
        val base = UiState(
            likedIds = likedIds,
            loadingMore = loadingMore,
            subBusy = subBusy,
            dailyRefreshBusy = dailyBusy,
            dailyRefreshed = dailyRefreshed,
            similarAlbums = similarAlbums,
        )
        return when (kind) {
            CollectionKind.PLAYLIST, CollectionKind.CHART -> {
                val chart = kind == CollectionKind.CHART
                val summary = music.playlists.firstOrNull { it.id == id }
                val storeTracks = music.playlistTracks[id]?.mapNotNull { music.tracks[it] }.orEmpty()
                val homeDetail = home.cachedDetails[id]
                val playlist = homeDetail?.playlist ?: summary
                val favorites = summary?.isFavorites ?: homeDetail?.playlist?.isFavorites ?: false
                val isChart = chart || playlist?.isOfficialChart == true
                val hasMore = when {
                    storeTracks.isNotEmpty() -> id in music.morePlaylistIds
                    homeDetail != null -> !homeDetail.isComplete
                    else -> id in music.morePlaylistIds
                }
                val info = playlist?.let { domain ->
                    CollectionInfo(
                        kind = if (isChart) CollectionKind.CHART else CollectionKind.PLAYLIST,
                        id = domain.id,
                        title = domain.title,
                        author = domain.creator,
                        description = domain.description.orEmpty(),
                        cover = if (isChart) {
                            storeTracks.firstOrNull { !it.artworkUrl.isNullOrEmpty() }?.artworkUrl
                                ?: homeDetail?.displayArtworkUrl(isChart = true)
                                ?: domain.artworkUrl.orEmpty()
                        } else {
                            domain.artworkUrl.orEmpty()
                        },
                        updateTimeMs = domain.updateTimeMs ?: 0L,
                        trackCount = domain.trackCount,
                        subscribed = subscribed ?: favorites ||
                            (summary?.isSubscribed ?: domain.isSubscribed) == true,
                    )
                }
                // WHY: playlistErrors is written by the never-throwing store load; projecting it while retries run flashes a failure that self-heals
                val songsError = (if (playlistLoadFinished) music.playlistErrors[id] else null) ?: error
                base.copy(
                    isFavorites = favorites,
                    hasMore = hasMore,
                    info = when {
                        info != null -> Section.Ready(info)
                        songsError != null -> Section.Failed(songsError)
                        else -> Section.Loading
                    },
                    songs = when {
                        storeTracks.isNotEmpty() -> Section.Ready(storeTracks.map { it.toCirroSong() })
                        homeDetail != null -> Section.Ready(homeDetail.tracks.map { it.toCirroSong() })
                        songsError != null -> Section.Failed(songsError)
                        else -> Section.Loading
                    },
                )
            }
            CollectionKind.ALBUM -> {
                val detail = artist.albums[id]
                val info = detail?.toCirroCollectionDetail(artist.isAlbumSubscribed(id))?.info
                val primaryArtistId = detail?.album?.artists?.firstOrNull()?.id ?: 0L
                val releases = artist.releases[primaryArtistId]
                base.copy(
                    info = when {
                        info != null -> Section.Ready(info)
                        error != null -> Section.Failed(error)
                        else -> Section.Loading
                    },
                    songs = when {
                        detail != null -> Section.Ready(detail.tracks.map { it.toCirroSong() })
                        error != null && info == null -> Section.Failed(error)
                        else -> Section.Loading
                    },
                    moreWorks = when {
                        primaryArtistId <= 0L && detail != null -> Section.Ready(emptyList())
                        releases != null -> Section.Ready(
                            otherArtistAlbums(
                                releases.map { it.toCirroCollectionInfo(artist.isAlbumSubscribed(it.id)) },
                                id,
                            ),
                        )
                        else -> Section.Loading
                    },
                )
            }
            CollectionKind.ARTIST -> {
                val detail = artist.details[id]
                val info = detail?.toCirroCollectionDetail(artist.isArtistSubscribed(id))?.info
                val releasesError = artist.errors[ArtistDetailPart.RELEASES.key(id)]
                base.copy(
                    info = when {
                        info != null -> Section.Ready(info)
                        error != null -> Section.Failed(error)
                        else -> Section.Loading
                    },
                    songs = when {
                        detail != null -> Section.Ready(detail.tracks.map { it.toCirroSong() })
                        error != null && info == null -> Section.Failed(error)
                        else -> Section.Loading
                    },
                    biography = biography.ifBlank { detail?.biography.orEmpty() },
                    artistAlbums = when {
                        artist.releases[id] != null -> Section.Ready(
                            artist.releases[id].orEmpty().map {
                                it.toCirroCollectionInfo(artist.isAlbumSubscribed(it.id))
                            },
                        )
                        releasesError != null -> Section.Failed(releasesError)
                        else -> Section.Loading
                    },
                    similarArtists = when {
                        artist.similar[id] != null -> Section.Ready(
                            artist.similar[id].orEmpty().map {
                                it.toCirroCollectionInfo(artist.isArtistSubscribed(it.id))
                            },
                        )
                        else -> Section.Loading
                    },
                )
            }
            CollectionKind.DAILY -> {
                val info = daily?.let { tracks ->
                    CollectionInfo(
                        kind = CollectionKind.DAILY,
                        id = 0L,
                        title = "每日推荐",
                        trackCount = tracks.size,
                    )
                }
                base.copy(
                    info = when {
                        info != null -> Section.Ready(info)
                        dailyErr != null -> Section.Failed(dailyErr)
                        error != null -> Section.Failed(error)
                        else -> Section.Loading
                    },
                    songs = when {
                        daily != null -> Section.Ready(daily.map { it.toCirroSong() })
                        dailyErr != null -> Section.Failed(dailyErr)
                        else -> Section.Loading
                    },
                )
            }
            CollectionKind.RADIO -> base.copy(
                info = Section.Failed(error ?: "暂不支持"),
                songs = Section.Failed(error ?: "暂不支持"),
            )
        }
    }

    private suspend fun <T> retrying(block: suspend () -> T): Result<T> {
        var attempt = 1
        while (true) {
            try {
                return Result.success(block())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) { // githooks:ignore bare-catch read failures retry then surface
                if (attempt >= LoadAttempts) return Result.failure(error)
                retryDelay(LoadRetryBaseDelayMs * attempt)
                attempt++
            }
        }
    }
}

class ArtistShelfViewModel(
    private val artistStateFlow: StateFlow<ArtistState>,
    private val loadArtistRequest: suspend (Long) -> Unit,
    private val loadArtistSongsRequest: suspend (Long) -> Unit,
    private val artistId: Long,
    private val section: ArtistShelfSection,
    private val scope: CoroutineScope,
) : ViewModel() {

    constructor(
        artistStore: NeteaseArtistStore,
        artistId: Long,
        section: ArtistShelfSection,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        artistStateFlow = artistStore.state,
        loadArtistRequest = { artistStore.loadArtist(it) },
        loadArtistSongsRequest = { artistStore.loadArtistSongs(it) },
        artistId = artistId,
        section = section,
        scope = scope,
    )

    data class UiState(
        val songs: Section<List<Song>> = Section.Loading,
        val albums: Section<List<CollectionInfo>> = Section.Loading,
    )

    private val vmJob = SupervisorJob(scope.coroutineContext[Job])
    private val vmScope = CoroutineScope(scope.coroutineContext + vmJob)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _authRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val authRequired: SharedFlow<Unit> = _authRequired.asSharedFlow()

    init {
        vmScope.launch {
            artistStateFlow.collect { artist ->
                _state.value = UiState(
                    songs = when {
                        artist.details[artistId] != null -> Section.Ready(
                            artist.details[artistId]?.tracks.orEmpty().map { it.toCirroSong() },
                        )
                        artist.errors[ArtistDetailPart.PROFILE.key(artistId)] != null ->
                            Section.Failed(artist.errors[ArtistDetailPart.PROFILE.key(artistId)].orEmpty())
                        else -> Section.Loading
                    },
                    albums = when {
                        artist.releases[artistId] != null -> Section.Ready(
                            artist.releases[artistId].orEmpty().map {
                                it.toCirroCollectionInfo(artist.isAlbumSubscribed(it.id))
                            },
                        )
                        artist.errors[ArtistDetailPart.RELEASES.key(artistId)] != null ->
                            Section.Failed(artist.errors[ArtistDetailPart.RELEASES.key(artistId)].orEmpty())
                        else -> Section.Loading
                    },
                )
            }
        }
        load()
    }

    fun load() {
        vmScope.launch {
            try {
                loadArtistRequest(artistId)
                if (section == ArtistShelfSection.SONGS) {
                    loadArtistSongsRequest(artistId)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DomainError.AuthenticationRequired) {
                _authRequired.tryEmit(Unit)
            } catch (error: Exception) { // githooks:ignore bare-catch load failures surface through store errors
            }
        }
    }

    fun close() {
        vmJob.cancel()
    }

    override fun onCleared() {
        close()
    }
}
