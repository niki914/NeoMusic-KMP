// githooks:ignore-file file-token-limit
package com.niki914.neomusic.home
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayingCoverIndicator
import com.niki914.neomusic.playback.pearmesh.memoryCoverPaletteKey
import com.niki914.neomusic.playback.pearmesh.rememberMemoryCoverRequest
import com.niki914.neomusic.ui.CollectionCard
import com.niki914.neomusic.ui.ExplicitText
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.ProgressView
import com.niki914.neomusic.ui.ReflectionTransformation
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.rememberAppleMusicFlingBehavior
import com.niki914.neomusic.ui.rememberCoverRequest
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.nevoit.kinetic.layout.KineticLazyRow
import com.nevoit.kinetic.layout.overscroll.rememberOffsetOverscrollEffect
import com.nevoit.material.core.component.CircleIconButton
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.core.layout.isScrolledPast
import com.nevoit.material.core.modifier.smoothGradient
import com.nevoit.material.navigation.NavigationCaller
import com.nevoit.material.navigation.navigationCaller
import com.nevoit.material.navigation.rememberNavigationCaller
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.tokens.Springs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private val CardWidth = 216.dp
private val CardRise = 72.dp
private val CardHeight = CardWidth + CardRise

private val CardPadding = 16.dp
private val MemoryLabelFont = FontFamily(Font(R.font.inter_display_regular, FontWeight.Normal))

private const val RadioTopTone = 20
private const val RadioBottomTone = 45

private const val RadioFadeMillis = 480

private const val CreditLines = 2

private const val CreditSeparator = ", "
private const val CreditSuffix = "等"

private const val Placeholder = "\u00A0"

private val ShelfPadding = 12.dp

private val PlaylistCardSize = 152.dp

typealias OpenCollection = (kind: CollectionKind, id: Long, titleHint: String, coverHint: String, authorHint: String, explicitHint: Boolean) -> Unit

typealias OpenCollectionFromCaller = (kind: CollectionKind, id: Long, titleHint: String, coverHint: String, authorHint: String, caller: NavigationCaller, explicitHint: Boolean) -> Unit

typealias OpenDisplayPage = (key: String, titleHint: String) -> Unit

typealias OpenLibraryAlbum = (id: Long, title: String, cover: String, author: String, explicitHint: Boolean) -> Unit

operator fun OpenCollection.invoke(
    kind: CollectionKind,
    id: Long,
    title: String,
    cover: String,
    author: String
) =
    invoke(kind, id, title, cover, author, false)

operator fun OpenCollectionFromCaller.invoke(
    kind: CollectionKind,
    id: Long,
    title: String,
    cover: String,
    author: String,
    caller: NavigationCaller
) =
    invoke(kind, id, title, cover, author, caller, false)

operator fun OpenLibraryAlbum.invoke(id: Long, title: String, cover: String, author: String) =
    invoke(id, title, cover, author, false)

