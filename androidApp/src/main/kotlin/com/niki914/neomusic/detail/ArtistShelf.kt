// githooks:ignore-file file-token-limit
package com.niki914.neomusic.detail

import android.content.Intent
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.albumDisplayTitle
import com.niki914.neomusic.data.model.hasPendingInserts
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.home.dataOrNull
import com.niki914.neomusic.home.invoke
import com.niki914.neomusic.library.AlbumGridMinSize
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.CollectionCard
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.PageBackButton
import com.niki914.neomusic.ui.PlaybackButtons
import com.niki914.neomusic.ui.SongMenuContent
import com.niki914.neomusic.ui.StatusText
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.TrackRow
import com.niki914.neomusic.ui.rememberCoverRequest
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.niki914.neomusic.ui.resolvePosition
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.nevoit.kinetic.layout.KineticLazyVerticalGrid
import com.nevoit.kinetic.layout.overscroll.rememberOffsetOverscrollEffect
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.core.layout.rememberNavigationTailPadding
import com.nevoit.material.core.layout.rememberOverlayScrollIndicatorSpec
import com.nevoit.material.theme.MaterialTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
enum class ArtistShelfSection {
    SONGS,
    ALBUMS,
    SINGLES,
}

@Composable
fun BoxScope.ArtistShelfRoute(
    viewModel: ArtistShelfViewModel,
    artistId: Long,
    artistName: String,
    section: ArtistShelfSection,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onBack: () -> Unit,
    onOpenCollection: OpenCollection,
    onOpenCard: OpenCollectionFromCaller? = null,
    palette: CoverPalette? = null,
    onOpenAlbum: (Long, String) -> Unit = { albumId, name ->
        onOpenCollection(CollectionKind.ALBUM, albumId, name, "", "", false)
    },
    onOpenArtist: (Long, String) -> Unit = { artistId2, name ->
        onOpenCollection(CollectionKind.ARTIST, artistId2, name, "", "热门歌曲", false)
    },
    onOpenCredits: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit = {},
    likeStateFor: (Song) -> PlayerLikeUiState = { song -> PlayerLikeUiState(songId = song.id, liked = null) },
    onToggleLike: (Song) -> Unit = {},
    onOpenLogin: () -> Unit = {},
) {
    val currentOnOpenLogin by rememberUpdatedState(onOpenLogin)
    LaunchedEffect(viewModel) {
        viewModel.authRequired.collect { currentOnOpenLogin() }
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val background = MaterialTheme.colors.pageBackground
    val content = MaterialTheme.colors.content
    val contentVariant = MaterialTheme.colors.contentVariant
    val itemBackground = MaterialTheme.colors.cardBackground

    when (section) {
        ArtistShelfSection.SONGS -> {
            val albumsById = remember(state.albums) { state.albums.dataOrNull.orEmpty().associateBy { it.id } }
            SongShelf(
                songsSection = state.songs,
                title = "歌曲排行",
                source = QueueSource(CollectionKind.ARTIST, artistId.toString(), title = artistName),
                background = background,
                content = content,
                contentVariant = contentVariant,
                itemBackground = itemBackground,
                connection = connection,
                analysisStore = analysisStore,
                onRetry = viewModel::load,
                onOpenCollection = onOpenCollection,
                onBack = onBack,
                onOpenAlbum = onOpenAlbum,
                onOpenArtist = onOpenArtist,
                onOpenCredits = onOpenCredits,
                onAddToPlaylist = onAddToPlaylist,
                likeStateFor = likeStateFor,
                onToggleLike = onToggleLike,
                showArtist = false,
                subtitle = { song -> rankingSubtitle(song, albumsById[song.albumId]) },
            )
        }

        ArtistShelfSection.ALBUMS, ArtistShelfSection.SINGLES -> CollectionShelf(
            title = if (section == ArtistShelfSection.ALBUMS) "专辑" else "单曲与EP",
            collections = state.albums.mapData { list ->
                if (section == ArtistShelfSection.ALBUMS) list.filterNot { it.isSingleOrEp() }
                else list.filter { it.isSingleOrEp() }
            },
            background = background,
            onRetry = viewModel::load,
            onOpenCollection = onOpenCollection,
            onOpenCard = onOpenCard,
            onBack = onBack,
            palette = palette,
        )

    }
}

@Composable
internal fun BoxScope.SongShelf(
    songsSection: Section<List<Song>>,
    title: String,
    source: QueueSource,
    background: Color,
    content: Color,
    contentVariant: Color,
    itemBackground: Color,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onRetry: () -> Unit,
    onOpenCollection: OpenCollection,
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
    listState: LazyListState = rememberLazyListState(),
    showPlaybackButtons: Boolean = true,
    showArtist: Boolean = true,
    subtitle: ((Song) -> String?)? = null,
    backLabel: String = "返回资料库",
    contentRevealed: Boolean = true,
    showPlayAll: Boolean = showPlaybackButtons,
    showShuffle: Boolean = showPlaybackButtons,
    header: LazyListScope.() -> Unit = {},
    footer: LazyListScope.() -> Unit = {},
) {
    val songs = songsSection.dataOrNull.orEmpty()
    val context = LocalContext.current
    val queueActions by remember(connection) {
        connection.queue.map { it.entries.isNotEmpty() to it.hasPendingInserts }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false to false)
    val currentSongId by remember(connection) {
        connection.state.map { it.song?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)

    val shadeAlpha = rememberTopShadeAlpha(listState)
    VerticalStack(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            .xiaomiListTopBlur(TopShadeContentHeight, ColorProducer { background }) { shadeAlpha.value },
    ) {
        item(key = "title") {
            PageHeader(
                title = title,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        if (!contentRevealed) return@VerticalStack
        header()

        if (songsSection is Section.Failed) {
            item(key = "error") {
                LoadFailure(onRetry, Modifier.animateItem(tween(200), null, tween(200)).padding(horizontal = 24.dp))
            }
        }
        if (showPlayAll || showShuffle) item(key = "play") {
            Column(Modifier.padding(horizontal = 12.dp)) {
                PlaybackButtons(
                    showPlayAll = showPlayAll,
                    showShuffle = showShuffle,
                    enabled = songs.isNotEmpty(),
                    onPlay = { if (songs.isNotEmpty()) connection.playSongs(songs, 0, source) },
                    onShuffle = {
                        if (songs.isNotEmpty()) {
                            connection.playSongs(songs, 0, source, shuffle = true)
                        }
                    },
                )
                VGap(24.dp)
            }
        }
        if (songs.isEmpty() && songsSection is Section.Ready) {
            item(key = "empty") {
                StatusText(
                    "暂无歌曲",
                    Modifier.animateItem(tween(200), null, tween(200)),
                )
            }
        }
        itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
            val play = { connection.playSongs(songs, index, source) }
            TrackRow(
                song = song,
                modifier = Modifier.animateItem(tween(200), null, tween(200)),
                backgroundColor = itemBackground,
                showArtist = showArtist,
                index = null,
                position = resolvePosition(songs.size, index),
                isPlaying = currentSongId == song.id,
                connection = connection,
                analysisStore = analysisStore,
                content = content,
                contentVariant = contentVariant,
                starColor = MaterialTheme.colors.primary,
                subtitle = subtitle?.invoke(song),
                onClick = play,
                menuContent = {
                    SongMenuContent(
                        song = song,
                        likeState = likeStateFor(song),
                        onToggleLike = { onToggleLike(song) },
                        onShare = {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "${song.name} - ${song.artistText}\nhttps://music.163.com/song?id=${song.id}",
                                )
                            }
                            context.startActivity(Intent.createChooser(intent, "分享歌曲"))
                        },
                        onAddToPlaylist = { onAddToPlaylist(song) },
                        onOpenAlbum = onOpenAlbum,
                        onOpenArtist = onOpenArtist,
                        onOpenCredits = onOpenCredits,
                        canInsertQueue = queueActions.first,
                        hasInsertQueue = queueActions.second,
                        onPlay = play,
                        onAddNext = { connection.addNext(song, source) },
                        onAddToInsertQueue = { connection.addToInsertQueue(song, source) },
                    )
                },
            )
            if (index < songs.lastIndex) VGap(4.dp)
        }
        footer()
    }
    TopShade(
        color = background,
        alpha = { shadeAlpha.value },
        modifier = Modifier.height(TopShadeContentHeight),
    )
    BottomShade(color = background)
    PageBackButton(onBack = onBack, label = backLabel)
}

@Composable
internal fun BoxScope.CollectionShelf(
    title: String,
    collections: Section<List<CollectionInfo>>,
    background: Color,
    onRetry: () -> Unit,
    onOpenCollection: OpenCollection,
    onOpenCard: OpenCollectionFromCaller?,
    onBack: () -> Unit,
    gridState: LazyGridState = rememberLazyGridState(),
    backLabel: String = "返回资料库",
    contentRevealed: Boolean = true,
    showSubtitle: Boolean = true,
    header: LazyGridScope.() -> Unit = {},
    footer: LazyGridScope.() -> Unit = {},
    palette: CoverPalette? = null,
) {
    val list = collections.dataOrNull.orEmpty()

    val tailPadding = rememberNavigationTailPadding()
    val overscrollEffect = rememberOffsetOverscrollEffect(gridState)
    val scrollIndicator = rememberOverlayScrollIndicatorSpec(tailPadding)

    val shadeAlpha = rememberTopShadeAlpha(gridState)
    KineticLazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(AlbumGridMinSize),
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            .xiaomiListTopBlur(TopShadeContentHeight, ColorProducer { background }) { shadeAlpha.value },
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = tailPadding),
        overscrollEffect = overscrollEffect,
        scrollIndicator = scrollIndicator,
    ) {
        item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
            PageHeader(
                title = title,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
        if (!contentRevealed) return@KineticLazyVerticalGrid
        header()

        if (collections is Section.Failed) item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
            LoadFailure(onRetry, Modifier.animateItem(tween(200), null, tween(200)).padding(horizontal = 24.dp))
        }
        if (list.isEmpty() && collections is Section.Ready) item(
            key = "empty",
            span = { GridItemSpan(maxLineSpan) },
        ) {
            StatusText(
                "暂无内容",
                Modifier.animateItem(tween(200), null, tween(200)),
            )
        }
        items(list, key = { "${it.kind}:${it.id}" }) { entry ->
            LaunchedEffect(entry.cover) { palette?.prefetch(entry.cover) }
            val name = if (entry.kind == CollectionKind.ALBUM) {
                albumDisplayTitle(entry.title, entry.albumType)
            } else entry.title
            Column(Modifier.animateItem(tween(200), null, tween(200)).padding(horizontal = 6.dp)) {
                CollectionCard(
                    title = name,
                    explicit = entry.explicit,
                    subtitle = if (showSubtitle) entry.author else null,
                    model = rememberCoverRequest(entry.cover),
                    onClick = {
                        onOpenCollection(
                            entry.kind, entry.id, name, entry.cover, entry.author, entry.explicit,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    indication = DimIndication(),
                    callerKey = Triple("collection-shelf:$title", entry.kind, entry.id),
                    onClickFromCaller = onOpenCard?.let { open ->
                        { caller ->
                            open(
                                entry.kind, entry.id, name, entry.cover, entry.author, caller, entry.explicit,
                            )
                        }
                    },
                )
                VGap(16.dp)
            }
        }
        footer()
    }
    TopShade(
        color = background,
        alpha = { shadeAlpha.value },
        modifier = Modifier.height(TopShadeContentHeight),
    )
    BottomShade(color = background)
    PageBackButton(onBack = onBack, label = backLabel)
}
