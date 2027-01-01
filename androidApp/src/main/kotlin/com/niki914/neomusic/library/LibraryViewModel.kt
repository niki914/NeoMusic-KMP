package com.niki914.neomusic.library

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.data.LibrarySort
import com.niki914.neomusic.data.LibrarySortField
import com.niki914.neomusic.data.LibrarySortPage
import com.niki914.neomusic.data.LibrarySortPreferences
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.Playlist
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.sortedByLibraryName
import com.niki914.neomusic.domain.model.Album as DomainAlbum
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.Playlist as DomainPlaylist
import com.niki914.neomusic.domain.model.PlaylistChange
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.TrackChange
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import com.niki914.neomusic.feature.artist.ArtistIntent
import com.niki914.neomusic.feature.artist.ArtistState
import com.niki914.neomusic.feature.artist.NeteaseArtistStore
import com.niki914.neomusic.feature.music.MusicIntent
import com.niki914.neomusic.feature.music.MusicState
import com.niki914.neomusic.feature.music.NeteaseMusicStore
import com.niki914.neomusic.mapper.toCirroPlaylist
import com.niki914.neomusic.mapper.toCirroSession
import com.niki914.neomusic.mapper.toCirroSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class LibraryUiState(
    val session: Session = Session.Unknown,
    val restored: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null,
    val likedPlaylist: Playlist? = null,
    val likedSongs: List<Song> = emptyList(),
    val createdPlaylists: List<Playlist> = emptyList(),
    val subscribedPlaylists: List<Playlist> = emptyList(),
    val allPlaylists: List<Playlist> = emptyList(),
    val subscribedAlbums: List<CollectionInfo> = emptyList(),
    val subscribedArtists: List<CollectionInfo> = emptyList(),
    val recentAlbums: List<CollectionInfo> = emptyList(),
    val librarySongs: List<Song> = emptyList(),
    val likedIds: Set<Long> = emptySet(),
    val sortModes: Map<LibrarySortPage, LibrarySort> = LibrarySortPage.entries.associateWith { LibrarySort() },
)

