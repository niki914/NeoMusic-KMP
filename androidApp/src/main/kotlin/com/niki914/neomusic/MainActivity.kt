// githooks:ignore-file file-token-limit
package com.niki914.neomusic

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import com.nevoit.material.core.animation.LocalContinuousTransitionsEnabled
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.NavigationBar
import com.nevoit.material.core.component.NavigationBarItem
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.utility.clearBackground
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.navigation.CrossfadeNavContainer
import com.nevoit.material.navigation.NavigationHost
import com.nevoit.material.navigation.NavigationHostHandle
import com.nevoit.material.navigation.rememberNavigator
import com.nevoit.material.navigation.shape.DeviceCornerState
import com.nevoit.material.navigation.shape.LocalDeviceCorners
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.ThemeMode
import com.nevoit.material.theme.paletteColors
import com.nevoit.material.theme.rememberSystemSeedColor
import com.nevoit.material.theme.resolveDarkTheme
import com.niki914.neomusic.app.AppContainer
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.SearchConfiguration
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.detail.ArtistDetailsRequest
import com.niki914.neomusic.detail.ArtistDetailsSheet
import com.niki914.neomusic.detail.ArtistRoute
import com.niki914.neomusic.detail.ArtistShelfRoute
import com.niki914.neomusic.detail.ArtistShelfSection
import com.niki914.neomusic.detail.CollectionDescriptionSheet
import com.niki914.neomusic.detail.CollectionRoute
import com.niki914.neomusic.detail.DisplayPageRoute
import com.niki914.neomusic.detail.LocalOpenArtistDetails
import com.niki914.neomusic.detail.LocalOpenDescriptionSheet
import com.niki914.neomusic.home.HomeRoute
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.home.OpenDisplayPage
import com.niki914.neomusic.library.LibraryAlbumsRoute
import com.niki914.neomusic.library.LibraryArtistsRoute
import com.niki914.neomusic.library.LibraryLikedSongsRoute
import com.niki914.neomusic.library.LibraryPlaylistsRoute
import com.niki914.neomusic.library.LibraryRoute
import com.niki914.neomusic.library.LibrarySongsRoute
import com.niki914.neomusic.login.QrLoginScreen
import com.niki914.neomusic.palette.CoverSeed
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.playback.pearmesh.memoryCoverPaletteKey
import com.niki914.neomusic.playback.pearmesh.prepareMemoryCoverPalette
import com.niki914.neomusic.search.SearchRoute
import com.niki914.neomusic.search.rememberSearchPresentation
import com.niki914.neomusic.settings.SettingsScreen
import com.niki914.neomusic.ui.AddToPlaylistSheet
import com.niki914.neomusic.ui.BarToneDark
import com.niki914.neomusic.ui.BarToneLight
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.MenuActionToneDark
import com.niki914.neomusic.ui.MenuActionToneLight
import com.niki914.neomusic.ui.MiniContentToneDark
import com.niki914.neomusic.ui.MiniContentToneLight
import com.niki914.neomusic.ui.MiniVariantToneDark
import com.niki914.neomusic.ui.MiniVariantToneLight
import com.niki914.neomusic.ui.PlayerHostShell
import com.niki914.neomusic.ui.SongCreditsScreen
import com.niki914.neomusic.ui.rememberCoverRequest
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

private const val BarIndicatorToneDark = 20
private const val BarIndicatorToneLight = 90
private const val BarActiveIconToneDark = 90
private const val BarActiveIconToneLight = 30
private const val BarInactiveIconToneDark = 80
private const val BarInactiveIconToneLight = 40
private const val MiniPrimaryToneDark = 80
private const val MiniPrimaryToneLight = 40
private const val PlayerUnderlayScale = 0.92f

private data class NavItem(
    val iconRes: Int,
    val label: String,
)

private enum class NavItems(val item: NavItem) {
    Home(NavItem(iconRes = R.drawable.home, label = "主页")),
    Explore(NavItem(iconRes = R.drawable.square_grid_2x2, label = "探索")),
    Library(NavItem(iconRes = R.drawable.music_note_square_stack, label = "资料库")),
    Search(NavItem(iconRes = R.drawable.magnifyingglass, label = "搜索")),
}

private enum class MainDestinations {
    Home,
    Explore,
    Library,
    Search,
}

@Serializable
private sealed interface MainDestination {

    @Serializable
    data object Tabs : MainDestination

