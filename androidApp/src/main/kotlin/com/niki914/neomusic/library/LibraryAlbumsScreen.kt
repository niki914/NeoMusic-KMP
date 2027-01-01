package com.niki914.neomusic.library

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.data.LibrarySortPage
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.ListSearchFieldHeight
import com.niki914.neomusic.ui.PageBackButton
import com.niki914.neomusic.ui.StatusText
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.nevoit.kinetic.layout.KineticLazyVerticalGrid
import com.nevoit.kinetic.layout.overscroll.rememberOffsetOverscrollEffect
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.layout.rememberNavigationTailPadding
import com.nevoit.material.core.layout.rememberOverlayScrollIndicatorSpec
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.tokens.Springs

@Composable
fun BoxScope.LibraryAlbumsRoute(
    viewModel: LibraryViewModel,
    palette: CoverPalette,
    onBack: () -> Unit,
    onOpenCollection: OpenCollection,
    onOpenAlbumCard: OpenCollectionFromCaller? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val albums = state.subscribedAlbums
    val userId = (state.session as? Session.LoggedIn)?.profile?.userId
    val listState = rememberLazyGridState()
    val search = rememberLibrarySearch(
        userId, state.restored && state.session != Session.LoggedOut, listState,
    )
    val searchResult = rememberLibraryCollectionSearchResults(albums, search.query)
    val visibleAlbums = if (search.query.isBlank()) albums else searchResult?.matches.orEmpty()

    val tailPadding = rememberNavigationTailPadding()
    val overscrollEffect = rememberOffsetOverscrollEffect(listState)
    val scrollIndicator = rememberOverlayScrollIndicatorSpec(tailPadding)

    val shadeHeight = TopShadeContentHeight + if (search.floating) 12.dp + ListSearchFieldHeight else 0.dp
    val shadeAlpha = rememberTopShadeAlpha(listState)
    KineticLazyVerticalGrid(
        state = listState,
        columns = GridCells.Adaptive(AlbumGridMinSize),
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .onGloballyPositioned(search.onListPositioned)
            .background(MaterialTheme.colors.pageBackground)
            .xiaomiListTopBlur(shadeHeight = shadeHeight) { shadeAlpha.value },
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = tailPadding),
        overscrollEffect = overscrollEffect,
        scrollIndicator = scrollIndicator,
    ) {
        if (search.floating) item(
            key = "search-header-space",
            span = { GridItemSpan(maxLineSpan) }) {
            Spacer(
                Modifier
                    .animateItem(tween(200), Springs.crisp(), tween(200))
                    .statusBarsPadding()
                    .height(72.dp)
            )
        } else item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
            PageHeader(
                title = "专辑",
                modifier = Modifier
                    .animateItem(tween(200), Springs.crisp(), tween(200))
                    .padding(horizontal = 2.dp),
            )
        }
        if (search.available) item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
            LibrarySearchInline(
                search,
                Modifier
                    .animateItem(tween(200), Springs.crisp(), tween(200))
                    .padding(horizontal = 2.dp),
            )
        }
        if (!state.restored) {
            item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                StatusText(if (state.session == Session.Offline) "恢复登录后加载资料库" else "正在加载资料库…")
            }
        } else if (albums.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                StatusText(if (state.isLoading) "正在加载专辑…" else "暂无专辑")
            }
        }
        items(visibleAlbums, key = { it.id }) { album ->
            LibraryAlbumGridCard(
                album, palette, onOpenCollection,
                Modifier.animateItem(tween(200), Springs.crisp(), tween(200)),
                onOpenCard = onOpenAlbumCard,
            )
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
        LibrarySortPage.Albums,
        state.sortModes.getValue(LibrarySortPage.Albums),
    ) { sort -> viewModel.setSort(LibrarySortPage.Albums, sort) }
}
