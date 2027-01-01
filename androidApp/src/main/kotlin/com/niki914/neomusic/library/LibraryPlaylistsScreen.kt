package com.niki914.neomusic.library

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.data.LibrarySortPage
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.GroupedRow
import com.niki914.neomusic.ui.ItemPosition
import com.niki914.neomusic.ui.ListSearchFieldHeight
import com.niki914.neomusic.ui.PageBackButton
import com.niki914.neomusic.ui.StatusText
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.rememberCoverRequest
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.niki914.neomusic.ui.resolvePosition
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.tokens.Springs

@Composable
fun BoxScope.LibraryPlaylistsRoute(
    viewModel: LibraryViewModel,
    palette: CoverPalette,
    onBack: () -> Unit,
    onOpenCollection: OpenCollection,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val playlists = remember(state.allPlaylists) {
        state.allPlaylists.map { playlist ->
            CollectionInfo(
                kind = if (playlist.isChart) CollectionKind.CHART else CollectionKind.PLAYLIST,
                id = playlist.id,
                title = playlist.name,
                author = playlist.creator,
                cover = playlist.cover,
                trackCount = playlist.trackCount,
            )
        }
    }
    val userId = (state.session as? Session.LoggedIn)?.profile?.userId
    val listState = rememberLazyListState()
    val search = rememberLibrarySearch(
        userId, state.restored && state.session != Session.LoggedOut, listState,
    )
    val searchResult = rememberLibraryCollectionSearchResults(playlists, search.query)
    val visiblePlaylists = if (search.query.isBlank()) playlists else searchResult?.matches.orEmpty()

    val shadeHeight = TopShadeContentHeight + if (search.floating) 12.dp + ListSearchFieldHeight else 0.dp
    val shadeAlpha = rememberTopShadeAlpha(listState)
    VerticalStack(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .onGloballyPositioned(search.onListPositioned)
            .background(MaterialTheme.colors.pageBackground)
            .xiaomiListTopBlur(shadeHeight = shadeHeight) { shadeAlpha.value }
    ) {
        if (search.floating) item(key = "search-header-space") {
            Spacer(
                Modifier.animateItem(tween(200), Springs.crisp(), tween(200))
                    .statusBarsPadding().height(72.dp)
            )
        } else item(key = "title") {
            PageHeader(
                title = "播放列表",
                modifier = Modifier.animateItem(tween(200), Springs.crisp(), tween(200)).padding(horizontal = 12.dp),
            )
        }
        if (search.available) item(key = "search") {
            LibrarySearchInline(
                search,
                Modifier.animateItem(tween(200), Springs.crisp(), tween(200)).padding(horizontal = 12.dp),
            )
        }
        if (!state.restored) {
            item(key = "loading") {
                StatusText(if (state.session == Session.Offline) "恢复登录后加载资料库" else "正在加载资料库…")
            }
        } else if (playlists.isEmpty()) {
            item(key = "empty") {
                StatusText(if (state.isLoading) "正在加载播放列表…" else "暂无播放列表")
            }
        }
        itemsIndexed(visiblePlaylists, key = { _, playlist -> playlist.id }) { index, playlist ->
            LibraryPlaylistRow(
                playlist, palette, resolvePosition(visiblePlaylists.size, index),
                modifier = Modifier.animateItem(tween(200), Springs.crisp(), tween(200)),
            ) {
                onOpenCollection(
                    playlist.kind,
                    playlist.id,
                    playlist.title,
                    playlist.cover,
                    playlist.author,
                    playlist.explicit,
                )
            }
            if (index < visiblePlaylists.lastIndex) VGap(4.dp)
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
        LibrarySortPage.Playlists,
        state.sortModes.getValue(LibrarySortPage.Playlists),
    ) { sort -> viewModel.setSort(LibrarySortPage.Playlists, sort) }
}

@Composable
private fun LibraryPlaylistRow(
    info: CollectionInfo,
    palette: CoverPalette,
    position: ItemPosition,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    LaunchedEffect(info.cover) { palette.prefetch(info.cover) }
    GroupedRow(
        position = position,
        onClick = onClick,
        modifier = modifier,
    ) {
        AsyncImage(
            model = rememberCoverRequest(info.cover),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .padding(12.dp)
                .clip(RoundedRectangle(8.dp))
                .background(MaterialTheme.colors.cardBackground)
                .size(56.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                info.title,
                style = MaterialTheme.type.body,
                color = MaterialTheme.colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                info.author,
                style = MaterialTheme.type.footnote,
                color = MaterialTheme.colors.contentVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HGap()
    }
}
