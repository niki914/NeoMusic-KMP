package com.niki914.neomusic.detail

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.home.dataOrNull
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.LoadingMore
import com.nevoit.material.core.component.SegmentedControl
import com.nevoit.material.core.component.VGap
import com.nevoit.material.navigation.LocalPageTransitionState
import com.nevoit.material.theme.MaterialTheme

@Composable
fun BoxScope.DisplayPageRoute(
    viewModel: DisplayPageViewModel,
    pageKey: String,
    titleHint: String,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onOpenCollection: OpenCollection,
    onBack: () -> Unit,
    onOpenCard: OpenCollectionFromCaller? = null,
    palette: CoverPalette? = null,
    onOpenAlbum: (Long, String) -> Unit = { albumId, name ->
        onOpenCollection(CollectionKind.ALBUM, albumId, name, "", "", false)
    },
    onOpenArtist: (Long, String) -> Unit = { artistId, name ->
        onOpenCollection(CollectionKind.ARTIST, artistId, name, "", "热门歌曲", false)
    },
    onOpenCredits: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit = {},
    likeStateFor: (Song) -> PlayerLikeUiState = { song -> PlayerLikeUiState(songId = song.id, liked = null) },
    onToggleLike: (Song) -> Unit = {},
    onOpenLogin: () -> Unit = {},
    backLabel: String = "返回",
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val page = state.page
    val transition = LocalPageTransitionState.current
    var revealed by rememberSaveable { mutableStateOf(transition == null) }
    if (!revealed) LaunchedEffect(transition) {
        transition?.awaitNearlySettled()
        revealed = true
    }
    DisplayPageContent(
        page = page,
        pageKey = pageKey,
        titleHint = titleHint,
        connection = connection,
        analysisStore = analysisStore,
        onRetry = viewModel::load,
        onOpenCollection = onOpenCollection,
        onOpenCard = onOpenCard,
        onBack = onBack,
        onOpenAlbum = onOpenAlbum,
        onOpenArtist = onOpenArtist,
        onOpenCredits = onOpenCredits,
        onAddToPlaylist = onAddToPlaylist,
        likeStateFor = likeStateFor,
        onToggleLike = onToggleLike,
        palette = palette,
        backLabel = backLabel,
        contentRevealed = revealed,
        loadingMore = state.loadingMore,
        loadMoreFailed = state.loadMoreFailed,
        onLoadMore = viewModel::loadMore,
    )
}