class LibraryViewModel(
    private val accountStateFlow: StateFlow<AccountState>,
    private val musicStateFlow: StateFlow<MusicState>,
    private val artistStateFlow: StateFlow<ArtistState>,
    private val sortPreferences: LibrarySortPreferences,
    private val dispatchMusic: (MusicIntent) -> Unit,
    private val dispatchArtist: (ArtistIntent) -> Unit,
    private val setLikedRequest: suspend (Long, Boolean, Track?) -> Unit,
    private val setPlaylistSubscribedRequest: suspend (Long, Boolean) -> Unit,
    private val setAlbumSubscribedRequest: suspend (Long, Boolean) -> Unit,
    private val setArtistSubscribedRequest: suspend (Long, Boolean) -> Unit,
    private val createPlaylistRequest: suspend (String, Boolean, String) -> Long,
    private val changePlaylistRequest: suspend (Long, PlaylistChange) -> Unit,
    private val albumAddedAtMs: (Long) -> Long?,
    private val scope: CoroutineScope,
) : ViewModel() {

    constructor(
        accountStore: NeteaseAccountStore,
        musicStore: NeteaseMusicStore,
        artistStore: NeteaseArtistStore,
        sortPreferences: LibrarySortPreferences,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        accountStateFlow = accountStore.state,
        musicStateFlow = musicStore.state,
        artistStateFlow = artistStore.state,
        sortPreferences = sortPreferences,
        dispatchMusic = { musicStore.dispatch(it) },
        dispatchArtist = { artistStore.dispatch(it) },
        setLikedRequest = { trackId, liked, track -> musicStore.setLiked(trackId, liked, track) },
        setPlaylistSubscribedRequest = { id, subscribed -> musicStore.setPlaylistSubscribed(id, subscribed) },
        setAlbumSubscribedRequest = { id, subscribed -> artistStore.setAlbumSubscribed(id, subscribed) },
        setArtistSubscribedRequest = { id, subscribed -> artistStore.setArtistSubscribed(id, subscribed) },
        createPlaylistRequest = { name, isPublic, creatorName ->
            musicStore.createAccountPlaylist(name, isPublic, creatorName)
        },
        changePlaylistRequest = { playlistId, change -> musicStore.changeAccountPlaylist(playlistId, change) },
        albumAddedAtMs = { artistStore.albumAddedAtMs(it) },
        scope = scope,
    )

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _authRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val authRequired: SharedFlow<Unit> = _authRequired.asSharedFlow()

    init {
        scope.launch {
            combine(
                accountStateFlow,
                musicStateFlow,
                artistStateFlow,
                sortPreferences.sorts,
            ) { account, music, artist, sorts ->
                project(account, music, artist, sorts)
            }.collect { _uiState.value = it }
        }
    }

    fun refresh(force: Boolean = false) {
        dispatchMusic(MusicIntent.Refresh(force))
        dispatchArtist(ArtistIntent.Refresh(force))
    }

    fun ensureLikedSongsLoaded() {
        dispatchMusic(MusicIntent.LoadFavorites(force = false))
    }

    fun setSort(page: LibrarySortPage, sort: LibrarySort) {
        sortPreferences.setLibrarySort(page, sort)
    }

    fun requireLogin() {
        if (isLoggedOut()) _authRequired.tryEmit(Unit)
    }

    private fun isLoggedOut(): Boolean =
        accountStateFlow.value.toCirroSession() == Session.LoggedOut

    private fun handleWriteFailure(error: Exception, fallback: String) {
        if (error is DomainError.AuthenticationRequired) {
            _authRequired.tryEmit(Unit)
        } else {
            _messages.tryEmit(error.message?.takeIf { it.isNotBlank() } ?: fallback)
        }
    }

    fun toggleLike(song: Song) {
        if (isLoggedOut()) {
            _authRequired.tryEmit(Unit)
            return
        }
        val liked = song.id !in _uiState.value.likedIds
        val track = musicStateFlow.value.tracks[song.id]
        scope.launch {
            try {
                setLikedRequest(song.id, liked, track)
                _messages.tryEmit(if (liked) "已喜爱" else "已取消喜爱")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) { // githooks:ignore bare-catch like failures surface as messages
                handleWriteFailure(error, "操作失败，请重试")
            }
        }
    }

    fun togglePlaylistSubscribed(id: Long) {
        if (isLoggedOut()) {
            _authRequired.tryEmit(Unit)
            return
        }
        val subscribed = isPlaylistSubscribed(id)
        scope.launch {
            try {
                setPlaylistSubscribedRequest(id, !subscribed)
                _messages.tryEmit(if (subscribed) "已取消收藏播放列表" else "已收藏播放列表")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) { // githooks:ignore bare-catch subscribe failures surface as messages
                handleWriteFailure(error, "操作失败，请重试")
            }
        }
    }

    fun toggleAlbumSubscribed(id: Long) {
        if (isLoggedOut()) {
            _authRequired.tryEmit(Unit)
            return
        }
        val subscribed = artistStateFlow.value.isAlbumSubscribed(id)
        scope.launch {
            try {
                setAlbumSubscribedRequest(id, !subscribed)
                _messages.tryEmit(if (subscribed) "已取消收藏专辑" else "已收藏专辑")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) { // githooks:ignore bare-catch subscribe failures surface as messages
                handleWriteFailure(error, "操作失败，请重试")
            }
        }
    }

    fun toggleArtistSubscribed(id: Long) {
        if (isLoggedOut()) {
            _authRequired.tryEmit(Unit)
            return
        }
        val subscribed = artistStateFlow.value.isArtistSubscribed(id)
        scope.launch {
            try {
                setArtistSubscribedRequest(id, !subscribed)
                _messages.tryEmit(if (subscribed) "已取消关注艺人" else "已关注艺人")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) { // githooks:ignore bare-catch subscribe failures surface as messages
                handleWriteFailure(error, "操作失败，请重试")
            }
        }
    }

    suspend fun createPlaylist(name: String, isPublic: Boolean): Result<Long> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            val error = IllegalArgumentException("播放列表名称不能为空")
            _messages.tryEmit("播放列表名称不能为空")
            return Result.failure(error)
        }
        if (isLoggedOut()) {
            _authRequired.tryEmit(Unit)
            return Result.failure(DomainError.AuthenticationRequired)
        }
        return try {
            val creatorName = accountStateFlow.value.profile?.nickname.orEmpty()
            val id = createPlaylistRequest(trimmed, isPublic, creatorName)
            _messages.tryEmit("已新建播放列表")
            Result.success(id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) { // githooks:ignore bare-catch create failures surface as messages
            handleWriteFailure(error, "新建播放列表失败，请重试")
            Result.failure(error)
        }
    }

    suspend fun addSongToPlaylist(playlistId: Long, song: Song): Result<Unit> {
        if (isLoggedOut()) {
            _authRequired.tryEmit(Unit)
            return Result.failure(DomainError.AuthenticationRequired)
        }
        return try {
            changePlaylistRequest(
                playlistId,
                PlaylistChange.Tracks(TrackChange.Prepend(listOf(song.id))),
            )
            _messages.tryEmit("已添加到播放列表")
            Result.success(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) { // githooks:ignore bare-catch add failures surface as messages
            handleWriteFailure(error, "添加到播放列表失败，请重试")
            Result.failure(error)
        }
    }

    fun addSongToPlaylistAsync(playlistId: Long, song: Song) {
        scope.launch {
            addSongToPlaylist(playlistId, song)
        }
    }

    fun createPlaylistAndAddSongAsync(name: String, song: Song, isPublic: Boolean = true) {
        scope.launch {
            createPlaylist(name, isPublic).onSuccess { playlistId ->
                addSongToPlaylist(playlistId, song)
            }
        }
    }

    private fun isPlaylistSubscribed(id: Long): Boolean {
        val music = musicStateFlow.value
        val playlist = music.playlists.firstOrNull { it.id == id } ?: return false
        val userId = accountStateFlow.value.profile?.userId?.takeIf { it > 0L } ?: music.userId
        return playlist.isSubscribed
            ?: (userId != null && playlist.creatorId != userId && !playlist.isFavorites)
    }

    private fun project(
        account: AccountState,
        music: MusicState,
        artist: ArtistState,
        sorts: Map<LibrarySortPage, LibrarySort>,
    ): LibraryUiState {
        val userId = account.profile?.userId?.takeIf { it > 0L } ?: music.userId ?: artist.userId
        val likedIds = music.likedIds + music.favoritesTrackIds.toSet()
        val likedSongs = music.favoritesTrackIds.mapNotNull { music.tracks[it] }
            .map { it.toCirroSong() }
        val playlistSort = sorts[LibrarySortPage.Playlists] ?: LibrarySort()
        fun sortedPlaylists(playlists: List<DomainPlaylist>): List<Playlist> =
            playlists.sortedDomainPlaylists(playlistSort).map { it.toCirroPlaylist() }
        val created = if (userId == null) {
            emptyList()
        } else {
            music.playlists.filter { it.creatorId == userId && !it.isFavorites }
        }
        val subscribed = if (userId == null) {
            emptyList()
        } else {
            music.playlists.filter { it.creatorId != userId && !it.isFavorites }
        }
        val albumSort = sorts[LibrarySortPage.Albums] ?: LibrarySort()
        val sortedAlbums = artist.subscribedAlbums.sortedDomainAlbums(albumSort)
        val songSort = sorts[LibrarySortPage.Songs] ?: LibrarySort()
        val librarySongs = (likedSongs + music.tracks.values.map { it.toCirroSong() })
            .distinctBy { it.id }
            .sortedSongs(songSort, music.likedAtMs)
        return LibraryUiState(
            session = account.toCirroSession(),
            restored = account.hasRestored || music.restored,
            isLoading = music.isLoading,
            error = music.error ?: account.error,
            likedPlaylist = music.playlists.firstOrNull { it.isFavorites }?.toCirroPlaylist(),
            likedSongs = likedSongs,
            createdPlaylists = sortedPlaylists(created),
            subscribedPlaylists = sortedPlaylists(subscribed),
            allPlaylists = sortedPlaylists(music.playlists.filter { !it.isFavorites }),
            subscribedAlbums = sortedAlbums.map { it.toLibraryCollectionInfo(subscribed = true) },
            subscribedArtists = artist.subscribedArtists.map { it.toLibraryCollectionInfo() },
            recentAlbums = recentAlbums(likedSongs, music.likedAtMs, artist.subscribedAlbums),
            librarySongs = librarySongs,
            likedIds = likedIds,
            sortModes = sorts,
        )
    }

    private fun List<DomainPlaylist>.sortedDomainPlaylists(sort: LibrarySort): List<DomainPlaylist> =
        when (sort.field) {
            LibrarySortField.AddedTime ->
                if (sort.descending) {
                    sortedByDescending { it.createTimeMs ?: it.updateTimeMs ?: 0L }
                } else {
                    sortedBy { it.createTimeMs ?: it.updateTimeMs ?: 0L }
                }
            LibrarySortField.Artist -> sortedByLibraryName(sort.descending) { it.creator }
            else -> sortedByLibraryName(sort.descending) { it.title }
        }

    private fun List<DomainAlbum>.sortedDomainAlbums(sort: LibrarySort): List<DomainAlbum> =
        when (sort.field) {
            LibrarySortField.AddedTime ->
                if (sort.descending) {
                    sortedByDescending { albumAddedAtMsForSort(it) }
                } else {
                    sortedBy { albumAddedAtMsForSort(it) }
                }
            LibrarySortField.Artist -> sortedByLibraryName(sort.descending) { it.artist }
            else -> sortedByLibraryName(sort.descending) { it.title }
        }

    private fun albumAddedAtMsForSort(album: DomainAlbum): Long =
        albumAddedAtMs(album.id) ?: album.publishTimeMs ?: 0L

    private fun List<Song>.sortedSongs(sort: LibrarySort, likedAtMs: Map<Long, Long>): List<Song> =
        when (sort.field) {
            LibrarySortField.Name -> sortedByLibraryName(sort.descending) { it.name }
            LibrarySortField.Artist -> sortedByLibraryName(sort.descending) { it.artistText }
            LibrarySortField.Album -> sortedByLibraryName(sort.descending) { it.album }
            LibrarySortField.AddedTime -> sortedWith { first, second ->
                val a = likedAtMs[first.id]
                val b = likedAtMs[second.id]
                when {
                    a == null -> if (b == null) 0 else 1
                    b == null -> -1
                    sort.descending -> b.compareTo(a)
                    else -> a.compareTo(b)
                }
            }
        }

    private fun recentAlbums(
        likedSongs: List<Song>,
        likedAtMs: Map<Long, Long>,
        subscribedAlbums: List<DomainAlbum>,
    ): List<CollectionInfo> {
        val result = linkedMapOf<Long, Pair<CollectionInfo, Long>>()
        likedSongs.filter { it.albumId > 0L }.groupBy { it.albumId }.forEach { (albumId, songs) ->
            val first = songs.first()
            result[albumId] = CollectionInfo(
                kind = CollectionKind.ALBUM,
                id = albumId,
                title = first.album,
                author = first.artistText,
                cover = first.cover,
                trackCount = songs.size,
                artistIds = first.artistIds,
                artistNames = first.artists,
            ) to songs.maxOf { likedAtMs[it.id] ?: 0L }
        }
        subscribedAlbums.forEach { album ->
            val time = maxOf(albumAddedAtMsForSort(album), result[album.id]?.second ?: 0L)
            result[album.id] = album.toLibraryCollectionInfo(subscribed = true) to time
        }
        return result.values.sortedByDescending { it.second }.map { it.first }
    }

    private fun DomainAlbum.toLibraryCollectionInfo(subscribed: Boolean): CollectionInfo =
        CollectionInfo(
            kind = CollectionKind.ALBUM,
            id = id,
            title = title,
            author = artist,
            cover = artworkUrl.orEmpty(),
            updateTimeMs = publishTimeMs ?: 0L,
            trackCount = trackCount,
            subscribed = subscribed,
            albumType = type,
            primaryArtistId = artists?.firstOrNull()?.id ?: 0L,
            primaryArtistName = artists?.firstOrNull()?.name ?: artist,
            artistNames = artists?.map { it.name }.orEmpty(),
            artistIds = artists?.map { it.id }.orEmpty(),
        )

    private fun ArtistRef.toLibraryCollectionInfo(): CollectionInfo = CollectionInfo(
        kind = CollectionKind.ARTIST,
        id = id,
        title = name,
        cover = artworkUrl.orEmpty(),
        subscribed = true,
    )
}