    @Serializable
    data object LibraryLikedSongs : MainDestination

    @Serializable
    data object LibraryPlaylists : MainDestination

    @Serializable
    data object LibraryArtists : MainDestination

    @Serializable
    data object LibraryAlbums : MainDestination

    @Serializable
    data object LibrarySongs : MainDestination

    @Serializable
    data class SongCredits(val song: Song) : MainDestination

    @Serializable
    data class DisplayPage(val key: String, val titleHint: String = "") : MainDestination

    @Serializable
    data class Collection(
        val kind: CollectionKind,
        val id: Long,
        val titleHint: String = "",
        val coverHint: String = "",
        val authorHint: String = "",
        val memoryCover: Boolean = false,
        val explicitHint: Boolean = false,
    ) : MainDestination

    @Serializable
    data class ArtistShelf(
        val artistId: Long,
        val section: ArtistShelfSection,
        val artistName: String = "",
    ) : MainDestination
}

class MainActivity : ComponentActivity() {

    private val container: AppContainer by lazy { AppContainer.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val corners = DeviceCornerState()

        setContent {
            val continuousTransitionsEnabled by container.playerUiPreferences.continuousTransitionsEnabled.collectAsState()
            val accentColor by container.playerUiPreferences.accentColor.collectAsState()
            val dynamicColorEnabled by container.playerUiPreferences.dynamicColorEnabled.collectAsState()
            val darkTheme = resolveDarkTheme(ThemeMode.SYSTEM)
            val useDynamic = dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val systemSeedColor = if (useDynamic) rememberSystemSeedColor() else accentColor.color
            val themeColors = remember(darkTheme, systemSeedColor, useDynamic) {
                paletteColors(isDark = darkTheme, accent = systemSeedColor, dynamic = useDynamic)
            }

            MaterialTheme(darkTheme = darkTheme, colors = themeColors) {
                RequestNotificationPermissionOnce()
                MainAppContent(container = container, corners = corners, continuousTransitionsEnabled = continuousTransitionsEnabled)
            }
        }

        val content = findViewById<View>(android.R.id.content)
        content.setOnApplyWindowInsetsListener { view, insets ->
            corners.update(view.rootWindowInsets ?: insets)
            view.onApplyWindowInsets(insets)
        }
        content.rootWindowInsets?.let(corners::update)
        content.requestApplyInsets()

        clearBackground()
    }
}

