// githooks:ignore-file file-token-limit
package com.niki914.neomusic.detail

import com.niki914.neomusic.home.invoke

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.palette.CoverSeed
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.ReflectionTransformation
import com.niki914.neomusic.ui.SongMenuContent
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.niki914.neomusic.ui.TrackRow
import com.niki914.neomusic.ui.resolvePosition
import com.nevoit.material.core.animation.animatePremultipliedColorAsState
import com.nevoit.material.core.component.BottomPopupMenuScope
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.layout.LocalOverscrollVisualOffset
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.core.layout.isScrolledPast
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.navigation.LocalPageTransitionState
import com.nevoit.material.navigation.NavigationCaller
import com.nevoit.material.navigation.ReportNavigationBackground
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.local.ProvideContentColor
import com.nevoit.material.theme.tokens.Springs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map


private const val ArtistRankingSize = 5
private const val ArtistWorksPreviewSize = 16

@Composable
fun ArtistRoute(
    viewModel: CollectionViewModel,
    artistId: Long,
    nameHint: String = "",
    coverHint: String = "",
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    palette: CoverPalette? = null,
    likeStateFor: (Song) -> PlayerLikeUiState = { PlayerLikeUiState(songId = it.id, liked = null) },
    onToggleLike: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit = {},
    onOpenCollection: OpenCollection,
    onOpenArtistShelf: (section: ArtistShelfSection, artistName: String) -> Unit,
    onOpenAlbum: (Long, String) -> Unit = { albumId, name ->
        onOpenCollection(CollectionKind.ALBUM, albumId, name, "", "", false)
    },
    onOpenArtist: (Long, String) -> Unit = { artistId2, name ->
        onOpenCollection(CollectionKind.ARTIST, artistId2, name, "", "热门歌曲", false)
    },
    onOpenCredits: (Song) -> Unit = {},
    onOpenLogin: () -> Unit = {},
    onBack: () -> Unit,
    onOpenCard: OpenCollectionFromCaller? = null,
    onPaletteChanged: (CoverSeed?) -> Unit = {},
    onStatusBarAppearanceChanged: (Boolean?) -> Unit = {},
    onOpenArtistDetails: ((ArtistDetailsRequest) -> Unit)? = null,
    modifier: Modifier = Modifier,
) = MaterialTheme(
    darkTheme = true,
    specs = MaterialTheme.specs,
    type = MaterialTheme.type,
) {
    val kind = CollectionKind.ARTIST
    val id = artistId
    val titleHint = nameHint
    val coverHint = coverHint
    val authorHint = ""
    val localOpenDetails = LocalOpenArtistDetails.current
    val openDetails = onOpenArtistDetails ?: localOpenDetails
    val remoteState by viewModel.state.collectAsStateWithLifecycle()
    val state = remoteState
    var tracksRevealed by rememberSaveable(kind, id) { mutableStateOf(false) }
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

    val pageTransition = LocalPageTransitionState.current
    LaunchedEffect(viewModel, pageTransition) {
        pageTransition?.awaitNearlySettled()
        viewModel.revealTracks()
        tracksRevealed = true
    }

    val songs = state.songs.dataOrNull.orEmpty()

    val playingId by remember(connection) {
        connection.state.map { it.song?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = remember { connection.state.value.song?.id })
    val queueActions by remember(connection) {
        connection.queue.map { it.entries.isNotEmpty() to it.hasPendingInserts }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false to false)
    val queueSource = QueueSource(kind, id.toString(), title = viewModel.displayTitle)

    var coverHintFailed by remember(coverHint) { mutableStateOf(false) }
    val coverUrl = coverHint.takeUnless { coverHintFailed }.orEmpty()
        .ifEmpty { state.info.dataOrNull?.cover.orEmpty() }
    val paletteKey = coverUrl
    var seed by remember(paletteKey) { mutableStateOf(resolvedPalette.cached(paletteKey)) }
    LaunchedEffect(paletteKey) {
        if (paletteKey.isEmpty()) return@LaunchedEffect
        seed = resolvedPalette.seed(paletteKey)
    }
    SideEffect {
        onPaletteChanged(seed)
    }

    ArtistScreen(
        state = state,
        artist = true,
        revealed = tracksRevealed,
        likedPlaylist = false,
        incompleteAlbum = false,
        onShowFullAlbum = {},
        albumTrackNumbers = emptyMap(),
        displayTitle = viewModel.displayTitle,
        authorHint = authorHint,
        connection = connection,
        analysisStore = analysisStore,
        coverUrl = coverUrl,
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
        onRetryMoreWorks = viewModel::loadMoreWorks,
        onRetrySimilarSongs = viewModel::loadSimilarSongs,
        onOpenShelf = onOpenArtistShelf,
        songMenuContent = { song ->
            SongMenuContent(
                song = song,
                likeState = likeStateFor(song),
                onToggleLike = { onToggleLike(song) },
                onAddToPlaylist = { onAddToPlaylist(song) },
                onOpenAlbum = onOpenAlbum,
                onOpenArtist = onOpenArtist,
                onOpenCredits = onOpenCredits,
                currentCollection = CollectionKind.ARTIST to artistId,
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
        onToggleSubscribed = viewModel::toggleSubscribed,
        onInfo = {
            openDetails(
                ArtistDetailsRequest(
                    id = id,
                    name = viewModel.displayTitle,
                    cover = coverUrl,
                    description = state.biography.ifBlank { state.info.dataOrNull?.description.orEmpty() },
                    appleArtwork = "",
                )
            )
        },
        onRetry = viewModel::load,
        onBack = onBack,
        onShare = {
            val link = "https://music.163.com/artist?id=$id"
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
private fun ArtistScreen(
    state: CollectionViewModel.UiState,
    artist: Boolean,

    revealed: Boolean,
    likedPlaylist: Boolean,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    incompleteAlbum: Boolean,
    onShowFullAlbum: () -> Unit,
    albumTrackNumbers: Map<Long, Int>,
    displayTitle: String,
    authorHint: String,
    coverUrl: String,
    onCoverError: () -> Unit,
    playingId: Long?,
    seed: CoverSeed?,
    onStatusBarAppearanceChanged: (Boolean?) -> Unit,
    onPlay: (Int) -> Unit,
    onOpenAlbum: (CollectionInfo) -> Unit,
    onOpenAlbumFromCaller: ((CollectionInfo, NavigationCaller) -> Unit)?,
    onRetryMoreWorks: () -> Unit,
    onRetrySimilarSongs: () -> Unit,
    onOpenShelf: (section: ArtistShelfSection, artistName: String) -> Unit,
    songMenuContent: @Composable BottomPopupMenuScope.(Song) -> Unit,
    onToggleSubscribed: () -> Unit,
    onInfo: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = seed?.dark == true || MaterialTheme.darkTheme
    val backgroundColor by animateColorAsState(
        targetValue = seed?.primaryTone(if (dark) BgToneDark else BgToneLight)?.let { Color(it) }
            ?: MaterialTheme.colors.pageBackground,
        animationSpec = tween(durationMillis = 500),
        label = "artistBackground",
    )
    ReportNavigationBackground(rememberColorProducer(backgroundColor))

    val contentColor = if (dark) Color.White else Color.Black

    fun poleTone(darkTone: Double, lightTone: Double): Color? =
        seed?.primaryTone((if (dark) darkTone else lightTone).toInt())?.let(::Color)

    val contentVariantColor by animateColorAsState(
        targetValue = poleTone(VariantToneDark, VariantToneLight)
            ?: MaterialTheme.colors.contentVariant,
        animationSpec = tween(durationMillis = 500),
        label = "contentVariant",
    )

    val buttonColor by animateColorAsState(
        targetValue = poleTone(ButtonToneDark, ButtonToneLight)
            ?: MaterialTheme.colors.cardBackground,
        animationSpec = tween(durationMillis = 500),
        label = "buttonColor",
    )

    val buttonIconColor by animateColorAsState(
        targetValue = poleTone(ButtonIconToneDark, ButtonIconToneLight)
            ?: MaterialTheme.colors.content,
        animationSpec = tween(durationMillis = 500),
        label = "buttonIcon",
    )

    val itemBgColor by animateColorAsState(
        targetValue = poleTone(ItemBgToneDark, ItemBgToneLight)
            ?: MaterialTheme.colors.cardBackground,
        animationSpec = tween(durationMillis = 500),
        label = "itemBg",
    )

    val circleColor = animatePremultipliedColorAsState(
        targetValue = poleTone(CircleToneDark, CircleToneLight)
            ?: MaterialTheme.colors.iconButtonBackground,
        animationSpec = tween(durationMillis = 500),
        label = "circleColor",
    )

    val circleIconColor by animateColorAsState(
        targetValue = poleTone(CircleIconToneDark, CircleIconToneLight)
            ?: MaterialTheme.colors.onIconButton,
        animationSpec = tween(durationMillis = 500),
        label = "circleIcon",
    )

    val description = state.info.dataOrNull?.description.orEmpty().trim()

    val screenWidth = LocalWindowInfo.current.containerDpSize.width
    val listState = rememberLazyListState()
    val showTopShade by listState.isScrolledPast(screenWidth * 0.75f)
    ReportStatusBarAppearance(
        seed, showTopShade, rememberColorProducer(backgroundColor), onStatusBarAppearanceChanged,
    )
    val topShapeAlpha by animateFloatAsState(
        targetValue = if (showTopShade) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "topShadeAlpha",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
    ) {
        VerticalStack(
            state = listState,
            modifier = Modifier.fillMaxSize().xiaomiListTopBlur(
                shadeHeight = TopShadeContentHeight,
                background = rememberColorProducer(backgroundColor),
            ) { topShapeAlpha },
        ) {
            item(key = "header") {
                val info = state.info.dataOrNull
                val overscrollVisual = LocalOverscrollVisualOffset.current
                when {
                    state.info is Section.Failed && info == null -> InfoFailure(
                        onRetry = onRetry,
                        contentVariant = contentVariantColor,
                        retryColor = contentColor,
                    )

                    else -> HeaderBlock(
                        info = info,
                        likedPlaylist = likedPlaylist,
                        displayTitle = displayTitle,
                        coverUrl = coverUrl,
                        onCoverError = onCoverError,
                        backgroundColor = backgroundColor,
                        buttonColor = buttonColor,
                        buttonIconColor = buttonIconColor,
                        contentColor = contentColor,
                        contentVariantColor = contentVariantColor,
                        subBusy = state.subBusy,
                        onPlay = { onPlay(0) },
                        onInfo = onInfo,
                        onToggleSubscribed = onToggleSubscribed,
                        overscrollOffsetY = {
                            overscrollVisual?.let { it.visualOffset.y.coerceAtLeast(0f) } ?: 0f
                        },
                    )
                }
            }
            if (artist) {
                val openShelf = { section: ArtistShelfSection ->
                    onOpenShelf(section, displayTitle)
                }
                val works = state.artistAlbums.dataOrNull.orEmpty()
                val ranking = state.songs.dataOrNull.orEmpty().take(ArtistRankingSize)
                val settled = revealed &&
                        state.artistAlbums !is Section.Loading && state.songs !is Section.Loading
                val latest = works.filter { it.updateTimeMs > 0 }.maxByOrNull { it.updateTimeMs }
                if (settled && latest != null) {
                    item(key = "artist-latest") {
                        VGap(24.dp)
                        LatestReleaseCard(
                            album = latest,
                            content = contentColor,
                            contentVariant = contentVariantColor,
                            background = itemBgColor,
                            onClick = { onOpenAlbum(latest) },
                            modifier = Modifier.animateItem(
                                tween(200),
                                Springs.crisp(),
                                tween(200)
                            ),
                        )
                    }
                }
                if (settled && ranking.isNotEmpty()) {
                    item(key = "artist-ranking") {
                        val albumsById = remember(works) { works.associateBy { it.id } }
                        VGap(36.dp)
                        RecommendationTitle(
                            "歌曲排行", contentColor, contentVariantColor,
                            modifier = Modifier.animateItem(
                                tween(200),
                                Springs.crisp(),
                                tween(200)
                            ),
                            onClick = { openShelf(ArtistShelfSection.SONGS) },
                        )
                        VGap()
                        ranking.forEachIndexed { index, song ->
                            TrackRow(
                                song = song,
                                backgroundColor = itemBgColor,
                                showArtist = false,
                                index = null,
                                position = resolvePosition(ranking.size, index),
                                isPlaying = song.id == playingId,
                                content = contentColor,
                                contentVariant = contentVariantColor,
                                subtitle = rankingSubtitle(song, albumsById[song.albumId]),
                                isLiked = song.id in state.likedIds,
                                connection = connection,
                                analysisStore = analysisStore,
                                onClick = { onPlay(index) },
                                menuContent = { songMenuContent(song) },
                                modifier = Modifier.animateItem(
                                    tween(200),
                                    Springs.crisp(),
                                    tween(200)
                                )
                            )
                            if (index < ranking.size - 1) VGap(4.dp)
                        }
                    }
                }
                if (settled) item(key = "artist-albums") {
                    AlbumWorksSection(
                        title = "专辑",
                        albums = state.artistAlbums.mapData { list ->
                            list.asSequence()
                                .filterNot { it.isSingleOrEp() }
                                .take(ArtistWorksPreviewSize)
                                .toList()
                        },
                        content = contentColor,
                        contentVariant = contentVariantColor,
                        onOpenAlbum = onOpenAlbum,
                        onOpenAlbumFromCaller = onOpenAlbumFromCaller,
                        onOpenAll = { openShelf(ArtistShelfSection.ALBUMS) },
                        onRetry = onRetry,
                    )
                }
                if (settled) item(key = "artist-singles") {
                    AlbumWorksSection(
                        title = "单曲与EP",
                        albums = state.artistAlbums.mapData { list ->
                            list.asSequence()
                                .filter { it.isSingleOrEp() }
                                .take(ArtistWorksPreviewSize)
                                .toList()
                        },
                        content = contentColor,
                        contentVariant = contentVariantColor,
                        onOpenAlbum = onOpenAlbum,
                        onOpenAlbumFromCaller = onOpenAlbumFromCaller,
                        onOpenAll = { openShelf(ArtistShelfSection.SINGLES) },
                        onRetry = onRetry,
                    )
                }
            }
            if (!artist && !incompleteAlbum && description.isNotEmpty()) {
                item(key = "description") {
                    VGap(24.dp)
                    var expanded by rememberSaveable { mutableStateOf(false) }
                    Text(
                        text = description,
                        style = MaterialTheme.type.subHeadline,
                        lineHeight = 20.sp,
                        letterSpacing = 0.1.sp,
                        color = contentVariantColor,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .animateItem(tween(200), Springs.crisp(), tween(200))
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clickable { expanded = !expanded },
                    )
                }
            }
            if (!artist && state.info.dataOrNull != null) {
                val tracks = state.songs
                if (tracks is Section.Failed) {
                    item(key = "tracks-failed") {
                        LoadFailure(
                            onRetry = onRetry,
                            modifier = Modifier.padding(horizontal = PagePadding),
                            color = contentVariantColor,
                            retryColor = contentColor,
                        )
                    }
                } else {
                    val songs = tracks.dataOrNull.orEmpty()
                    if (songs.isNotEmpty()) {
                        item(key = "tracks-gap") {
                            VGap(24.dp)
                        }
                        itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                            TrackRow(
                                song = song,
                                backgroundColor = itemBgColor,
                                showArtist = song.artistText != state.info.dataOrNull?.author,
                                index = if (state.info.dataOrNull?.kind == CollectionKind.ALBUM) {
                                    albumTrackNumbers[song.id] ?: (index + 1)
                                } else null,
                                position = resolvePosition(songs.size, index),
                                isPlaying = song.id == playingId,
                                content = contentColor,
                                contentVariant = contentVariantColor,
                                showStar = !likedPlaylist,
                                isLiked = song.id in state.likedIds,
                                connection = connection,
                                analysisStore = analysisStore,
                                onClick = { onPlay(index) },
                                menuContent = { songMenuContent(song) },
                                modifier = Modifier
                                    .animateItem(tween(200), Springs.crisp(), tween(200)),
                            )
                            if (index < songs.size - 1) {
                                VGap(4.dp)
                            }
                        }
                        item(key = "footer") {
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
                                    color = contentVariantColor,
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

            if (incompleteAlbum && state.songs is Section.Ready) {
                item(key = "show-full-album") {
                    VGap()
                    ProvideContentColor(contentVariantColor) {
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

            if (state.info.dataOrNull?.kind == CollectionKind.ALBUM && state.songs is Section.Ready) {
                val info = state.info.dataOrNull
                if (info != null && info.primaryArtistId > 0) {
                    item(key = "more-works") {
                        AlbumWorksSection(
                            title = "更多${info.primaryArtistName}的作品",
                            albums = state.moreWorks,
                            content = contentColor,
                            contentVariant = contentVariantColor,
                            onOpenAlbum = onOpenAlbum,
                            onOpenAlbumFromCaller = onOpenAlbumFromCaller,
                            onRetry = onRetryMoreWorks,
                        )
                    }
                }
                item(key = "similar-songs") {
                    AlbumWorksSection(
                        title = "你可能也喜欢",
                        albums = state.similarAlbums,
                        content = contentColor,
                        contentVariant = contentVariantColor,
                        onOpenAlbum = onOpenAlbum,
                        onOpenAlbumFromCaller = onOpenAlbumFromCaller,
                        onRetry = onRetrySimilarSongs,
                    )
                }
            }
        }
        TopShade(
            color = backgroundColor,
            modifier = Modifier.height(TopShadeContentHeight),
            alpha = { topShapeAlpha },
        )
        BottomShade(color = backgroundColor)

        FloatingBar(
            onBack = onBack,
            onShare = onShare,
            background = rememberColorProducer(circleColor),
            tint = rememberColorProducer(circleIconColor),
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun HeaderBlock(
    info: CollectionInfo?,
    likedPlaylist: Boolean,
    displayTitle: String,
    coverUrl: String,
    onCoverError: () -> Unit,
    backgroundColor: Color,
    buttonColor: Color,
    buttonIconColor: Color,
    contentColor: Color,
    contentVariantColor: Color,
    subBusy: Boolean,
    onPlay: () -> Unit,
    onInfo: () -> Unit,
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
                    memoryCover = false,
                    onError = onCoverError,
                    modifier = Modifier.fillMaxSize(),
                    crossfadeFromMemory = true,
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(HeaderRise * HeaderGradientRiseMultiplier)
                .headerCoverGradient(rememberColorProducer(backgroundColor))
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ArtistTitle(title = displayTitle)

            VGap(24.dp)
            HeaderActions(
                canCollect = info != null && info.kind != CollectionKind.DAILY && !likedPlaylist,
                subscribed = info?.subscribed == true,
                subBusy = subBusy,
                leadingIconRes = R.drawable.info_circle,
                leadingLabel = "艺人资料",
                onLeading = onInfo,
                buttonColor = rememberColorProducer(buttonColor),
                buttonIconColor = rememberColorProducer(buttonIconColor),
                onPlay = onPlay,
                onToggleSubscribed = onToggleSubscribed,
                modifier = Modifier.fillMaxWidth(),
                trailingContent = if (info?.kind == CollectionKind.ARTIST && info.subscribed) {
                    {
                        HeaderConfirmationAction(
                            message = "确认取消关注该艺人？关注时长将清零。",
                            actionLabel = "取消关注",
                            iconRes = R.drawable.star_fill,
                            label = "已收藏",
                            busy = subBusy,
                            buttonColor = rememberColorProducer(buttonColor),
                            buttonIconColor = rememberColorProducer(buttonIconColor),
                            contentColor = rememberColorProducer(contentColor),
                            contentVariantColor = rememberColorProducer(contentVariantColor),
                            onConfirm = onToggleSubscribed,
                        )
                    }
                } else null,
            )
        }
    }
}

@Composable
private fun ArtistTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.type.title1Emphasized,
        lineHeight = 32.sp,
        color = Color.White,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { blendMode = BlendMode.Plus },
    )
}
