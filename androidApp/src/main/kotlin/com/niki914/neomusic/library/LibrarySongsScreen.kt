package com.niki914.neomusic.library

import android.content.Intent
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.data.LibrarySortPage
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.hasPendingInserts
import com.niki914.neomusic.detail.rememberCollectionSongSearchResults
import com.niki914.neomusic.home.LoginCard
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.ItemPosition
import com.niki914.neomusic.ui.ListSearchFieldHeight
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.PageBackButton
import com.niki914.neomusic.ui.PlaybackButtons
import com.niki914.neomusic.ui.SongMenuContent
import com.niki914.neomusic.ui.StatusText
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.TrackRow
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.niki914.neomusic.ui.resolvePosition
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.nevoit.material.core.component.BottomPopupMenuScope
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.tokens.Springs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun BoxScope.LibrarySongsRoute(
    viewModel: LibraryViewModel,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onBack: () -> Unit,
    onOpenCollection: OpenCollection,
    onAddToPlaylist: (Song) -> Unit = {},
    onOpenCredits: (Song) -> Unit = {},
    onOpenLogin: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        viewModel.ensureLikedSongsLoaded()
    }
    val songs = state.librarySongs
    val currentSongId by remember(connection) {
        connection.state.map { it.song?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val queueActions by remember(connection) {
        connection.queue.map { it.entries.isNotEmpty() to it.hasPendingInserts }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false to false)
    val source = remember { QueueSource(title = "歌曲") }
    val subTitle = if (songs.isNotEmpty()) "${songs.size} 首" else null
    val listState = rememberLazyListState()
    val userId = (state.session as? Session.LoggedIn)?.profile?.userId
    val search = rememberLibrarySearch(
        userId, state.restored && state.session != Session.LoggedOut, listState,
    )
    val searchResult = rememberCollectionSongSearchResults(songs, search.query)
    val matches = if (search.query.isNotBlank()) searchResult?.matches.orEmpty() else null
    val songCount = matches?.size ?: songs.size
    val playbackSongs = remember(songs, search.query, searchResult) {
        if (search.query.isBlank()) songs
        else searchResult?.takeIf { it.query == search.query }?.matches?.map { it.value }.orEmpty()
    }

    val shadeHeight = TopShadeContentHeight + if (search.floating) 12.dp + ListSearchFieldHeight else 0.dp
    val shadeAlpha = rememberTopShadeAlpha(listState)
    VerticalStack(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .onGloballyPositioned(search.onListPositioned)
            .background(MaterialTheme.colors.pageBackground)
            .xiaomiListTopBlur(shadeHeight = shadeHeight) { shadeAlpha.value },
    ) {
        if (search.floating) item(key = "search-header-space") {
            Spacer(
                Modifier
                    .animateItem(tween(200), Springs.crisp(), tween(200))
                    .statusBarsPadding()
                    .height(72.dp)
            )
        } else item(key = "title") {
            PageHeader(
                title = "歌曲",
                subTitle = subTitle,
                modifier = Modifier
                    .animateItem(tween(200), Springs.crisp(), tween(200))
                    .padding(horizontal = 12.dp)
            )
        }
        if (state.session == Session.LoggedOut) {
            item(key = "login") { LoginCard(onOpenLogin, Modifier.padding(horizontal = 12.dp)) }
        } else if (!state.restored) {
            item(key = "loading") {
                StatusText(if (state.session == Session.Offline) "恢复登录后加载资料库" else "正在加载资料库…")
            }
        } else {
            item(key = "search") {
                LibrarySearchInline(
                    search,
                    Modifier.animateItem(tween(200), Springs.crisp(), tween(200))
                        .padding(horizontal = 12.dp),
                )
            }
            item(key = "play") {
                Column(
                    Modifier
                        .animateItem(tween(200), Springs.crisp(), tween(200))
                        .padding(horizontal = 12.dp)
                ) {
                    PlaybackButtons(
                        enabled = true,
                        onPlay = { connection.playSongs(playbackSongs, 0, source) },
                        onShuffle = {
                            connection.playSongs(playbackSongs, 0, source, shuffle = true)
                        },
                    )
                    VGap(24.dp)
                }
            }
            if (state.error != null) item(key = "error") {
                LoadFailure({ viewModel.refresh() }, Modifier.padding(horizontal = 12.dp))
            }
            if (songs.isEmpty()) item(key = "empty") {
                StatusText(if (state.isLoading) "正在加载歌曲…" else "暂无歌曲")
            }
            items(
                count = songCount,
                key = { index -> matches?.get(index)?.value?.id ?: songs[index].id },
            ) { index ->
                val match = matches?.get(index)
                val song = match?.value ?: songs[index]
                val originalIndex = match?.index ?: index
                LibrarySongRow(
                    song = song,
                    source = source,
                    connection = connection,
                    analysisStore = analysisStore,
                    position = resolvePosition(songCount, index),
                    isPlaying = currentSongId == song.id,
                    liked = song.id in state.likedIds,
                    queueActions = queueActions,
                    onPlay = { connection.playSongs(songs, originalIndex, source) },
                    onToggleLike = { viewModel.toggleLike(song) },
                    onAddToPlaylist = { onAddToPlaylist(song) },
                    onOpenCollection = onOpenCollection,
                    onOpenCredits = onOpenCredits,
                    modifier = Modifier.animateItem(tween(200), Springs.crisp(), tween(200)),
                )
                if (index < songCount - 1) VGap(4.dp)
            }
        }
    }
    TopShade(
        color = MaterialTheme.colors.pageBackground,
        alpha = { shadeAlpha.value },
        modifier = Modifier.height(shadeHeight),
    )
    LibrarySearchOverlay(search)
    BottomShade(color = MaterialTheme.colors.pageBackground)
    PageBackButton({ if (search.active) search.close() else onBack() }, label = "返回资料库")
    LibrarySortButton(
        LibrarySortPage.Songs,
        state.sortModes.getValue(LibrarySortPage.Songs),
    ) { sort -> viewModel.setSort(LibrarySortPage.Songs, sort) }
}

@Composable
internal fun LibrarySongRow(
    song: Song,
    source: QueueSource,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    position: ItemPosition,
    isPlaying: Boolean,
    liked: Boolean,
    queueActions: Pair<Boolean, Boolean>,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenCollection: OpenCollection,
    onOpenCredits: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    TrackRow(
        song = song,
        backgroundColor = MaterialTheme.colors.cardBackground,
        showArtist = true,
        index = null,
        position = position,
        isPlaying = isPlaying,
        connection = connection,
        analysisStore = analysisStore,
        content = MaterialTheme.colors.content,
        contentVariant = MaterialTheme.colors.contentVariant,
        starColor = MaterialTheme.colors.primary,
        isLiked = liked,
        onClick = onPlay,
        menuContent = {
            LibrarySongMenuContent(
                song = song,
                source = source,
                connection = connection,
                liked = liked,
                queueActions = queueActions,
                onPlay = onPlay,
                onToggleLike = onToggleLike,
                onAddToPlaylist = onAddToPlaylist,
                onOpenCollection = onOpenCollection,
                onOpenCredits = onOpenCredits,
            )
        },
        modifier = modifier,
    )
}

@Composable
internal fun BottomPopupMenuScope.LibrarySongMenuContent(
    song: Song,
    source: QueueSource,
    connection: PlaybackConnection,
    liked: Boolean,
    queueActions: Pair<Boolean, Boolean>,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenCollection: OpenCollection,
    onOpenCredits: (Song) -> Unit,
) {
    val context = LocalContext.current
    SongMenuContent(
        song = song,
        likeState = PlayerLikeUiState(songId = song.id, liked = liked, busy = false),
        onToggleLike = onToggleLike,
        onShare = {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(
                    Intent.EXTRA_TEXT,
                    "${song.name} - ${song.artistText}\nhttps://music.163.com/song?id=${song.id}"
                )
            }
            context.startActivity(Intent.createChooser(intent, "分享歌曲"))
        },
        onAddToPlaylist = onAddToPlaylist,
        onOpenAlbum = { albumId, name ->
            onOpenCollection(
                CollectionKind.ALBUM,
                albumId,
                name,
                song.cover,
                "",
                song.albumExplicit,
            )
        },
        onOpenArtist = { id, name ->
            onOpenCollection(
                CollectionKind.ARTIST,
                id,
                name,
                "",
                "热门歌曲",
                false,
            )
        },
        onOpenCredits = onOpenCredits,
        canInsertQueue = queueActions.first,
        hasInsertQueue = queueActions.second,
        onPlay = onPlay,
        onAddNext = { connection.addNext(song, source) },
        onAddToInsertQueue = { connection.addToInsertQueue(song, source) },
    )
}