@Composable
internal fun BoxScope.DisplayPageContent(
    page: Section<DisplayPage>,
    pageKey: String,
    titleHint: String,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onRetry: () -> Unit,
    onOpenCollection: OpenCollection,
    onOpenCard: OpenCollectionFromCaller?,
    onBack: () -> Unit,
    onOpenAlbum: (Long, String) -> Unit = { albumId, name ->
        onOpenCollection(CollectionKind.ALBUM, albumId, name, "", "", false)
    },
    onOpenArtist: (Long, String) -> Unit = { artistId, name ->
        onOpenCollection(CollectionKind.ARTIST, artistId, name, "", "热门歌曲", false)
    },
    onOpenCredits: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit = {},
    likeStateFor: (Song) -> PlayerLikeUiState = { song -> PlayerLikeUiState(songId = song.id, liked = null) },
    onToggleLike: (Song) -> Unit = {},
    palette: CoverPalette? = null,
    backLabel: String = "返回",
    contentRevealed: Boolean = true,
    loadingMore: Set<String> = emptySet(),
    loadMoreFailed: Set<String> = emptySet(),
    onLoadMore: (String, Boolean) -> Unit = { _, _ -> },
) {
    val data = page.dataOrNull
    var selectedKey by rememberSaveable(pageKey) { mutableStateOf<String?>(null) }
    val selected = data?.selectedList(selectedKey)
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val colors = MaterialTheme.colors
    val loading = selected?.key in loadingMore
    val moreFailed = selected?.key in loadMoreFailed
    LaunchedEffect(selected?.key, selected?.nextCursor, loading, moreFailed, contentRevealed) {
        if (selected == null || selected.nextCursor == null || loading || moreFailed || !contentRevealed) return@LaunchedEffect
        snapshotFlow {
            val remaining = if (selected is DisplayList.Collections) {
                val layout = gridState.layoutInfo
                layout.visibleItemsInfo.lastOrNull()?.let { layout.totalItemsCount - it.index }
            } else {
                val layout = listState.layoutInfo
                layout.visibleItemsInfo.lastOrNull()?.let { layout.totalItemsCount - it.index }
            }
            remaining != null && remaining <= 5
        }.collect { nearEnd -> if (nearEnd) onLoadMore(selected.key, false) }
    }
    val select: (Int) -> Unit = { index ->
        data?.lists?.getOrNull(index)?.let { list ->
            if (list.key != selected?.key) {
                listState.requestScrollToItem(0)
                gridState.requestScrollToItem(0)
                selectedKey = list.key
            }
        }
    }
    val showSelector = data?.showSegmentedControl == true
    if (selected is DisplayList.Collections) {
        CollectionShelf(
            title = data.title,
            collections = Section.Ready(selected.collections),
            showSubtitle = selected.showSubtitle,
            background = colors.pageBackground,
            onRetry = onRetry,
            onOpenCollection = onOpenCollection,
            onOpenCard = onOpenCard,
            onBack = onBack,
            gridState = gridState,
            palette = palette,
            backLabel = backLabel,
            contentRevealed = contentRevealed,
            header = {
                if (showSelector) item(key = "display-selector", span = { GridItemSpan(maxLineSpan) }) {
                    DisplayPageSelector(data, selected, select, Modifier.animateItem(tween(200), null, tween(200)))
                }
            },
            footer = {
                if (loading || moreFailed) item(key = "display-paging", span = { GridItemSpan(maxLineSpan) }) {
                    if (loading) LoadingMore() else LoadFailure({ onLoadMore(selected.key, true) }, Modifier.padding(horizontal = 24.dp))
                }
            },
        )
    } else {
        val songs = selected as? DisplayList.Songs
        val content = songs?.let { Section.Ready(it.songs) }
            ?: (page as? Section.Failed) ?: Section.Loading
        SongShelf(
            title = data?.title ?: titleHint,
            songsSection = content,
            source = songs?.source ?: QueueSource(title = titleHint),
            showPlayAll = songs?.showPlayAll == true,
            showShuffle = songs?.showShuffle == true,
            background = colors.pageBackground,
            content = colors.content,
            contentVariant = colors.contentVariant,
            itemBackground = colors.cardBackground,
            connection = connection,
            analysisStore = analysisStore,
            onRetry = onRetry,
            onOpenCollection = onOpenCollection,
            onBack = onBack,
            onOpenAlbum = onOpenAlbum,
            onOpenArtist = onOpenArtist,
            onOpenCredits = onOpenCredits,
            onAddToPlaylist = onAddToPlaylist,
            likeStateFor = likeStateFor,
            onToggleLike = onToggleLike,
            listState = listState,
            backLabel = backLabel,
            contentRevealed = contentRevealed,
            header = {
                if (data?.showSegmentedControl == true) item(key = "display-selector") {
                    DisplayPageSelector(data, data.selectedList(selectedKey), select, Modifier.animateItem(tween(200), null, tween(200)))
                }
            },
            footer = {
                if (selected != null && (loading || moreFailed)) item(key = "display-paging") {
                    if (loading) LoadingMore() else LoadFailure({ onLoadMore(selected.key, true) }, Modifier.padding(horizontal = 24.dp))
                }
            },
        )
    }
}

@Composable
private fun DisplayPageSelector(
    page: DisplayPage,
    selected: DisplayList,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
) {
    Column(modifier.padding(horizontal = 12.dp)) {
        SegmentedControl(
            labels = page.lists.map { it.title },
            selectedIndex = page.lists.indexOfFirst { it.key == selected.key },
            onSelectedIndexChange = onSelect,
        )
        VGap()
    }
}
