// githooks:ignore-file file-token-limit
package com.niki914.neomusic.detail

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.R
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
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.palette.CoverSeed
import com.niki914.neomusic.palette.collectionStatusBarDarkIcons
import com.niki914.neomusic.playback.ArtistMenuAvatarPlaceholder
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.pearmesh.memoryCoverPaletteKey
import com.niki914.neomusic.playback.pearmesh.prepareMemoryCoverPalette
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.LoadingMore
import com.niki914.neomusic.ui.ExplicitText
import com.niki914.neomusic.ui.ReflectionTransformation
import com.niki914.neomusic.ui.SongMenuContent
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.niki914.neomusic.ui.TrackRow
import com.niki914.neomusic.ui.rememberCoverRequest
import com.niki914.neomusic.ui.resolvePosition
import com.nevoit.kinetic.layout.overscroll.rememberOffsetOverscrollEffect
import com.nevoit.material.core.animation.animatePremultipliedColorAsState
import com.nevoit.material.core.component.BottomPopupMenuScope
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.PopupMenu
import com.nevoit.material.core.component.PopupMenuAnchor
import com.nevoit.material.core.component.PopupMenuEntry
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.interaction.AlphaIndication
import com.nevoit.material.core.layout.LocalOverscrollVisualOffset
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.core.layout.isScrolledPast
import com.nevoit.material.core.layout.rememberNavigationTailPadding
import com.nevoit.material.core.layout.rememberOverlayScrollIndicatorSpec
import com.nevoit.material.core.modifier.drawBackground
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.navigation.LocalPageTransitionState
import com.nevoit.material.navigation.NavigationCaller
import com.nevoit.material.navigation.ReportNavigationBackground
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.local.ProvideContentColor
import com.nevoit.material.theme.tokens.Springs
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private const val PageColorMs = 500
private const val TrackRevealProgress = 0.85f