@Composable
fun BoxScope.HomeRoute(
    viewModel: HomeViewModel,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onOpenCollection: OpenCollection,
    palette: CoverPalette? = null,
    onOpenMemoryCard: OpenCollectionFromCaller = { kind, id, title, cover, author, _, explicit ->
        onOpenCollection(kind, id, title, cover, author, explicit)
    },
    onOpenCard: OpenCollectionFromCaller = { kind, id, title, cover, author, _, explicit ->
        onOpenCollection(kind, id, title, cover, author, explicit)
    },
    onOpenDisplayPage: OpenDisplayPage = { _, _ -> },
    onOpenLogin: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnOpenLogin by rememberUpdatedState(onOpenLogin)
    LaunchedEffect(viewModel) {
        viewModel.authRequired.collect { currentOnOpenLogin() }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resolvedPalette = palette ?: remember(context, scope) { CoverPalette(context, scope) }
    val currentSongId by remember(connection) {
        connection.state.map { it.song?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val coverUrls = remember(state) {
        buildList {
            state.heroCards.forEach { addAll(it.covers) }
            state.shelves.forEach { shelf ->
                when (shelf) {
                    is CoverShelf -> shelf.content.dataOrNull.orEmpty().forEach { addAll(it.covers) }
                    is SongShelf -> shelf.content.dataOrNull?.songs.orEmpty().forEach { add(it.cover) }
                }
            }
            state.memoryShelf?.content?.dataOrNull?.forEach { addAll(it.image.covers) }
        }.distinct()
    }
    LaunchedEffect(coverUrls) { coverUrls.forEach(resolvedPalette::prefetch) }
    val onRetry: () -> Unit = { viewModel.refresh() }

    val listState = rememberLazyListState()
    val showTopShade by listState.isScrolledPast(0.dp)
    val topShadeAlpha = rememberTopShadeAlpha(showTopShade)
    // WHY: VerticalStack's default bottom padding is built on WindowInsets.navigationBarsIgnoringVisibility, so popup visibility changes never collapse this list.
    VerticalStack(
        state = listState,
        modifier = modifier.fillMaxSize().xiaomiListTopBlur { topShadeAlpha.value },
    ) {
        item(key = "home_title") { HomeTitle() }

        if (state.session == Session.LoggedOut && state.isEmpty && state.restored) {
            item(key = "home_login") {
                LoginCard(onOpenLogin, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }

        if ((!state.restored || state.isRefreshing) && state.isEmpty && state.error == null) {
            item(key = "home_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ProgressView(color = MaterialTheme.colors.contentVariant)
                }
            }
        }

        if (state.heroCards.isNotEmpty()) {
            item(key = "home_entries") {
                val rowState = rememberLazyListState()
                val flingBehavior = rememberAppleMusicFlingBehavior(
                    state = rowState,
                    itemWidth = CardWidth,
                    itemSpacing = ShelfPadding,
                    itemCount = state.heroCards.size
                )
                KineticLazyRow(
                    state = rowState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(flingBehavior.dragStartModifier),
                    contentPadding = PaddingValues(horizontal = ShelfPadding),
                    horizontalArrangement = Arrangement.spacedBy(ShelfPadding),
                    flingBehavior = flingBehavior,
                    overscrollEffect = rememberOffsetOverscrollEffect(rowState),
                    scrollIndicator = null,
                ) {
                    items(state.heroCards, key = { it.key }) { card ->
                        HomeLargeCard(
                            card = card,
                            onRetry = onRetry,
                            onOpen = onOpenCard,
                            onPlay = { viewModel.triggerQuickAction(it.actionKey) },
                            palette = resolvedPalette,
                            onOpenDisplayPage = onOpenDisplayPage,
                        )
                    }
                }
            }
        }

        state.shelves.forEach { shelf ->
            item(key = "home_shelf:${shelf.code}:${shelf.header.title}") {
                when (shelf) {
                    is CoverShelf -> HomeCoverSection(
                        shelf,
                        { viewModel.retryBlock(shelf.code) },
                        onOpenCard,
                        onOpenCollection,
                        onOpenDisplayPage = onOpenDisplayPage,
                    )
                    is SongShelf -> HomeSongSection(
                        section = shelf,
                        onPlay = { songs, index ->
                            viewModel.playSongs(
                                songs, index,
                                QueueSource(title = shelf.header.title),
                            )
                        },
                        onRetry = { viewModel.retryBlock(shelf.code) },
                        onOpenTitle = onOpenCollection,
                        connection = connection,
                        analysisStore = analysisStore,
                        currentSongId = currentSongId,
                        onOpenDisplayPage = onOpenDisplayPage,
                    )
                }
            }
        }

        state.memoryShelf?.let { memory ->
            item(key = "home_memories") {
                HomeMemorySection(
                    section = memory,
                    onRetry = onRetry,
                    onOpen = onOpenCard,
                    onOpenFluid = onOpenMemoryCard,
                    onOpenTitle = onOpenCollection,
                    palette = resolvedPalette,
                    onOpenDisplayPage = onOpenDisplayPage,
                )
            }
        }

        if (state.error != null && state.isEmpty) {
            item(key = "home_error") {
                LoadFailure(
                    onRetry = { viewModel.retry() },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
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

@Composable
private fun HomeTitle() {
    PageHeader(
        title = "主页",
        modifier = Modifier.padding(horizontal = 12.dp),
    )
}

@Composable
internal fun HomeLargeCard(
    card: HomeCard,
    onRetry: () -> Unit,
    onOpen: OpenCollectionFromCaller,
    onPlay: (HomeCardAction.QuickAction) -> Unit = {},
    palette: CoverPalette,
    modifier: Modifier = Modifier,
    onOpenDisplayPage: OpenDisplayPage = { _, _ -> },
) {
    val covers = rememberCovers(card.covers)
    LargeCardFrame(
        key = card.key,
        action = card.action,
        coverHint = card.covers.firstOrNull().orEmpty(),
        onOpen = onOpen,
        onPlay = onPlay,
        onOpenDisplayPage = onOpenDisplayPage,
        failed = card.failed,
        drawBackground = card.image !is HomeCardImage.ThreeCircles,
        modifier = modifier,
    ) {
        when (val image = card.image) {
            is HomeCardImage.Crop -> SingleCardImage(covers, palette, crop = true)
            is HomeCardImage.SquareBlur -> SingleCardImage(covers, palette)
            is HomeCardImage.ThreeCircles -> ThreeCirclesImage(image, palette)
        }
        if (card.image !is HomeCardImage.ThreeCircles) CardShade()
        CardTitle(card.title, card.failed, onRetry)
        Text(
            text = "NeoMusic",
            style = MaterialTheme.type.body.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp,
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.25f),
                    offset = Offset(0f, 1f),
                    blurRadius = 2f,
                ),
            ),
            color = Color.White.copy(alpha = 0.92f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 11.dp)
                .graphicsLayer { scaleX = 1.2f },
        )
    }
}

@Composable
private fun LargeCardFrame(
    key: Any,
    action: HomeCardAction,
    coverHint: String,
    onOpen: OpenCollectionFromCaller,
    modifier: Modifier = Modifier,
    onPlay: (HomeCardAction.QuickAction) -> Unit = {},
    onOpenDisplayPage: OpenDisplayPage = { _, _ -> },
    failed: Boolean = false,
    drawBackground: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = remember { RoundedRectangle(20.dp) }
    val caller = rememberNavigationCaller(
        shape, MaterialTheme.colors.pageBackground,
        key = key,
    )

    Box(
        modifier = modifier
            .width(CardWidth)
            .height(CardHeight)
            .then(
                if (action is HomeCardAction.Collection) Modifier.navigationCaller(caller)
                else Modifier.clip(shape)
            )
            .then(
                if (drawBackground) Modifier.background(MaterialTheme.colors.scrimNormal)
                else Modifier
            )
            .then(
                if (failed) Modifier else Modifier.clickable {
                    when (action) {
                        is HomeCardAction.Collection -> onOpen(
                            action.kind,
                            action.id,
                            action.title,
                            coverHint,
                            "",
                            caller,
                        )

                        is HomeCardAction.QuickAction -> onPlay(action)
                        is HomeCardAction.DisplayPage -> onOpenDisplayPage(action.key, action.title)
                    }
                }
            ),
        content = content,
    )
}

@Composable
private fun BoxScope.CardShade() {
    Box(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .height(CardRise * 2f)
            .smoothGradient(
                color = Color.Black,
                start = 0.0f,
                end = 1.5f,
                intensity = 0.5f,
            ),
    )
}

@Composable
private fun SingleCardImage(
    covers: CoverActualCandidates,
    palette: CoverPalette,
    crop: Boolean = false,
    meshCover: Boolean = false,
) {
    val context = LocalContext.current
    val imageModel =
        if (crop) rememberCoverRequest(covers.current) else coverModel(covers.current, meshCover)
    if (imageModel != null) AsyncImage(
        model = imageModel,
        contentDescription = null,
        onError = { covers.advance() },
        onSuccess = {
            if (meshCover) covers.current?.let {
                palette.prefetch(memoryCoverPaletteKey(context, it))
            }
        },
        contentScale = if (crop) ContentScale.Crop else ContentScale.FillBounds,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun BoxScope.CardTitle(title: HomeCardTitle, failed: Boolean, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .graphicsLayer { blendMode = BlendMode.Plus }
            .fillMaxWidth()
            .padding(horizontal = CardPadding)
            .padding(bottom = CardPadding),
    ) {
        when (title) {
            is HomeCardTitle.Artists -> {
                CardSubtitle(title.subtitle)
                VGap(2.dp)
                if (!failed) Text(
                    text = title.artists.toCredit().ifEmpty { Placeholder },
                    style = MaterialTheme.type.subHeadline,
                    color = Color.White.copy(alpha = 0.6f),
                    minLines = CreditLines,
                    maxLines = CreditLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            is HomeCardTitle.Headline -> {
                title.overline?.takeIf { it.isNotBlank() }?.let {
                    CardSubtitle(it)
                    VGap(2.dp)
                }
                Text(
                    text = title.title,
                    style = MaterialTheme.type.body,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                title.subtitle?.takeIf { it.isNotBlank() }?.let {
                    VGap(2.dp)
                    CardSubtitle(it)
                }
            }
        }
        if (failed) {
            LoadFailure(
                onRetry = onRetry,
                modifier = Modifier,
                color = Color.White.copy(alpha = 0.6f),
                retryColor = Color.White,
            )
        }
    }
}

@Composable
private fun CardSubtitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.type.subHeadline2,
        color = Color.White.copy(alpha = 0.4f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun MemoryPlaylistShelf(
    shelf: Section<List<MemoryHomeCard>>,
    onRetry: () -> Unit,
    onOpen: OpenCollectionFromCaller,
    onOpenFluid: OpenCollectionFromCaller,
    palette: CoverPalette,
) {
    val rowState = rememberLazyListState()
    val flingBehavior = rememberAppleMusicFlingBehavior(
        state = rowState,
        itemCount = shelf.dataOrNull.orEmpty().size,
        itemWidth = CardWidth,
        itemSpacing = ShelfPadding,
    )
    Box(Modifier.height(CardHeight)) {
        KineticLazyRow(
            state = rowState,
            modifier = Modifier
                .fillMaxWidth()
                .then(flingBehavior.dragStartModifier),
            contentPadding = PaddingValues(horizontal = ShelfPadding),
            horizontalArrangement = Arrangement.spacedBy(ShelfPadding),
            flingBehavior = flingBehavior,
            overscrollEffect = rememberOffsetOverscrollEffect(rowState),
            scrollIndicator = null,
        ) {
            items(shelf.dataOrNull.orEmpty(), key = { it.key }) { card ->
                HomeMemoryCard(card, onOpen, onOpenFluid, palette)
            }
        }
        if (shelf is Section.Failed) ShelfFailure(onRetry)
    }
}

@Composable
internal fun HomeMemoryCard(
    card: MemoryHomeCard,
    onOpen: OpenCollectionFromCaller,
    onOpenFluid: OpenCollectionFromCaller,
    palette: CoverPalette,
    modifier: Modifier = Modifier,
) {
    val covers = rememberCovers(card.image.covers)
    val fluid = card.image is MemoryCardImage.FluidGradient
    LargeCardFrame(
        key = Pair(card.key, fluid),
        action = card.action,
        coverHint = if (fluid) covers.current.orEmpty() else card.image.covers.firstOrNull()
            .orEmpty(),
        onOpen = if (fluid) onOpenFluid else onOpen,
        modifier = modifier,
    ) {
        when (card.image) {
            is HomeCardImage.Crop -> SingleCardImage(covers, palette, crop = true)
            is HomeCardImage.SquareBlur -> SingleCardImage(covers, palette)
            is MemoryCardImage.FluidGradient -> SingleCardImage(covers, palette, meshCover = true)
        }
        if (!fluid) CardShade()
        MemoryPlaylistLabel(card)
    }
}

@Composable
private fun BoxScope.MemoryPlaylistLabel(card: MemoryHomeCard) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        Column(modifier = Modifier.align(Alignment.BottomStart)) {
            Text(
                text = "回忆",
                style = MaterialTheme.type.title3.copy(
                    fontFamily = MemoryLabelFont,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                ),
                color = Color.White,
                modifier = Modifier
                    .padding(start = 12.dp, top = 48.dp)
                    .height(24.dp),
            )
            card.period.let { period ->
                VGap(12.dp)
                val startPadding = if (period.month != null) 12.dp else 6.dp
                val today = LocalDate.now()
                val currentPeriod = period.year == today.year &&
                        (period.month == null || period.month == today.monthValue)
                val numberStyle = TextStyle(
                    color = Color.White,
                    fontSize = 96.sp,
                    lineHeight = 96.sp,
                    fontFamily = MemoryLabelFont,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = (-4).sp,
                ).let { style ->
                    if (currentPeriod) style else style.copy(
                        brush = Brush.verticalGradient(
                            listOf(
                                Color.White,
                                Color.White.copy(alpha = 0.6f)
                            )
                        ),
                    )
                }
                Row(
                    modifier = Modifier
                        .padding(start = startPadding),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicText(
                        text = period.number,
                        style = numberStyle,
                        modifier = Modifier.alignByBaseline()
                    )
                    if (period.month != null) {
                        Text(
                            text = "月",
                            style = MaterialTheme.type.title3,
                            fontSize = 32.sp,
                            lineHeight = 40.sp,
                            fontWeight = FontWeight.Normal,
                            color = Color.White.copy(.5f),
                            modifier = Modifier.alignByBaseline()
                        )
                    }
                }
            }
        }
    }
    Column(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .padding(CardPadding),
    ) {
        Text(
            text = card.artists.toCredit(),
            style = MaterialTheme.type.subHeadline,
            color = Color.White.copy(alpha = 0.6f),
            minLines = CreditLines,
            maxLines = CreditLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer { blendMode = BlendMode.Plus },
        )
    }
}


@Composable
private fun BoxScope.ThreeCirclesImage(image: HomeCardImage.ThreeCircles, palette: CoverPalette) {
    val heroCover = image.main

    val cached = remember(heroCover) { palette.cached(heroCover) }
    var seed by remember(heroCover) { mutableStateOf(cached) }
    var colorReady by remember(heroCover) { mutableStateOf(cached != null) }
    LaunchedEffect(heroCover) {
        if (cached == null) seed = palette.seed(heroCover)
        colorReady = true
    }

    val imageTotal = image.covers.size
    var settled by remember(image) { mutableStateOf(emptySet<String>()) }
    val imagesReady = settled.size >= imageTotal

    val gate = remember(heroCover) { Animatable(if (cached != null) 1f else 0f) }
    LaunchedEffect(image, imagesReady, colorReady) {
        if (imagesReady && colorReady && gate.value < 1f) {
            gate.animateTo(1f, tween(RadioFadeMillis, easing = FastOutSlowInEasing))
        }
    }

    val fallback = MaterialTheme.colors.cardBackground

    Box(
        modifier = Modifier
            .matchParentSize()
            .graphicsLayer { alpha = gate.value }
            .drawBehind {
                val topColor = seed?.let { Color(it.primaryTone(RadioTopTone)) } ?: fallback
                val bottomColor = seed?.let { Color(it.primaryTone(RadioBottomTone)) } ?: fallback
                drawRect(Brush.verticalGradient(listOf(topColor, bottomColor)))
            },
    ) {
        if (heroCover.isNotEmpty()) {
            CardCircle(heroCover, size = 112.dp, x = 16.dp, y = 16.dp) {
                settled = settled + "hero"
            }
        }
        if (image.second.isNotEmpty()) {
            CardCircle(image.second, size = 80.dp, x = 120.dp, y = 88.dp) {
                settled = settled + "guest0"
            }
        }
        if (image.third.isNotEmpty()) {
            CardCircle(image.third, size = 64.dp, x = 56.dp, y = 136.dp) {
                settled = settled + "guest1"
            }
        }
    }
}

@Composable
private fun BoxScope.CardCircle(
    url: String,
    size: Dp,
    x: Dp,
    y: Dp,
    onSettled: () -> Unit = {},
) {
    AsyncImage(
        model = rememberCoverRequest(url),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { onSettled() },
        onError = { onSettled() },
        modifier = Modifier
            .align(Alignment.TopStart)
            .offset(x = x, y = y)
            .size(size)
            .clip(CircleShape),
    )
}

@Composable
internal fun PlaylistShelf(
    shelf: CoverShelf,
    onRetry: () -> Unit,
    onOpen: OpenCollectionFromCaller,
) {
    val listState = rememberLazyListState()
    val cards = shelf.content.dataOrNull.orEmpty()
    val flingBehavior = rememberAppleMusicFlingBehavior(
        state = listState,
        itemCount = cards.size,
        itemWidth = PlaylistCardSize,
        itemSpacing = ShelfPadding,
    )
    if (shelf.revealNewItems) {
        val firstId = cards.firstOrNull()?.id
        var previousFirstId by remember { mutableStateOf(firstId) }
        SideEffect {
            val previousId = previousFirstId
            if (firstId != previousId) {
                if (previousId != null && cards.any { it.id == previousId } &&
                    listState.firstVisibleItemIndex == 0 && !listState.isScrollInProgress
                ) {
                    listState.requestScrollToItem(0, listState.firstVisibleItemScrollOffset)
                }
                previousFirstId = firstId
            }
        }
    }
    Box {
        KineticLazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .then(flingBehavior.dragStartModifier),
            contentPadding = PaddingValues(horizontal = ShelfPadding),
            horizontalArrangement = Arrangement.spacedBy(ShelfPadding),
            flingBehavior = flingBehavior,
            overscrollEffect = rememberOffsetOverscrollEffect(listState),
            scrollIndicator = null,
        ) {
            items(cards, key = { it.id }) { card ->
                PlaylistCard(
                    card = card,
                    kind = card.kind,
                    showSubtitle = shelf.showSubtitle,
                    onClick = { caller ->
                        onOpen(
                            card.kind,
                            card.id,
                            card.title,
                            card.covers.firstOrNull().orEmpty(),
                            if (card.kind == CollectionKind.ALBUM) card.subtitle.orEmpty() else "",
                            caller,
                            card.explicit,
                        )
                    },
                )
            }
        }

        if (shelf.content is Section.Failed) {
            ShelfFailure(onRetry)
        }
    }
}

@Composable
internal fun StyleShelf(
    picks: Section<StylePicks>,
    onPlay: (List<Song>, Int) -> Unit,
    onRetry: () -> Unit,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    currentSongId: Long?,
    modifier: Modifier = Modifier,
) {
    val picksData = picks.dataOrNull
    val columns = picksData?.columns.orEmpty()
    val songs = picksData?.songs.orEmpty()
    val columnWidth = LocalWindowInfo.current.containerDpSize.width - 48.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
    ) {
        val rowState = rememberLazyListState()
        val flingBehavior = rememberAppleMusicFlingBehavior(
            state = rowState,
            itemCount = columns.size,
            itemWidth = columnWidth,
            itemSpacing = ShelfPadding,
        )
        KineticLazyRow(
            state = rowState,
            modifier = Modifier
                .fillMaxSize()
                .then(flingBehavior.dragStartModifier),
            contentPadding = PaddingValues(horizontal = ShelfPadding),
            horizontalArrangement = Arrangement.spacedBy(ShelfPadding),
            flingBehavior = flingBehavior,
            overscrollEffect = rememberOffsetOverscrollEffect(rowState),
            scrollIndicator = null,
        ) {
            itemsIndexed(columns) { index, column ->
                val start = columns.take(index).sumOf { it.size }
                SongColumn(
                    column = column,
                    startIndex = start,
                    songs = songs,
                    onPlay = onPlay,
                    connection = connection,
                    analysisStore = analysisStore,
                    currentSongId = currentSongId,
                    width = columnWidth,
                )
            }
        }

        if (picks is Section.Failed) {
            ShelfFailure(onRetry)
        }
    }
}

@Composable
private fun BoxScope.ShelfFailure(onRetry: () -> Unit) {
    LoadFailure(
        onRetry = onRetry,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .padding(horizontal = ShelfPadding),
    )
}

@Composable
private fun LazyItemScope.PlaylistCard(
    card: ShelfCard,
    kind: CollectionKind,
    showSubtitle: Boolean,
    onClick: (NavigationCaller) -> Unit,
    modifier: Modifier = Modifier,
) {
    val covers = rememberCovers(card.covers)

    CollectionCard(
        title = card.title,
        explicit = kind == CollectionKind.ALBUM && card.explicit,
        subtitle = if (showSubtitle) card.subtitle.orEmpty() else null,
        model = rememberCoverRequest(covers.current),
        onError = { covers.advance() },
        onClick = {},
        callerKey = Triple("home-shelf", kind, card.id),
        onClickFromCaller = onClick,
        modifier = modifier
            .animateItem(placementSpec = Springs.crisp())
            .width(PlaylistCardSize),
    )
}

@Composable
private fun SongColumn(
    column: List<Song>,
    startIndex: Int,
    songs: List<Song>,
    onPlay: (List<Song>, Int) -> Unit,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    currentSongId: Long?,
    width: Dp,
) {
    Column(
        modifier = Modifier.width(width),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        column.forEachIndexed { index, song ->
            SongRow(
                song = song,
                onClick = { onPlay(songs, startIndex + index) },
                connection = connection,
                analysisStore = analysisStore,
                isCurrent = song.id == currentSongId,
            )
        }
    }
}

@Composable
private fun SongRow(
    song: Song,
    onClick: () -> Unit,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedRectangle(8.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxHeight()
                .clip(RoundedRectangle(8.dp)),
        ) {
            AsyncImage(
                model = rememberCoverRequest(song.cover),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            PlayingCoverIndicator(isCurrent, connection, analysisStore, Modifier.matchParentSize())
        }
        HGap(12.dp)
        Column(modifier = Modifier.weight(1f)) {
            ExplicitText(
                text = song.name,
                explicit = song.explicit,
                explicitColor = MaterialTheme.colors.contentVariant,
                style = MaterialTheme.type.subHeadline,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colors.content,
                maxLines = 1,
            )
            Text(
                text = song.artistText,
                style = MaterialTheme.type.footnote,
                color = MaterialTheme.colors.contentVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CircleIconButton(
            iconRes = R.drawable.play_fill,
            label = "播放",
            background = Color.Transparent,
            tint = MaterialTheme.colors.content,
            onClick = onClick,
        )
    }
}

@Composable
private fun coverModel(url: String?, meshCover: Boolean = false): Any? {
    val context = LocalContext.current
    val density = LocalDensity.current
    val width = with(density) { CardWidth.roundToPx() }
    val height = with(density) { CardHeight.roundToPx() }

    if (meshCover) {
        if (url.isNullOrEmpty()) return null
        return rememberMemoryCoverRequest(
            url, width, height,
            ReflectionTransformation(
                context, squareDp = CardWidth.value, riseDp = CardRise.value,
                bleedDp = CardRise.value * 0.5f,
            ),
        )
    }

    return remember(url, width, height) {
        url?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(width, height)
                .transformations(
                    listOf(
                        ReflectionTransformation(
                            context = context,
                            squareDp = CardWidth.value,
                            riseDp = CardRise.value,
                            bleedDp = CardRise.value * 0.5f
                        ),
                    )
                )
                .crossfade(true)
                .build()
        }
    }
}

private class CoverActualCandidates(
    private val urls: List<String>,
    private val index: MutableIntState,
) {
    val current: String? get() = urls.getOrNull(index.intValue)

    fun advance() {
        if (index.intValue < urls.lastIndex) index.intValue++
    }
}

@Composable
private fun rememberCovers(covers: List<String>): CoverActualCandidates {
    val urls = remember(covers) { covers.filter { it.isNotEmpty() } }
    val index = remember(urls) { mutableIntStateOf(0) }
    return remember(urls, index) { CoverActualCandidates(urls, index) }
}

@Composable
private fun List<String>.toCredit(): String {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.type.footnote
    val width = with(LocalDensity.current) { (CardWidth - CardPadding * 2).roundToPx() }

    return remember(this, style, width) {
        if (isEmpty()) return@remember ""

        val constraints = Constraints(maxWidth = width)

        fun layoutOf(text: String) = measurer.measure(
            text = AnnotatedString(text),
            style = style,
            maxLines = CreditLines,
            constraints = constraints,
        )

        fun isTidy(text: String): Boolean {
            val layout = layoutOf(text)
            return !layout.hasVisualOverflow && layout.getLineStart(layout.lineCount - 1) != text.lastIndex
        }

        val builder = StringBuilder()
        var count = 0

        for (name in this) {
            val candidate = if (count == 0) name else builder.toString() + CreditSeparator + name
            val probe = layoutOf(candidate + CreditSuffix)

            if (count > 0 && probe.hasVisualOverflow) break

            if (count == 0) builder.append(name) else builder.append(CreditSeparator).append(name)
            count++

            if (probe.lineCount >= CreditLines) break
        }

        if (count > 0 && !isTidy(builder.toString() + CreditSuffix)) {
            val prefix = builder.toString() + CreditSeparator
            val companion = drop(count)
                .filter { isTidy(prefix + it + CreditSuffix) }
                .minByOrNull { it.length }
            if (companion != null) builder.append(CreditSeparator).append(companion)
        }

        builder.append(CreditSuffix).toString()
    }
}

@Composable
fun LoginCard(onOpenLogin: () -> Unit = {}, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(MaterialTheme.specs.cardShape)
            .aspectRatio(256f / 160f)
            .fillMaxWidth()
            .background(MaterialTheme.colors.scrimNormal)
            .clickable(onClick = onOpenLogin)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = "NeoMusic",
                style = MaterialTheme.type.title3,
                color = MaterialTheme.colors.content,
            )
            VGap(6.dp)
            Text(
                text = "登录网易云账号以开始使用",
                style = MaterialTheme.type.subHeadline,
                color = MaterialTheme.colors.contentVariant,
            )
        }
    }
}
