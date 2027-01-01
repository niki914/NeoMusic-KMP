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
import androidx.core.content.ContextCompat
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.nevoit.material.core.animation.LocalContinuousTransitionsEnabled
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.NavigationBar
import com.nevoit.material.core.component.NavigationBarItem
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.utility.clearBackground
import com.nevoit.material.navigation.CrossfadeNavContainer
import com.nevoit.material.navigation.shape.DeviceCornerState
import com.nevoit.material.navigation.shape.LocalDeviceCorners
import com.nevoit.material.theme.MaterialTheme
import coil3.compose.AsyncImage
import com.niki914.neomusic.app.AppContainer
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.SearchConfiguration
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.home.HomeRoute
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.search.SearchRoute
import com.niki914.neomusic.search.rememberSearchPresentation
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.PlayerHostShell
import com.niki914.neomusic.ui.rememberCoverRequest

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

class MainActivity : ComponentActivity() {

    private val container: AppContainer by lazy { AppContainer.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val corners = DeviceCornerState()

        setContent {
            val continuousTransitionsEnabled by container.playerUiPreferences.continuousTransitionsEnabled.collectAsState()
            MaterialTheme {
                RequestNotificationPermissionOnce()
                CompositionLocalProvider(
                    LocalDeviceCorners provides corners,
                    LocalContinuousTransitionsEnabled provides continuousTransitionsEnabled,
                ) {
                    val context = LocalContext.current
                    val likeState by container.playerLikeViewModel.state.collectAsState()
                    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }

                    LaunchedEffect(container.playerLikeViewModel) {
                        container.playerLikeViewModel.messages.collect { message ->
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }
                    LaunchedEffect(container.homeViewModel) {
                        container.homeViewModel.messages.collect { message ->
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }

                    val showPlaceholderToast: (String) -> Unit = { label ->
                        Toast.makeText(context, "${label}将在后续阶段接入", Toast.LENGTH_SHORT).show()
                    }
                    val onOpenCollection: OpenCollection = { kind, _, title, _, _, _ ->
                        val kindLabel = when (kind) {
                            CollectionKind.ARTIST -> "艺人页"
                            CollectionKind.ALBUM -> "专辑页"
                            CollectionKind.DAILY -> "每日推荐页"
                            else -> "歌单详情页"
                        }
                        val label = title.takeIf { it.isNotBlank() }?.let { "$kindLabel（$it）" } ?: kindLabel
                        showPlaceholderToast(label)
                    }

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
                        onOpenArtist = { _, name ->
                            showPlaceholderToast(name.takeIf { it.isNotBlank() }?.let { "艺人页（$it）" } ?: "艺人页")
                        },
                        onOpenAlbum = { _, name ->
                            showPlaceholderToast(name.takeIf { it.isNotBlank() }?.let { "专辑页（$it）" } ?: "专辑页")
                        },
                        bottomBar = {
                            NavigationBar(
                                items = NavItems.entries.map { entry ->
                                    NavigationBarItem(
                                        icon = painterResource(entry.item.iconRes),
                                        label = entry.item.label,
                                    )
                                },
                                selectedIndex = selectedIndex,
                                onSelect = { index -> selectedIndex = index },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colors.pageBackground),
                        ) {
                            MainTabs(
                                container = container,
                                selectedIndex = selectedIndex,
                                onOpenCollection = onOpenCollection,
                                onOpenSettings = { showPlaceholderToast("账号与设置") },
                            )
                        }
                    }
                }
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
private fun BoxScope.MainTabs(
    container: AppContainer,
    selectedIndex: Int,
    onOpenCollection: OpenCollection,
    onOpenSettings: () -> Unit,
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
                onOpenDisplayPage = { _, title ->
                    onOpenCollection(CollectionKind.PLAYLIST, 0L, title, "", "", false)
                },
                onOpenLogin = onOpenSettings,
            )

            MainDestinations.Explore -> PlaceholderTabScreen(
                title = "探索",
                subtitle = "该标签页为导航结构占位，当前版本聚焦单首页推荐流",
            )

            MainDestinations.Library -> PlaceholderTabScreen(
                title = "资料库",
                subtitle = "资料库、歌单与收藏管理将在 P6 接入",
            )

            MainDestinations.Search -> SearchRoute(
                viewModel = container.searchViewModel,
                presentation = search,
                connection = container.playbackConnection,
                analysisStore = container.audioAnalysisStore,
                visible = searchSelected,
                onOpenCollection = onOpenCollection,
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
