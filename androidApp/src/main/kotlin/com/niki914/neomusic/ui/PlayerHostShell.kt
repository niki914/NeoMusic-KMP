package com.niki914.neomusic.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nevoit.material.clip.cornerMaskCover
import com.nevoit.material.core.component.BottomPopupMenuHost
import com.nevoit.material.core.component.ModalBottomDialogHost
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.navigation.shape.deviceCornerShape
import com.nevoit.material.theme.MaterialTheme
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.PlayerUiPreferences
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.lyrics.data.LyricsRepository
import com.niki914.neomusic.lyrics.ui.internal.rendering.LocalLyricsRenderCache
import com.niki914.neomusic.lyrics.ui.internal.rendering.LyricsRenderCache
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.MiniPlayer
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLayer
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.playback.PlayerUiController
import com.niki914.neomusic.playback.PlayerUnderlay
import com.niki914.neomusic.playback.PreparePlayerArtwork
import com.niki914.neomusic.playback.SingController
import com.niki914.neomusic.playback.SleepTimer
import com.niki914.neomusic.playback.rememberPlayerExpansionState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map

private const val PlayerUnderlayScale = 0.92f

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerHostShell(
    connection: PlaybackConnection,
    controller: PlayerUiController,
    analysisStore: AudioAnalysisStore,
    lyricsRepository: LyricsRepository,
    sleepTimer: SleepTimer,
    preferencesStore: PlaybackPreferencesStore,
    uiPreferences: PlayerUiPreferences,
    likeState: PlayerLikeUiState,
    onToggleLike: () -> Unit,
    onOpenArtist: (Long, String) -> Unit = { _, _ -> },
    onOpenAlbum: (Long, String) -> Unit = { _, _ -> },
    onAddToPlaylist: (Song) -> Unit = {},
    onOpenCredits: (Song) -> Unit = {},
    sheetOpen: Boolean = false,
    pageDarkStatusBarIcons: Boolean? = null,
    barContainerColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.cardBackground),
    menuContainerColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.elevatedCardBackground),
    miniContentColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.content),
    miniVariantColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.contentVariant),
    miniPrimaryColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.primary),
    menuActionContainerColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.menuActionBackground),
    menuActionContentColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.onMenuAction),
    singController: SingController? = null,
    modifier: Modifier = Modifier,
    bottomBar: (@Composable () -> Unit)? = null,
    overlayContent: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val hasSong by remember(connection) {
        connection.state.map { it.song != null }.distinctUntilChanged()
    }.collectAsState(initial = connection.state.value.song != null)
    // WHY: prefetch lyrics on track change even while collapsed in MiniPlayer so opening lyrics hits cache immediately
    LaunchedEffect(connection, lyricsRepository) {
        connection.state
            .map { it.song }
            .distinctUntilChangedBy { it?.id }
            .collectLatest { nowPlaying ->
                if (nowPlaying == null) return@collectLatest
                val queue = connection.queue.value
                val song = queue.entries.getOrNull(queue.currentIndex)?.song
                    ?.takeIf { it.id == nowPlaying.id }
                    ?: Song(
                        id = nowPlaying.id,
                        name = nowPlaying.title,
                        artists = listOf(nowPlaying.artist).filter { it.isNotBlank() },
                        cover = nowPlaying.cover.orEmpty(),
                        explicit = nowPlaying.explicit,
                    )
                lyricsRepository.prefetch(song)
            }
    }
    var bottomOverlayHeightPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val bottomPadding: Dp = if (hasSong || bottomBar != null) {
        with(density) { bottomOverlayHeightPx.toDp() }
    } else {
        0.dp
    }
    val lyricsRenderCache = remember { LyricsRenderCache() }

    val navigationPageShape = deviceCornerShape()
    val playerExpansion = rememberPlayerExpansionState(
        controller,
        barContainerColor,
    )
    PreparePlayerArtwork(playerExpansion, connection)
    StatusBarAppearance(
        darkIcons = pageDarkStatusBarIcons ?: !MaterialTheme.darkTheme,
        player = playerExpansion,
    )
    val underlayScale = remember(playerExpansion, controller) {
        {
            val progress =
                if (playerExpansion.ownsVisual) playerExpansion.progress.coerceIn(0f, 1f) else 0f
            1f - (1f - PlayerUnderlayScale) * progress
        }
    }
    val clipUnderlay by remember(underlayScale) {
        derivedStateOf { underlayScale() < 1f }
    }
    val playerUnderlay = remember(underlayScale, navigationPageShape, clipUnderlay, controller) {
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                // WHY: resolve child clips at page size before scaling the composed page
                compositingStrategy = if (controller.present) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
                val scale = underlayScale()
                scaleX = scale
                scaleY = scale
            }
            .cornerMaskCover(
                shape = navigationPageShape,
                color = Color.Black,
                enabled = clipUnderlay,
            )
    }
    BottomPopupMenuHost(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                if (!controller.isExpanded && underlayScale() < 1f) drawRect(Color.Black)
            },
        containerColor = menuContainerColor,
        contentColor = miniContentColor,
        contentVariantColor = miniVariantColor,
        actionContainerColor = menuActionContainerColor,
        actionContentColor = menuActionContentColor,
    ) {
        ModalBottomDialogHost {
            PlayerUnderlay(
                sleeping = controller.isExpanded && !controller.isDragging,
                modifier = playerUnderlay,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned(playerExpansion::onUnderlayPositioned)
                ) {
                    content(PaddingValues(bottom = bottomPadding))
                    if (hasSong || bottomBar != null) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .onGloballyPositioned {
                                    bottomOverlayHeightPx = it.size.height.toFloat()
                                }
                                .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                                .padding(12.dp)
                                .fillMaxWidth(),
                        ) {
                            if (hasSong) {
                                MiniPlayer(
                                    stateFlow = connection.state,
                                    onClick = { controller.open() },
                                    onTogglePlay = { connection.togglePlayPause() },
                                    onSkipNext = { connection.skipToNext() },
                                    containerColor = barContainerColor,
                                    contentColor = miniContentColor,
                                    contentVariantColor = miniVariantColor,
                                    progressColor = miniPrimaryColor,
                                    expansion = playerExpansion,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (bottomBar != null) {
                                    VGap()
                                }
                            }
                            bottomBar?.invoke()
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalLyricsRenderCache provides lyricsRenderCache) {
                PlayerLayer(
                    controller = controller,
                    connection = connection,
                    expansion = playerExpansion,
                    analysisStore = analysisStore,
                    lyricsRepository = lyricsRepository,
                    sleepTimer = sleepTimer,
                    preferencesStore = preferencesStore,
                    uiPreferences = uiPreferences,
                    likeState = likeState,
                    onToggleLike = onToggleLike,
                    onOpenArtist = onOpenArtist,
                    onOpenAlbum = onOpenAlbum,
                    onAddToPlaylist = onAddToPlaylist,
                    onOpenCredits = onOpenCredits,
                    singController = singController,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (overlayContent != null) { Box(Modifier.fillMaxSize()) { overlayContent() } }
        }
    }
}