@Composable
private fun MainAppContent(
    container: AppContainer,
    corners: DeviceCornerState,
    continuousTransitionsEnabled: Boolean,
) {
    val context = LocalContext.current
    val memoryNavigationScope = rememberCoroutineScope()
    val navigator = rememberNavigator<MainDestination>(MainDestination.Tabs)
    var hostHandle by remember { mutableStateOf<NavigationHostHandle?>(null) }
    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var qrLoginOpen by rememberSaveable { mutableStateOf(false) }
    var descriptionSheetText by rememberSaveable { mutableStateOf<String?>(null) }
    var descriptionSheetHtml by rememberSaveable { mutableStateOf<String?>(null) }
    var artistDetailsRequest by remember { mutableStateOf<ArtistDetailsRequest?>(null) }
    var addToPlaylistSong by remember { mutableStateOf<Song?>(null) }
    var playerDestination by remember { mutableStateOf<MainDestination?>(null) }

    val likeState by container.playerLikeViewModel.state.collectAsState()
    val libraryState by container.libraryViewModel.uiState.collectAsState()
    val listGradientBlurEnabled by container.playerUiPreferences.listGradientBlurEnabled.collectAsState()

    val likeStateFor: (Song) -> PlayerLikeUiState = remember(libraryState.likedIds) {
        { song ->
            PlayerLikeUiState(
                songId = song.id,
                liked = song.id in libraryState.likedIds,
                busy = false,
            )
        }
    }
    val onToggleSongLike: (Song) -> Unit = remember(container.libraryViewModel) {
        { song -> container.libraryViewModel.toggleLike(song) }
    }

    LaunchedEffect(container.playerLikeViewModel) {
        container.playerLikeViewModel.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(container.playerLikeViewModel) {
        container.playerLikeViewModel.authRequired.collect { qrLoginOpen = true }
    }
    LaunchedEffect(container.homeViewModel) {
        container.homeViewModel.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(container.libraryViewModel) {
        container.libraryViewModel.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(container.libraryViewModel) {
        container.libraryViewModel.authRequired.collect { qrLoginOpen = true }
    }
    LaunchedEffect(container.playbackConnection) {
        container.playbackConnection.authRequired.collect { qrLoginOpen = true }
    }

    val pagePaletteSeeds = remember { mutableStateMapOf<Long, CoverSeed?>() }
    val pageStatusBarIcons = remember { mutableStateMapOf<Long, Boolean?>() }
    LaunchedEffect(navigator.backStack) {
        val retainedIds = navigator.backStack.map { it.id }.toSet()
        pagePaletteSeeds.keys.retainAll(retainedIds)
        pageStatusBarIcons.keys.retainAll(retainedIds)
    }

    val currentEntry = navigator.current
    val coverHint = when (val destination = currentEntry.destination) {
        is MainDestination.Collection -> if (destination.memoryCover) {
            memoryCoverPaletteKey(context, destination.coverHint)
        } else {
            destination.coverHint
        }
        MainDestination.LibraryLikedSongs -> libraryState.likedSongs.firstOrNull()?.cover
        else -> null
    }
    val hintedBarSeed by key(coverHint) {
        produceState<CoverSeed?>(initialValue = coverHint?.let { container.coverPalette.cached(it) }) {
            value = coverHint?.let { container.coverPalette.seed(it) }
        }
    }
    val artistPage = (currentEntry.destination as? MainDestination.Collection)?.kind == CollectionKind.ARTIST
    val barSeed = if (pagePaletteSeeds.containsKey(currentEntry.id)) {
        pagePaletteSeeds[currentEntry.id]
    } else {
        hintedBarSeed
    }
    val barDark = artistPage || barSeed?.dark == true || MaterialTheme.darkTheme
    val barColors = if (artistPage && !MaterialTheme.darkTheme) {
        remember { paletteColors(isDark = true) }
    } else {
        MaterialTheme.colors
    }
    fun barTone(darkTone: Int, lightTone: Int): Color? =
        barSeed?.primaryTone(if (barDark) darkTone else lightTone)?.let(::Color)

    val barContainerColor = animateColorAsState(
        targetValue = barTone(BarToneDark, BarToneLight) ?: barColors.cardBackground,
        animationSpec = tween(durationMillis = 400),
        label = "barContainer",
    )
    val menuContainerColor = animateColorAsState(
        targetValue = barTone(BarToneDark, BarToneLight) ?: barColors.elevatedCardBackground,
        animationSpec = tween(durationMillis = 400),
        label = "menuContainer",
    )
    val menuActionContainerColor = animateColorAsState(
        targetValue = barTone(MenuActionToneDark, MenuActionToneLight) ?: barColors.menuActionBackground,
        animationSpec = tween(durationMillis = 400),
        label = "menuActionContainer",
    )
    val menuActionContentColor = animateColorAsState(
        targetValue = barTone(MiniContentToneDark, MiniContentToneLight) ?: barColors.onMenuAction,
        animationSpec = tween(durationMillis = 400),
        label = "menuActionContent",
    )
    val barIndicatorColor = animateColorAsState(
        targetValue = barTone(BarIndicatorToneDark, BarIndicatorToneLight) ?: barColors.navigationBarIndicator,
        animationSpec = tween(durationMillis = 400),
        label = "barIndicator",
    )
    val barActiveIconColor = animateColorAsState(
        targetValue = barTone(BarActiveIconToneDark, BarActiveIconToneLight) ?: barColors.onNavigationBarIndicator,
        animationSpec = tween(durationMillis = 400),
        label = "barActiveIcon",
    )
    val barInactiveIconColor = animateColorAsState(
        targetValue = barTone(BarInactiveIconToneDark, BarInactiveIconToneLight) ?: barColors.navigationBarInactiveIcon,
        animationSpec = tween(durationMillis = 400),
        label = "barInactiveIcon",
    )
    val miniContentColor = animateColorAsState(
        targetValue = barTone(MiniContentToneDark, MiniContentToneLight) ?: barColors.content,
        animationSpec = tween(durationMillis = 400),
        label = "miniContent",
    )
    val miniVariantColor = animateColorAsState(
        targetValue = barTone(MiniVariantToneDark, MiniVariantToneLight) ?: barColors.contentVariant,
        animationSpec = tween(durationMillis = 400),
        label = "miniVariant",
    )
    val miniPrimaryColor = animateColorAsState(
        targetValue = barTone(MiniPrimaryToneDark, MiniPrimaryToneLight) ?: barColors.primary,
        animationSpec = tween(durationMillis = 400),
        label = "miniPrimary",
    )

    CompositionLocalProvider(
        LocalDeviceCorners provides corners,
        LocalContinuousTransitionsEnabled provides continuousTransitionsEnabled,
        LocalOpenDescriptionSheet provides { text, html ->
            descriptionSheetHtml = html
            descriptionSheetText = text
        },
        LocalOpenArtistDetails provides { request ->
            artistDetailsRequest = request
        },
    ) {
        PlayerHostShell(
            connection = container.playbackConnection,
            controller = container.playerUiController,
            analysisStore = container.audioAnalysisStore,
            lyricsRepository = container.lyricsRepository,
            sleepTimer = container.sleepTimer,
            preferencesStore = container.preferencesStore,
            uiPreferences = container.playerUiPreferences,
            likeState = likeState,
            onToggleLike = container.playerLikeViewModel::toggle,
            onOpenArtist = { artistId, name ->
                playerDestination = MainDestination.Collection(
                    kind = CollectionKind.ARTIST,
                    id = artistId,
                    titleHint = name,
                    authorHint = "热门歌曲",
                )
                container.playerUiController.close()
            },
            onOpenAlbum = { albumId, name ->
                playerDestination = MainDestination.Collection(
                    kind = CollectionKind.ALBUM,
                    id = albumId,
                    titleHint = name,
                )
                container.playerUiController.close()
            },
            onAddToPlaylist = { song -> addToPlaylistSong = song },
            onOpenCredits = { song ->
                playerDestination = MainDestination.SongCredits(song)
                container.playerUiController.close()
            },
            sheetOpen = settingsOpen || qrLoginOpen || descriptionSheetText != null || artistDetailsRequest != null || addToPlaylistSong != null,
            pageDarkStatusBarIcons = pageStatusBarIcons[currentEntry.id],
            barContainerColor = rememberColorProducer(barContainerColor),
            menuContainerColor = rememberColorProducer(menuContainerColor),
            miniContentColor = rememberColorProducer(miniContentColor),
            miniVariantColor = rememberColorProducer(miniVariantColor),
            miniPrimaryColor = rememberColorProducer(miniPrimaryColor),
            menuActionContainerColor = rememberColorProducer(menuActionContainerColor),
            menuActionContentColor = rememberColorProducer(menuActionContentColor),
            bottomBar = {
                NavigationBar(
                    items = NavItems.entries.map { entry ->
                        NavigationBarItem(
                            icon = painterResource(entry.item.iconRes),
                            label = entry.item.label,
                        )
                    },
                    selectedIndex = selectedIndex,
                    onSelect = { index ->
                        val returnToCaller = index == selectedIndex
                        selectedIndex = index
                        hostHandle?.closeToRoot(returnToCaller = returnToCaller)
                    },
                    containerColor = rememberColorProducer(barContainerColor),
                    indicatorColor = rememberColorProducer(barIndicatorColor),
                    activeIconColor = rememberColorProducer(barActiveIconColor),
                    inactiveIconColor = rememberColorProducer(barInactiveIconColor),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            overlayContent = {
                if (settingsOpen) {
                    SettingsScreen(
                        viewModel = container.settingsViewModel,
                        cacheViewModel = container.cacheViewModel,
                        uiPreferences = container.playerUiPreferences,
                        onOpenQrLogin = { qrLoginOpen = true },
                        onBack = { settingsOpen = false },
                        previewConnection = container.playbackConnection,
                        previewPalette = container.coverPalette,
                    )
                }
                descriptionSheetText?.let { text ->
                    CollectionDescriptionSheet(
                        text = text,
                        html = descriptionSheetHtml,
                        onDismissed = {
                            descriptionSheetText = null
                            descriptionSheetHtml = null
                        },
                        listBlurEnabled = listGradientBlurEnabled,
                    )
                }
                artistDetailsRequest?.let { request ->
                    ArtistDetailsSheet(
                        request = request,
                        onDismissed = { artistDetailsRequest = null },
                        palette = container.coverPalette,
                        listBlurEnabled = listGradientBlurEnabled,
                    )
                }
                addToPlaylistSong?.let { song ->
                    key(song.id) {
                        AddToPlaylistSheet(
                            viewModel = container.libraryViewModel,
                            song = song,
                            onDismissed = {
                                if (addToPlaylistSong?.id == song.id) addToPlaylistSong = null
                            },
                        )
                    }
                }
                if (qrLoginOpen) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colors.pageBackground),
                    ) {
                        QrLoginScreen(
                            viewModel = container.qrLoginViewModel,
                            onDismiss = { qrLoginOpen = false },
                            onLoginSuccess = {
                                qrLoginOpen = false
                                container.homeViewModel.refresh()
                                container.libraryViewModel.refresh()
                            },
                        )
                    }
                }
            },
        ) {
            NavigationHost(
                navigator = navigator,
                callerUnderlayScale = PlayerUnderlayScale,
                transitionBackground = MaterialTheme.colors.pageBackground,
                onHostReady = { hostHandle = it },
            ) {
                val pageId = entry.id
                if (entry.id == navigator.current.id) {
                    LaunchedEffect(playerDestination) {
                        playerDestination?.let { dest ->
                            playerDestination = null
                            navigate(dest)
                        }
                    }
                }
                val onPagePaletteChanged = remember(pageId, navigator) {
                    { seed: CoverSeed? ->
                        if (navigator.backStack.any { it.id == pageId }) {
                            pagePaletteSeeds[pageId] = seed
                        }
                    }
                }
                val onPageStatusBarAppearanceChanged = remember(pageId, navigator) {
                    { darkIcons: Boolean? ->
                        if (navigator.backStack.any { it.id == pageId }) {
                            pageStatusBarIcons[pageId] = darkIcons
                        }
                    }
                }
                val openCollection: OpenCollection = { kind, id, titleHint, coverHint, authorHint, explicitHint ->
                    navigate(
                        MainDestination.Collection(
                            kind = kind,
                            id = id,
                            titleHint = titleHint,
                            coverHint = coverHint,
                            authorHint = authorHint,
                            explicitHint = explicitHint,
                        )
                    )
                }
                val openCollectionFromCaller: OpenCollectionFromCaller =
                    { kind, id, title, cover, author, caller, explicitHint ->
                        navigate(
                            MainDestination.Collection(
                                kind = kind,
                                id = id,
                                titleHint = title,
                                coverHint = cover,
                                authorHint = author,
                                explicitHint = explicitHint,
                            ),
                            caller,
                        )
                    }

                when (val dest = destination) {
                    MainDestination.Tabs -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colors.pageBackground),
                    ) {
                        MainTabs(
                            container = container,
                            selectedIndex = selectedIndex,
                            likeStateFor = likeStateFor,
                            onToggleLike = onToggleSongLike,
                            onAddToPlaylist = { song -> addToPlaylistSong = song },
                            onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                            onOpenCollection = openCollection,
                            onOpenCard = openCollectionFromCaller,
                            onOpenMemoryPlaylist = { kind, id, title, cover, author, caller, explicitHint ->
                                val origin = navigator.current.id
                                memoryNavigationScope.launch {
                                    prepareMemoryCoverPalette(context, cover, container.coverPalette)
                                    if (navigator.current.id == origin) {
                                        navigate(
                                            MainDestination.Collection(
                                                kind = kind,
                                                id = id,
                                                titleHint = title,
                                                coverHint = cover,
                                                authorHint = author,
                                                memoryCover = true,
                                                explicitHint = explicitHint,
                                            ),
                                            caller,
                                        )
                                    }
                                }
                            },
                            onOpenDisplayPage = { key, title ->
                                navigate(MainDestination.DisplayPage(key, title))
                            },
                            onOpenLibraryLikedSongs = { navigate(MainDestination.LibraryLikedSongs) },
                            onOpenLibraryPlaylists = { navigate(MainDestination.LibraryPlaylists) },
                            onOpenLibraryArtists = { navigate(MainDestination.LibraryArtists) },
                            onOpenLibraryAlbums = { navigate(MainDestination.LibraryAlbums) },
                            onOpenLibrarySongs = { navigate(MainDestination.LibrarySongs) },
                            onOpenSettings = { settingsOpen = true },
                            onOpenLogin = { qrLoginOpen = true },
                            listBlurEnabled = listGradientBlurEnabled,
                        )
                    }

                    MainDestination.LibraryLikedSongs -> Box(Modifier.fillMaxSize()) {
                        LibraryLikedSongsRoute(
                            viewModel = container.libraryViewModel,
                            connection = container.playbackConnection,
                            analysisStore = container.audioAnalysisStore,
                            onBack = { back() },
                            onOpenCollection = openCollection,
                            onAddToPlaylist = { song -> addToPlaylistSong = song },
                            onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                            onOpenLogin = { qrLoginOpen = true },
                            renderLikedCollection = { likedPlaylist ->
                                val likedVm = remember(pageId, likedPlaylist.id) {
                                    container.createCollectionViewModel(
                                        kind = CollectionKind.PLAYLIST,
                                        id = likedPlaylist.id,
                                        titleHint = likedPlaylist.name,
                                    )
                                }
                                DisposableEffect(pageId, likedPlaylist.id) {
                                    onDispose { likedVm.close() }
                                }
                                CollectionRoute(
                                    viewModel = likedVm,
                                    kind = CollectionKind.PLAYLIST,
                                    id = likedPlaylist.id,
                                    titleHint = likedPlaylist.name,
                                    coverHint = likedPlaylist.cover,
                                    authorHint = likedPlaylist.creator,
                                    connection = container.playbackConnection,
                                    analysisStore = container.audioAnalysisStore,
                                    palette = container.coverPalette,
                                    likeStateFor = likeStateFor,
                                    onToggleLike = onToggleSongLike,
                                    onAddToPlaylist = { song -> addToPlaylistSong = song },
                                    onOpenCollection = openCollection,
                                    onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                                    onOpenLogin = { qrLoginOpen = true },
                                    onBack = { back() },
                                    onOpenCard = openCollectionFromCaller,
                                    onStatusBarAppearanceChanged = onPageStatusBarAppearanceChanged,
                                    onPaletteChanged = onPagePaletteChanged,
                                )
                            },
                        )
                    }

                    MainDestination.LibraryPlaylists -> Box(Modifier.fillMaxSize()) {
                        LibraryPlaylistsRoute(
                            viewModel = container.libraryViewModel,
                            palette = container.coverPalette,
                            onBack = { back() },
                            onOpenCollection = openCollection,
                        )
                    }

                    MainDestination.LibraryArtists -> Box(Modifier.fillMaxSize()) {
                        LibraryArtistsRoute(
                            viewModel = container.libraryViewModel,
                            palette = container.coverPalette,
                            onBack = { back() },
                            onOpenCollection = openCollection,
                        )
                    }

                    MainDestination.LibraryAlbums -> Box(Modifier.fillMaxSize()) {
                        LibraryAlbumsRoute(
                            viewModel = container.libraryViewModel,
                            palette = container.coverPalette,
                            onBack = { back() },
                            onOpenCollection = openCollection,
                            onOpenAlbumCard = openCollectionFromCaller,
                        )
                    }

                    MainDestination.LibrarySongs -> Box(Modifier.fillMaxSize()) {
                        LibrarySongsRoute(
                            viewModel = container.libraryViewModel,
                            connection = container.playbackConnection,
                            analysisStore = container.audioAnalysisStore,
                            onBack = { back() },
                            onOpenCollection = openCollection,
                            onAddToPlaylist = { song -> addToPlaylistSong = song },
                            onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                            onOpenLogin = { qrLoginOpen = true },
                        )
                    }

                    is MainDestination.Collection -> {
                        val collectionVm = remember(pageId) {
                            container.createCollectionViewModel(
                                kind = dest.kind,
                                id = dest.id,
                                titleHint = dest.titleHint,
                            )
                        }
                        DisposableEffect(pageId) { onDispose { collectionVm.close() } }
                        if (dest.kind == CollectionKind.ARTIST) {
                            ArtistRoute(
                                viewModel = collectionVm,
                                artistId = dest.id,
                                nameHint = dest.titleHint,
                                coverHint = dest.coverHint,
                                connection = container.playbackConnection,
                                analysisStore = container.audioAnalysisStore,
                                palette = container.coverPalette,
                                likeStateFor = likeStateFor,
                                onToggleLike = onToggleSongLike,
                                onAddToPlaylist = { song -> addToPlaylistSong = song },
                                onOpenCollection = openCollection,
                                onOpenArtistShelf = { section, artistName ->
                                    navigate(
                                        MainDestination.ArtistShelf(
                                            artistId = dest.id,
                                            section = section,
                                            artistName = artistName,
                                        )
                                    )
                                },
                                onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                                onOpenLogin = { qrLoginOpen = true },
                                onBack = { back() },
                                onOpenCard = openCollectionFromCaller,
                                onStatusBarAppearanceChanged = onPageStatusBarAppearanceChanged,
                                onPaletteChanged = onPagePaletteChanged,
                            )
                        } else {
                            CollectionRoute(
                                viewModel = collectionVm,
                                kind = dest.kind,
                                id = dest.id,
                                titleHint = dest.titleHint,
                                coverHint = dest.coverHint,
                                authorHint = dest.authorHint,
                                explicitHint = dest.explicitHint,
                                connection = container.playbackConnection,
                                analysisStore = container.audioAnalysisStore,
                                palette = container.coverPalette,
                                likeStateFor = likeStateFor,
                                onToggleLike = onToggleSongLike,
                                onAddToPlaylist = { song -> addToPlaylistSong = song },
                                onOpenCollection = openCollection,
                                onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                                onOpenLogin = { qrLoginOpen = true },
                                onBack = { back() },
                                onOpenCard = openCollectionFromCaller,
                                onStatusBarAppearanceChanged = onPageStatusBarAppearanceChanged,
                                memoryCover = dest.memoryCover,
                                onPaletteChanged = onPagePaletteChanged,
                            )
                        }
                    }

                    is MainDestination.ArtistShelf -> {
                        val shelfVm = remember(pageId) {
                            container.createArtistShelfViewModel(
                                artistId = dest.artistId,
                                section = dest.section,
                            )
                        }
                        DisposableEffect(pageId) { onDispose { shelfVm.close() } }
                        Box(Modifier.fillMaxSize()) {
                            ArtistShelfRoute(
                                viewModel = shelfVm,
                                artistId = dest.artistId,
                                artistName = dest.artistName,
                                section = dest.section,
                                connection = container.playbackConnection,
                                analysisStore = container.audioAnalysisStore,
                                onBack = { back() },
                                onOpenCollection = openCollection,
                                onOpenCard = openCollectionFromCaller,
                                palette = container.coverPalette,
                                onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                                onAddToPlaylist = { song -> addToPlaylistSong = song },
                                likeStateFor = likeStateFor,
                                onToggleLike = onToggleSongLike,
                                onOpenLogin = { qrLoginOpen = true },
                            )
                        }
                    }

                    is MainDestination.DisplayPage -> {
                        val displayVm = remember(pageId) {
                            container.createDisplayPageViewModel(
                                pageKey = dest.key,
                                titleHint = dest.titleHint,
                            )
                        }
                        DisposableEffect(pageId) { onDispose { displayVm.close() } }
                        Box(Modifier.fillMaxSize()) {
                            DisplayPageRoute(
                                viewModel = displayVm,
                                pageKey = dest.key,
                                titleHint = dest.titleHint,
                                connection = container.playbackConnection,
                                analysisStore = container.audioAnalysisStore,
                                onOpenCollection = openCollection,
                                onBack = { back() },
                                onOpenCard = openCollectionFromCaller,
                                palette = container.coverPalette,
                                onOpenCredits = { song -> navigate(MainDestination.SongCredits(song)) },
                                onAddToPlaylist = { song -> addToPlaylistSong = song },
                                likeStateFor = likeStateFor,
                                onToggleLike = onToggleSongLike,
                                onOpenLogin = { qrLoginOpen = true },
                            )
                        }
                    }

                    is MainDestination.SongCredits -> SongCreditsScreen(
                        song = dest.song,
                        onBack = { back() },
                        onOpenCollection = openCollection,
                        connection = container.playbackConnection,
                        likeStateFor = likeStateFor,
                        onToggleLike = onToggleSongLike,
                        onAddToPlaylist = { song -> addToPlaylistSong = song },
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxScope.MainTabs(
    container: AppContainer,
    selectedIndex: Int,
    likeStateFor: (Song) -> PlayerLikeUiState,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onOpenCredits: (Song) -> Unit,
    onOpenCollection: OpenCollection,
    onOpenCard: OpenCollectionFromCaller,
    onOpenMemoryPlaylist: OpenCollectionFromCaller,
    onOpenDisplayPage: OpenDisplayPage,
    onOpenLibraryLikedSongs: () -> Unit,
    onOpenLibraryPlaylists: () -> Unit,
    onOpenLibraryArtists: () -> Unit,
    onOpenLibraryAlbums: () -> Unit,
    onOpenLibrarySongs: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogin: () -> Unit,
    listBlurEnabled: Boolean,
) {
    val homeState by container.homeViewModel.uiState.collectAsState()
    val avatarUrl = (homeState.session as? Session.LoggedIn)?.profile?.avatarUrl?.takeIf { it.isNotBlank() }
    val search = rememberSearchPresentation(SearchConfiguration.Default)
    val searchSelected = selectedIndex == MainDestinations.Search.ordinal
    val searching = searchSelected && search.active
    val avatarNavigationAlpha = remember { Animatable(if (searchSelected) 0f else 1f) }
    LaunchedEffect(searchSelected) {
        avatarNavigationAlpha.animateTo(if (searchSelected) 0f else 1f, tween(200))
    }

    CrossfadeNavContainer(
        destination = MainDestinations.entries[selectedIndex],
        destinations = MainDestinations.entries,
        backgroundColor = MaterialTheme.colors.pageBackground,
    ) { destination ->
        when (destination) {
            MainDestinations.Home -> HomeRoute(
                viewModel = container.homeViewModel,
                connection = container.playbackConnection,
                analysisStore = container.audioAnalysisStore,
                onOpenCollection = onOpenCollection,
                palette = container.coverPalette,
                onOpenMemoryCard = onOpenMemoryPlaylist,
                onOpenCard = onOpenCard,
                onOpenDisplayPage = onOpenDisplayPage,
                onOpenLogin = onOpenLogin,
            )

            MainDestinations.Explore -> PlaceholderTabScreen(
                title = "探索",
                subtitle = "该标签页为导航结构占位，当前版本聚焦单首页推荐流",
            )

            MainDestinations.Library -> LibraryRoute(
                viewModel = container.libraryViewModel,
                palette = container.coverPalette,
                onOpenCollection = onOpenCollection,
                onOpenLikedSongs = onOpenLibraryLikedSongs,
                onOpenPlaylists = onOpenLibraryPlaylists,
                onOpenArtists = onOpenLibraryArtists,
                onOpenAlbums = onOpenLibraryAlbums,
                onOpenSongs = onOpenLibrarySongs,
                onOpenLogin = onOpenLogin,
                onOpenAlbumCard = onOpenCard,
            )

            MainDestinations.Search -> SearchRoute(
                viewModel = container.searchViewModel,
                presentation = search,
                connection = container.playbackConnection,
                analysisStore = container.audioAnalysisStore,
                visible = searchSelected,
                onOpenCollection = onOpenCollection,
                likeStateFor = likeStateFor,
                onToggleLike = onToggleLike,
                onAddToPlaylist = onAddToPlaylist,
                onOpenCredits = onOpenCredits,
                listBlurEnabled = listBlurEnabled,
            )
        }
    }

    BottomShade(color = MaterialTheme.colors.pageBackground)

    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(12.dp)
            .fillMaxWidth()
            .height(48.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .graphicsLayer {
                    alpha = 1f - search.activationProgress.value.coerceIn(0f, 1f) *
                        (1f - avatarNavigationAlpha.value)
                }
                .clip(CircleShape)
                .size(48.dp)
                .background(MaterialTheme.colors.iconButtonBackground)
                .then(
                    if (searching) {
                        Modifier.clearAndSetSemantics {}
                    } else {
                        Modifier.clickable(
                            role = Role.Button,
                            onClick = onOpenSettings,
                        )
                    }
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (avatarUrl != null) {
                AsyncImage(
                    model = rememberCoverRequest(avatarUrl),
                    contentDescription = "账号与设置",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.person),
                    contentDescription = "账号与设置",
                    tint = MaterialTheme.colors.onIconButton,
                )
            }
        }
    }
}

@Composable
private fun RequestNotificationPermissionOnce() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    LaunchedEffect(Unit) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED

        if (needsPermission) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun PlaceholderTabScreen(
    title: String,
    subtitle: String,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.pageBackground)
            .statusBarsPadding(),
    ) {
        PageHeader(
            title = title,
            modifier = Modifier.padding(top = 60.dp, start = 24.dp, end = 24.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = subtitle,
                style = MaterialTheme.type.body,
                color = MaterialTheme.colors.contentVariant,
            )
        }
    }
}