@Composable
fun CollectionRoute(
    viewModel: CollectionViewModel,
    kind: CollectionKind,
    id: Long,
    titleHint: String = "",
    coverHint: String = "",
    authorHint: String = "",
    explicitHint: Boolean = false,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    palette: CoverPalette? = null,
    likeStateFor: (Song) -> PlayerLikeUiState = { PlayerLikeUiState(songId = it.id, liked = null) },
    onToggleLike: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit = {},
    onOpenCollection: OpenCollection,
    onOpenArtist: (Long, String) -> Unit = { artistId, name ->
        onOpenCollection(CollectionKind.ARTIST, artistId, name, "", "热门歌曲", false)
    },
    onOpenAlbum: (Long, String) -> Unit = { albumId, name ->
        onOpenCollection(CollectionKind.ALBUM, albumId, name, "", "", false)
    },
    onOpenCredits: (Song) -> Unit = {},
    onOpenLogin: () -> Unit = {},
    onBack: () -> Unit,
    onOpenCard: OpenCollectionFromCaller? = null,
    onStatusBarAppearanceChanged: (Boolean?) -> Unit = {},
    memoryCover: Boolean = false,
    onPaletteChanged: (CoverSeed?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val remoteState by viewModel.state.collectAsStateWithLifecycle()
    val state = remoteState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resolvedPalette = palette ?: remember(context, scope) { CoverPalette(context, scope) }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val currentOnOpenLogin by rememberUpdatedState(onOpenLogin)
    LaunchedEffect(viewModel) {
        viewModel.authRequired.collect { currentOnOpenLogin() }
    }

    val headerInfo = state.info.dataOrNull

    val songs = state.songs.dataOrNull.orEmpty()
    val transition = LocalPageTransitionState.current
    var tracksRevealReady by remember(transition) {
        mutableStateOf(transition == null || !transition.isTransitioning.value || transition.progress.value >= TrackRevealProgress)
    }
    var coversReady by remember(transition) {
        mutableStateOf(transition == null || !transition.isTransitioning.value)
    }
    LaunchedEffect(transition) {
        if (transition == null) {
            tracksRevealReady = true
            coversReady = true
            return@LaunchedEffect
        }
        if (!tracksRevealReady) {
            snapshotFlow {
                !transition.isTransitioning.value || transition.progress.value >= TrackRevealProgress
            }.first { it }
            tracksRevealReady = true
        }
        if (!coversReady) {
            transition.awaitSettled()
            coversReady = true
        }
    }

    val playingId by remember(connection) {
        connection.state.map { it.song?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = remember { connection.state.value.song?.id })
    val queueActions by remember(connection) {
        connection.queue.map { it.entries.isNotEmpty() to it.hasPendingInserts }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false to false)
    val queueSource = QueueSource(kind, id.toString(), title = viewModel.displayTitle)

    var coverHintFailed by remember(coverHint) { mutableStateOf(false) }
    val coverUrl = coverHint.takeUnless { coverHintFailed || state.dailyRefreshed }.orEmpty()
        .ifEmpty { state.info.dataOrNull?.cover.orEmpty() }
    val paletteKey =
        if (memoryCover) memoryCoverPaletteKey(LocalContext.current, coverUrl) else coverUrl
    var seed by remember(paletteKey) { mutableStateOf(resolvedPalette.cached(paletteKey)) }
    LaunchedEffect(paletteKey) {
        if (paletteKey.isEmpty()) return@LaunchedEffect
        if (memoryCover) prepareMemoryCoverPalette(context, coverUrl, resolvedPalette)
        seed = resolvedPalette.seed(paletteKey)
    }
    SideEffect { onPaletteChanged(seed) }

    val neteaseDescription = state.info.dataOrNull?.description.orEmpty()
    val description = remember(neteaseDescription) { neteaseDescription.trim() }
    CollectionScreen(
        state = state,
        tracksRevealReady = tracksRevealReady,
        coversReady = coversReady,
        description = description,
        descriptionHtml = null,
        headerInfo = headerInfo,
        explicitHint = kind == CollectionKind.ALBUM && explicitHint,
        likedPlaylist = state.isFavorites,
        incompleteAlbum = false,
        onShowFullAlbum = {},
        albumTrackNumbers = emptyMap(),
        displayTitle = viewModel.displayTitle,
        authorHint = authorHint,
        coverUrl = coverUrl,
        memoryCover = memoryCover,
        connection = connection,
        analysisStore = analysisStore,
        onCoverError = { coverHintFailed = true },
        playingId = playingId,
        seed = seed,
        onStatusBarAppearanceChanged = onStatusBarAppearanceChanged,
        onPlay = { index -> if (songs.isNotEmpty()) connection.playSongs(songs, index, queueSource) },
        onOpenAlbum = { album ->
            onOpenCollection(
                CollectionKind.ALBUM,
                album.id,
                albumDisplayTitle(album.title, album.albumType),
                album.cover,
                album.author,
                album.explicit,
            )
        },
        onOpenAlbumFromCaller = onOpenCard?.let { open ->
            { album, caller ->
                open(
                    CollectionKind.ALBUM, album.id, albumDisplayTitle(album.title, album.albumType),
                    album.cover, album.author, caller, album.explicit,
                )
            }
        },
        onOpenHistoryDaily = { daily ->
            onOpenCollection(CollectionKind.DAILY, daily.id, daily.title, daily.cover, "")
        },
        onOpenHistoryDailyFromCaller = onOpenCard?.let { open ->
            { daily, caller ->
                open(CollectionKind.DAILY, daily.id, daily.title, daily.cover, "", caller)
            }
        },
        onRetryHistoryDaily = viewModel::loadHistoryDaily,
        onOpenArtist = { artistId, name ->
            onOpenCollection(CollectionKind.ARTIST, artistId, name, "", "热门歌曲")
        },
        onRetryMoreWorks = viewModel::loadMoreWorks,
        onRetrySimilarSongs = viewModel::loadSimilarSongs,
        songMenuContent = { song ->
            SongMenuContent(
                song = song,
                likeState = likeStateFor(song),
                onToggleLike = { onToggleLike(song) },
                onAddToPlaylist = { onAddToPlaylist(song) },
                onOpenAlbum = onOpenAlbum,
                onOpenArtist = onOpenArtist,
                onOpenCredits = onOpenCredits,
                currentCollection = kind to id,
                canInsertQueue = queueActions.first,
                hasInsertQueue = queueActions.second,
                onPlay = {
                    connection.playSongs(
                        songs,
                        songs.indexOfFirst { it.id == song.id },
                        queueSource
                    )
                },
                onAddNext = { connection.addNext(song, queueSource) },
                onAddToInsertQueue = { connection.addToInsertQueue(song, queueSource) },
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
            )
        },
        onShuffle = {
            if (songs.isNotEmpty()) {
                connection.playSongs(songs, 0, queueSource, shuffle = true)
            }
        },
        onToggleSubscribed = viewModel::toggleSubscribed,
        onRefreshDaily = viewModel::refreshDaily,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::load,
        onBack = onBack,
        onShare = {
            val link = when (kind) {
                CollectionKind.PLAYLIST, CollectionKind.CHART -> "https://music.163.com/playlist?id=$id"
                CollectionKind.ALBUM -> "https://music.163.com/album?id=$id"
                CollectionKind.DAILY, CollectionKind.RADIO -> "https://music.163.com/"
                CollectionKind.ARTIST -> "https://music.163.com/artist?id=$id"
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "${viewModel.displayTitle}\n$link")
            }
            context.startActivity(Intent.createChooser(intent, "分享"))
        },
        modifier = modifier,
    )
}

@Composable
private fun CollectionScreen(
    state: CollectionViewModel.UiState,
    tracksRevealReady: Boolean,
    coversReady: Boolean,
    description: String,
    descriptionHtml: String?,

    headerInfo: CollectionInfo?,
    explicitHint: Boolean,
    likedPlaylist: Boolean,
    incompleteAlbum: Boolean,
    onShowFullAlbum: () -> Unit,
    albumTrackNumbers: Map<Long, Int>,
    displayTitle: String,
    authorHint: String,
    coverUrl: String,
    memoryCover: Boolean,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onCoverError: () -> Unit,
    playingId: Long?,
    seed: CoverSeed?,
    onStatusBarAppearanceChanged: (Boolean?) -> Unit,
    onPlay: (Int) -> Unit,
    onOpenAlbum: (CollectionInfo) -> Unit,
    onOpenAlbumFromCaller: ((CollectionInfo, NavigationCaller) -> Unit)?,
    onOpenHistoryDaily: (CollectionInfo) -> Unit,
    onOpenHistoryDailyFromCaller: ((CollectionInfo, NavigationCaller) -> Unit)?,
    onRetryHistoryDaily: () -> Unit,
    onOpenArtist: (Long, String) -> Unit,
    onRetryMoreWorks: () -> Unit,
    onRetrySimilarSongs: () -> Unit,
    songMenuContent: @Composable BottomPopupMenuScope.(Song) -> Unit,
    onShuffle: () -> Unit,
    onToggleSubscribed: () -> Unit,
    onRefreshDaily: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentHeaderInfo = rememberUpdatedState(headerInfo)
    val currentSubBusy = rememberUpdatedState(state.subBusy)
    val currentDailyRefreshBusy = rememberUpdatedState(state.dailyRefreshBusy)
    val dark = seed?.dark == true || MaterialTheme.darkTheme
    val backgroundColor = rememberPageColor(
        seed?.primaryTone(if (dark) BgToneDark else BgToneLight)?.let { Color(it) }
            ?: MaterialTheme.colors.pageBackground,
        label = "collectionBackground",
    )
    ReportNavigationBackground(backgroundColor)

    val contentColor = if (dark) Color.White else Color.Black
    val contentColorProducer = rememberColorProducer(contentColor)

    fun poleTone(darkTone: Double, lightTone: Double): Color? =
        seed?.primaryTone((if (dark) darkTone else lightTone).toInt())?.let(::Color)

    val contentVariantColor = rememberPageColor(
        poleTone(VariantToneDark, VariantToneLight) ?: MaterialTheme.colors.contentVariant,
        label = "contentVariant",
    )

    val buttonColor = rememberPageColor(
        poleTone(ButtonToneDark, ButtonToneLight) ?: MaterialTheme.colors.cardBackground,
        label = "buttonColor",
    )

    val buttonIconColor = rememberPageColor(
        poleTone(ButtonIconToneDark, ButtonIconToneLight) ?: MaterialTheme.colors.content,
        label = "buttonIcon",
    )

    val itemBgColor = rememberPageColor(
        poleTone(ItemBgToneDark, ItemBgToneLight) ?: MaterialTheme.colors.cardBackground,
        label = "itemBg",
    )

    val circleColor = rememberColorProducer(
        animatePremultipliedColorAsState(
            targetValue = poleTone(CircleToneDark, CircleToneLight)
                ?: MaterialTheme.colors.iconButtonBackground,
            animationSpec = tween(durationMillis = PageColorMs),
            label = "circleColor",
        )
    )

    val circleIconColor = rememberPageColor(
        poleTone(CircleIconToneDark, CircleIconToneLight) ?: MaterialTheme.colors.onIconButton,
        label = "circleIcon",
    )

    val screenWidth = LocalWindowInfo.current.containerDpSize.width
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val searchThresholdPx = with(density) { CollectionSearchPullThreshold.toPx() }
    val dismissThresholdPx = LocalViewConfiguration.current.touchSlop
    val search = rememberSaveable(
        searchThresholdPx,
        dismissThresholdPx,
        saver = CollectionSearchState.saver(searchThresholdPx, dismissThresholdPx),
    ) { CollectionSearchState(searchThresholdPx, dismissThresholdPx) }
    val searching = search.query.isNotBlank()
    val searchResult =
        rememberCollectionSongSearchResults(state.songs.dataOrNull.orEmpty(), search.query)
    val offsetEffect = rememberOffsetOverscrollEffect(listState)
    val searchEffect = remember(offsetEffect, search, listState) {
        CollectionSearchOverscrollEffect(offsetEffect, search) { listState.canScrollBackward }
    }
    var floatingBarHeightPx by remember { mutableIntStateOf(0) }
    val searchTop = if (floatingBarHeightPx > 0) with(density) { floatingBarHeightPx.toDp() }
    else WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 72.dp
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val closeSearch = {
        keyboard?.hide()
        focus.clearFocus()
        search.close()
    }
    BackHandler(enabled = search.revealed, onBack = closeSearch)
    val currentLoadingMore by rememberUpdatedState(state.loadingMore)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(state.hasMore, tracksRevealReady, searching) {
        if (!state.hasMore || !tracksRevealReady || searching) return@LaunchedEffect
        snapshotFlow {
            val layout = listState.layoutInfo
            val remaining = layout.visibleItemsInfo.lastOrNull()?.let { layout.totalItemsCount - it.index }
            layout.totalItemsCount > 2 && remaining != null && remaining <= 5
        }
            .distinctUntilChanged()
            .collect { nearEnd ->
                if (nearEnd && !currentLoadingMore) currentOnLoadMore()
            }
    }
    val showTopShade by listState.isScrolledPast(screenWidth * 0.75f)
    ReportStatusBarAppearance(
        seed,
        showTopShade || searching,
        backgroundColor,
        onStatusBarAppearanceChanged
    )
    val topShapeAlpha by animateFloatAsState(
        targetValue = if (showTopShade) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "topShadeAlpha",
    )
    val shadeHeight = TopShadeContentHeight + if (search.revealed) 12.dp + CollectionSearchHeight else 0.dp
    Box(
        modifier = modifier
            .fillMaxSize()
            .collectionSearchGestures(search)
            .drawBackground(backgroundColor)
    ) {
        val scrollIndicator = rememberOverlayScrollIndicatorSpec(
            endPadding = rememberNavigationTailPadding(),
            color = contentColor.copy(if (dark) .4f else .2f),
        )
        VerticalStack(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .then(if (searching) Modifier.imePadding() else Modifier)
                .xiaomiListTopBlur(shadeHeight, backgroundColor) { topShapeAlpha }
                .semantics { testTagsAsResourceId = true }
                .testTag(
                    if (state.songs is Section.Ready) "collection-tracks-ready"
                    else "collection-tracks-loading"
                ),
            scrollIndicator = scrollIndicator,
            overscrollEffect = searchEffect,
            contentPadding = if (searching) PaddingValues(
                top = searchTop + CollectionSearchHeight + 12.dp,
                bottom = rememberNavigationTailPadding(),
            ) else null,
        ) {
            if (searching) {
                when (state.songs) {
                    is Section.Loading -> item(key = "search-loading") {
                        Text(
                            text = "正在加载歌曲…",
                            style = MaterialTheme.type.footnote,
                            color = contentVariantColor(),
                            modifier = Modifier.padding(horizontal = PagePadding, vertical = 12.dp),
                        )
                    }

                    is Section.Failed -> item(key = "search-failed") {
                        LoadFailure(
                            onRetry = onRetry,
                            modifier = Modifier.padding(horizontal = PagePadding),
                            color = contentVariantColor(),
                            retryColor = contentColor,
                        )
                    }

                    is Section.Ready -> Unit
                }
            }
            if (!searching) item(key = "header") {
                val info = state.info.dataOrNull
                val overscrollVisual = LocalOverscrollVisualOffset.current
                when {
                    state.info is Section.Failed && info == null -> InfoFailure(
                        onRetry = onRetry,
                        contentVariant = contentVariantColor(),
                        retryColor = contentColor,
                        modifier = Modifier.animateItem(tween(200), Springs.crisp(), tween(200)),
                    )

                    else -> HeaderBlock(
                        explicitHint = explicitHint,
                        info = currentHeaderInfo,
                        likedPlaylist = likedPlaylist,
                        displayTitle = displayTitle,
                        authorHint = authorHint,
                        coverUrl = coverUrl,
                        memoryCover = memoryCover,
                        onCoverError = onCoverError,
                        backgroundColor = backgroundColor,
                        buttonColor = buttonColor,
                        buttonIconColor = buttonIconColor,
                        contentColor = contentColorProducer,
                        contentVariantColor = contentVariantColor,
                        onOpenArtist = onOpenArtist,
                        subBusy = currentSubBusy,
                        dailyRefreshBusy = currentDailyRefreshBusy,
                        onRefreshDaily = onRefreshDaily,
                        onPlay = { onPlay(0) },
                        onShuffle = onShuffle,
                        onToggleSubscribed = onToggleSubscribed,
                        overscrollOffsetY = {
                            overscrollVisual?.visualOffset?.y?.coerceAtLeast(0f) ?: 0f
                        },
                        modifier = Modifier.animateItem(tween(200), null, tween(200)),
                    )
                }
            }
            if (!searching && !incompleteAlbum && description.isNotEmpty()) {
                item(key = "description") {
                    VGap(24.dp)
                    CollectionDescription(
                        text = description,
                        html = descriptionHtml,
                        background = backgroundColor,
                        content = contentColor,
                        contentVariant = contentVariantColor,
                        modifier = Modifier
                            .animateItem(tween(200), Springs.crisp(), tween(200))
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                }
            }
            if (searching || state.info.dataOrNull != null) {
                val tracks = state.songs
                if (!searching && tracks is Section.Failed) {
                    item(key = "tracks-failed") {
                        LoadFailure(
                            onRetry = onRetry,
                            modifier = Modifier.padding(horizontal = PagePadding),
                            color = contentVariantColor(),
                            retryColor = contentColor,
                        )
                    }
                } else {
                    val songs = if (searching || tracksRevealReady) tracks.dataOrNull.orEmpty() else emptyList()
                    val matches = if (searching) searchResult?.matches else null
                    val songCount = matches?.size ?: songs.size
                    if (songCount > 0) {
                        if (!searching) item(key = "tracks-gap") {
                            Box(Modifier.height(24.dp))
                        }
                        items(
                            count = songCount,
                            key = { index -> matches?.get(index)?.value?.id ?: songs[index].id },
                        ) { index ->
                            val entry = matches?.get(index)
                            val song = entry?.value ?: songs[index]
                            val originalIndex = entry?.index ?: index
                            TrackRow(
                                song = song,
                                backgroundColor = itemBgColor,
                                showArtist = searching || song.artistText != state.info.dataOrNull?.author,
                                index = if (state.info.dataOrNull?.kind == CollectionKind.ALBUM) {
                                    albumTrackNumbers[song.id] ?: (originalIndex + 1)
                                } else null,
                                position = resolvePosition(songCount, index),
                                isPlaying = song.id == playingId,
                                content = contentColorProducer,
                                contentVariant = contentVariantColor,
                                showStar = !likedPlaylist,
                                isLiked = song.id in state.likedIds,
                                connection = connection,
                                analysisStore = analysisStore,
                                onClick = { onPlay(originalIndex) },
                                menuContent = { songMenuContent(song) },
                                loadCover = searching || coversReady,
                                modifier = if (searching) {
                                    Modifier.animateItem(tween(200), Springs.crisp(), tween(200))
                                } else {
                                    Modifier
                                },
                            )
                            if (index < songCount - 1) {
                                VGap(4.dp)
                            }
                        }
                        if (!searching && state.loadingMore) item(key = "tracks-loading-more") {
                            LoadingMore()
                        }
                        if (!searching) item(key = "footer") {
                            val info = state.info.dataOrNull
                            val songsLoaded = state.songs.dataOrNull
                            val count = songsLoaded?.size ?: info?.trackCount ?: 0
                            val totalMs = songsLoaded?.sumOf { it.durationMs } ?: 0L
                            val footer = footerText(info, count, totalMs)
                            if (footer.isNotEmpty()) {
                                VGap(24.dp)
                                Text(
                                    text = footer,
                                    style = MaterialTheme.type.subHeadline,
                                    lineHeight = 20.sp,
                                    color = contentVariantColor(),
                                    modifier = Modifier
                                        .animateItem(tween(200), Springs.crisp(), tween(200))
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (!searching && state.info.dataOrNull?.let { it.kind == CollectionKind.DAILY && it.id == 0L } == true &&
                state.songs is Section.Ready
            ) {
                item(key = "history-daily") {
                    if (state.historyDaily is Section.Failed) {
                        VGap(36.dp)
                        RecommendationTitle("历史日推", contentColor, contentVariantColor())
                        LoadFailure(
                            onRetry = onRetryHistoryDaily,
                            modifier = Modifier.padding(horizontal = PagePadding),
                            color = contentVariantColor(),
                            retryColor = contentColor,
                        )
                    } else AlbumWorksSection(
                        title = "历史日推",
                        albums = state.historyDaily,
                        content = contentColor,
                        contentVariant = contentVariantColor(),
                        onOpenAlbum = onOpenHistoryDaily,
                        onRetry = onRetryHistoryDaily,
                        onOpenAlbumFromCaller = onOpenHistoryDailyFromCaller,
                        showSubtitle = false,
                    )
                }
            }

            if (!searching && incompleteAlbum && state.songs is Section.Ready) {
                item(key = "show-full-album") {
                    VGap()
                    ProvideContentColor(contentVariantColor()) {
                        Row(
                            modifier = Modifier
                                .animateItem(tween(200), Springs.crisp(), tween(200))
                                .fillMaxWidth()
                                .heightIn(48.dp)
                                .clickable(onClick = onShowFullAlbum)
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(text = "显示完整专辑")
                            Icon(
                                painter = painterResource(R.drawable.chevron_right_semibold),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            if (!searching && state.info.dataOrNull?.kind == CollectionKind.ALBUM && state.songs is Section.Ready) {
                val info = state.info.dataOrNull
                if (info != null && info.primaryArtistId > 0) {
                    item(key = "more-works") {
                        AlbumWorksSection(
                            title = "更多${info.primaryArtistName}的作品",
                            albums = state.moreWorks,
                            content = contentColor,
                            contentVariant = contentVariantColor(),
                            onOpenAlbum = onOpenAlbum,
                            onRetry = onRetryMoreWorks,
                            onOpenAlbumFromCaller = onOpenAlbumFromCaller,
                        )
                    }
                }
                item(key = "similar-songs") {
                    AlbumWorksSection(
                        title = "你可能也喜欢",
                        albums = state.similarAlbums,
                        content = contentColor,
                        contentVariant = contentVariantColor(),
                        onOpenAlbum = onOpenAlbum,
                        onRetry = onRetrySimilarSongs,
                        onOpenAlbumFromCaller = onOpenAlbumFromCaller,
                    )
                }
            }
        }
        TopShade(
            color = backgroundColor,
            modifier = Modifier.height(shadeHeight),
            alpha = { topShapeAlpha },
        )
        BottomShade(color = backgroundColor)

        FloatingBar(
            onBack = { if (search.revealed) closeSearch() else onBack() },
            onShare = onShare,
            background = circleColor,
            tint = circleIconColor,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { floatingBarHeightPx = it.height },
        )
        CollectionSearchField(
            state = search,
            background = circleColor,
            tint = circleIconColor,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = searchTop, start = PagePadding, end = PagePadding),
        )
    }
}

@Composable
internal fun ReportStatusBarAppearance(
    seed: CoverSeed?,
    backgroundVisible: Boolean,
    backgroundColor: ColorProducer,
    onChanged: (Boolean?) -> Unit,
) {
    val currentSeed by rememberUpdatedState(seed)
    val currentBackgroundVisible by rememberUpdatedState(backgroundVisible)
    val currentBackground by rememberUpdatedState(backgroundColor)
    val report by rememberUpdatedState(onChanged)
    LaunchedEffect(Unit) {
        snapshotFlow {
            collectionStatusBarDarkIcons(
                dark = currentSeed?.dark,
                topLuminance = currentSeed?.topLuminance,
                backgroundVisible = currentBackgroundVisible,
                backgroundLuminance = if (currentBackgroundVisible) currentBackground().luminance()
                    .toDouble() else null,
            )
        }.collect { report(it) }
    }
}

@Composable
private fun HeaderBlock(
    explicitHint: Boolean,
    info: State<CollectionInfo?>,
    likedPlaylist: Boolean,
    displayTitle: String,
    authorHint: String,
    coverUrl: String,
    memoryCover: Boolean,
    onCoverError: () -> Unit,
    backgroundColor: ColorProducer,
    buttonColor: ColorProducer,
    buttonIconColor: ColorProducer,
    contentColor: ColorProducer,
    contentVariantColor: ColorProducer,
    onOpenArtist: (Long, String) -> Unit,
    subBusy: State<Boolean>,
    dailyRefreshBusy: State<Boolean>,
    onRefreshDaily: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onToggleSubscribed: () -> Unit,
    overscrollOffsetY: () -> Float,
    modifier: Modifier = Modifier,
) {
    val screenWidth = LocalWindowInfo.current.containerDpSize.width
    val screenWidthPx = LocalWindowInfo.current.containerSize.width
    val risePx = with(LocalDensity.current) { HeaderRise.toPx() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(screenWidth + HeaderRise)
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    val overscrollOffset = overscrollOffsetY()
                    val scale =
                        (screenWidthPx + overscrollOffset + risePx) / (screenWidthPx + risePx)
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .fillMaxSize(),
        ) {
            if (coverUrl.isNotEmpty()) {
                HeaderCoverImage(
                    url = coverUrl,
                    widthDp = screenWidth.value.toInt(),
                    memoryCover = memoryCover,
                    onError = onCoverError,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(HeaderRise * HeaderGradientRiseMultiplier)
                .headerCoverGradient(backgroundColor)
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HeaderTitle(displayTitle, info, explicitHint)

            VGap(4.dp)
            HeaderAuthor(
                info,
                authorHint,
                buttonColor,
                contentColor,
                contentVariantColor,
                onOpenArtist,
            )
            HeaderMetadata(info, likedPlaylist)

            VGap(16.dp)
            HeaderInfoActions(
                info, likedPlaylist, subBusy, buttonColor, buttonIconColor,
                contentColor, contentVariantColor,
                onShuffle, onPlay, onToggleSubscribed, dailyRefreshBusy, onRefreshDaily,
            )
        }
    }
}

@Composable
private fun HeaderTitle(title: String, info: State<CollectionInfo?>, explicitHint: Boolean) {
    val explicit by remember(info, explicitHint) {
        derivedStateOf {
            info.value?.let { it.kind == CollectionKind.ALBUM && it.explicit } ?: explicitHint
        }
    }
    ExplicitText(
        text = title,
        explicit = explicit,
        style = MaterialTheme.type.title4Emphasized,
        lineHeight = 26.sp,
        color = Color.White,
        textAlign = TextAlign.Center,
        maxLines = 2,
        modifier = Modifier.graphicsLayer { blendMode = BlendMode.Plus },
    )
}

private data class HeaderAuthorData(val author: String, val artists: List<Pair<Long, String>>)

@Composable
private fun ArtistAvatar(coverUrl: String, placeholderColor: ColorProducer) {
    if (coverUrl.isBlank()) {
        ArtistMenuAvatarPlaceholder(placeholderColor)
    } else {
        AsyncImage(
            model = rememberCoverRequest(coverUrl),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(40.dp).clip(CircleShape),
        )
    }
}

@Composable
private fun HeaderAuthor(
    info: State<CollectionInfo?>,
    authorHint: String,
    buttonColor: ColorProducer,
    contentColor: ColorProducer,
    contentVariantColor: ColorProducer,
    onOpenArtist: (Long, String) -> Unit,
    artistCovers: Map<Long, String> = emptyMap(),
) {
    val data by remember(info, authorHint) {
        derivedStateOf {
            val current = info.value
            val author = current?.author ?: authorHint
            val artists = when {
                current?.kind != CollectionKind.ALBUM -> emptyList()
                current.artistNames.isNotEmpty() && current.artistNames.size == current.artistIds.size &&
                        current.artistIds.all { it > 0 } -> current.artistNames.zip(current.artistIds)
                    .map { (name, id) -> id to name }.distinctBy { it.first }

                current.artistNames.size <= 1 && current.primaryArtistId > 0 ->
                    listOf(current.primaryArtistId to current.primaryArtistName.ifBlank { author })

                else -> emptyList()
            }
            HeaderAuthorData(author, artists)
        }
    }
    val menuItems = remember(data.artists, onOpenArtist, contentVariantColor, artistCovers) {
        data.artists.map { (id, name) ->
            PopupMenuEntry.Item(
                text = name,
                leadingContent = { ArtistAvatar(artistCovers[id].orEmpty(), contentVariantColor) },
            ) { onOpenArtist(id, name) }
        }
    }
    PopupMenu(
        items = menuItems,
        anchor = PopupMenuAnchor.BottomCenter,
        containerColor = buttonColor,
        contentColor = contentColor,
        contentVariantColor = contentVariantColor,
    ) { openMenu ->
        Text(
            text = data.author,
            style = MaterialTheme.type.subHeadline,
            color = Color.White.copy(alpha = 0.5f),
            textAlign = TextAlign.Center,
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .graphicsLayer { blendMode = BlendMode.Plus }
                .then(
                    if (data.artists.isEmpty()) Modifier else Modifier.clickable(
                        interactionSource = null,
                        indication = AlphaIndication(),
                    ) {
                        if (data.artists.size == 1) data.artists.single()
                            .let { onOpenArtist(it.first, it.second) }
                        else openMenu()
                    }
                ),
        )
    }
}

@Composable
private fun HeaderMetadata(info: State<CollectionInfo?>, likedPlaylist: Boolean) {
    val meta by remember(info, likedPlaylist) {
        derivedStateOf {
            val current = info.value
            if (likedPlaylist) relativeAddedDay(current?.updateTimeMs ?: 0) else metaLine(current)
        }
    }
    if (meta.isNotEmpty()) {
        VGap(4.dp)
        Text(
            text = meta,
            style = MaterialTheme.type.footnote,
            color = Color.White.copy(alpha = 0.3f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer { blendMode = BlendMode.Plus },
        )
    }
}

@Composable
private fun HeaderInfoActions(
    info: State<CollectionInfo?>,
    likedPlaylist: Boolean,
    subBusy: State<Boolean>,
    buttonColor: ColorProducer,
    buttonIconColor: ColorProducer,
    contentColor: ColorProducer,
    contentVariantColor: ColorProducer,
    onShuffle: () -> Unit,
    onPlay: () -> Unit,
    onToggleSubscribed: () -> Unit,
    dailyRefreshBusy: State<Boolean>,
    onRefreshDaily: () -> Unit,
) {
    val canCollect by remember(info, likedPlaylist) {
        derivedStateOf {
            val current = info.value
            current != null && current.kind != CollectionKind.DAILY && !likedPlaylist
        }
    }
    val subscribed by remember(info) { derivedStateOf { info.value?.subscribed == true } }
    val canRefreshDaily by remember(info) {
        derivedStateOf { info.value?.let { it.kind == CollectionKind.DAILY && it.id == 0L } == true }
    }
    HeaderActions(
        canCollect = canCollect,
        subscribed = subscribed,
        subBusy = subBusy.value,
        buttonColor = buttonColor,
        buttonIconColor = buttonIconColor,
        leadingIconRes = R.drawable.shuffle,
        leadingLabel = "随机播放",
        onLeading = onShuffle,
        onPlay = onPlay,
        onToggleSubscribed = onToggleSubscribed,
        modifier = Modifier.fillMaxWidth(),
        trailingContent = if (canRefreshDaily) {
            {
                DailyRefreshAction(
                    busy = dailyRefreshBusy.value,
                    buttonColor = buttonColor,
                    buttonIconColor = buttonIconColor,
                    contentColor = contentColor,
                    contentVariantColor = contentVariantColor,
                    onRefresh = onRefreshDaily,
                )
            }
        } else null,
    )
}

@Composable
private fun DailyRefreshAction(
    busy: Boolean,
    buttonColor: ColorProducer,
    buttonIconColor: ColorProducer,
    contentColor: ColorProducer,
    contentVariantColor: ColorProducer,
    onRefresh: () -> Unit,
) {
    HeaderConfirmationAction(
        message = "确认刷新每日推荐？",
        actionLabel = "刷新",
        iconRes = R.drawable.music_reload,
        label = "刷新每日推荐",
        busy = busy,
        buttonColor = buttonColor,
        buttonIconColor = buttonIconColor,
        contentColor = contentColor,
        contentVariantColor = contentVariantColor,
        onConfirm = onRefresh,
    )
}

@Composable
private fun rememberPageColor(target: Color, label: String): ColorProducer =
    rememberColorProducer(
        animateColorAsState(
            targetValue = target,
            animationSpec = tween(durationMillis = PageColorMs),
            label = label,
        )
    )
