package com.niki914.neomusic.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.home.LoginCard
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.ui.ItemPosition
import com.niki914.neomusic.ui.SectionTitle
import com.niki914.neomusic.ui.StatusText
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.niki914.neomusic.ui.roundedShape
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.nevoit.kinetic.layout.KineticLazyVerticalGrid
import com.nevoit.kinetic.layout.overscroll.rememberOffsetOverscrollEffect
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.layout.isScrolledPast
import com.nevoit.material.core.layout.rememberNavigationTailPadding
import com.nevoit.material.core.layout.rememberOverlayScrollIndicatorSpec
import com.nevoit.material.theme.MaterialTheme

enum class LibraryCategory(val title: String, val icon: Int) {
    LIKED("喜爱歌曲", R.drawable.star),
    PLAYLISTS("播放列表", R.drawable.music_note_list),
    ARTISTS("艺人", R.drawable.microphone_stand),
    ALBUMS("专辑", R.drawable.album),
    SONGS("歌曲", R.drawable.music_note),
}

@Composable
fun BoxScope.LibraryRoute(
    viewModel: LibraryViewModel,
    palette: CoverPalette,
    onOpenCollection: OpenCollection,
    onOpenLikedSongs: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenArtists: () -> Unit,
    onOpenAlbums: () -> Unit,
    onOpenSongs: () -> Unit,
    onOpenLogin: () -> Unit = {},
    onOpenAlbumCard: OpenCollectionFromCaller? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val recent = remember(state.recentAlbums) { state.recentAlbums.take(64) }

    LaunchedEffect(recent) {
        recent.take(24).forEach { palette.prefetch(it.cover) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    val tailPadding = rememberNavigationTailPadding()
    val gridState = rememberLazyGridState()
    val overscrollEffect = rememberOffsetOverscrollEffect(gridState)
    val scrollIndicator = rememberOverlayScrollIndicatorSpec(tailPadding)
    val showTopShade by gridState.isScrolledPast(0.dp)
    val topShadeAlpha = rememberTopShadeAlpha(showTopShade)

    KineticLazyVerticalGrid(
        columns = GridCells.Adaptive(AlbumGridMinSize),
        state = gridState,
        modifier = Modifier.fillMaxSize().xiaomiListTopBlur { topShadeAlpha.value },
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = tailPadding),
        overscrollEffect = overscrollEffect,
        scrollIndicator = scrollIndicator,
    ) {
        item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
            PageHeader(
                title = "资料库",
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
        if (state.session == Session.LoggedOut) {
            item(key = "login", span = { GridItemSpan(maxLineSpan) }) {
                LoginCard(onOpenLogin = onOpenLogin)
            }
        } else {
            item(key = "categories", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    val shortcuts = listOf(
                        LibraryCategory.LIKED to onOpenLikedSongs,
                        LibraryCategory.PLAYLISTS to onOpenPlaylists,
                        LibraryCategory.ARTISTS to onOpenArtists,
                        LibraryCategory.ALBUMS to onOpenAlbums,
                        LibraryCategory.SONGS to onOpenSongs,
                    )
                    shortcuts.forEachIndexed { index, (category, onOpen) ->
                        val position = when (index) {
                            0 -> ItemPosition.First
                            shortcuts.lastIndex -> ItemPosition.Last
                            else -> ItemPosition.Middle
                        }

                        val shape = position.roundedShape()

                        Row(
                            modifier = Modifier
                                .padding(horizontal = 2.dp)
                                .fillMaxWidth()
                                .clip(shape)
                                .clickable(onClick = onOpen)
                                .background(MaterialTheme.colors.cardBackground)
                                .heightIn(min = 56.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(category.icon),
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colors.primary
                            )
                            HGap(16.dp)
                            Text(
                                category.title,
                                style = MaterialTheme.type.body,
                                color = MaterialTheme.colors.content,
                                modifier = Modifier.weight(1f)
                            )
                            HGap()
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_right_compact),
                                contentDescription = null,
                                modifier = Modifier
                                    .width(12.dp),
                                tint = MaterialTheme.colors.contentVariant.copy(.2f)
                            )
                        }
                        if (index < shortcuts.lastIndex) VGap(4.dp)
                    }
                }
            }
            item(key = "recent_title", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    VGap(36.dp)
                    SectionTitle("最近添加", 14.dp)
                    VGap(16.dp)
                }
            }
            if (recent.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    StatusText(
                        when {
                            state.session == Session.Offline -> "恢复网络后可加载资料库"
                            state.isLoading || !state.restored -> "正在加载资料库…"
                            else -> "喜爱歌曲或收藏专辑后，会显示在这里"
                        }
                    )
                }
            }
            items(recent, key = { it.id }) { album ->
                LibraryAlbumGridCard(album, palette, onOpenCollection, onOpenCard = onOpenAlbumCard)
            }
        }
    }
    TopShade(
        color = MaterialTheme.colors.pageBackground,
        alpha = { topShadeAlpha.value * 0.5f },
        modifier = Modifier.height(TopShadeContentHeight),
        fadeStart = 0f,
    )
}
