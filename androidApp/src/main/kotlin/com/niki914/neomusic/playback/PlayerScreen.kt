// githooks:ignore-file file-token-limit
package com.niki914.neomusic.playback
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.PlayerControlStyle
import com.niki914.neomusic.data.PlayerUiPreferences
import com.niki914.neomusic.data.ResolvedAudioQuality
import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.lyrics.data.LyricsLoadState
import com.niki914.neomusic.lyrics.data.LyricsRepository
import com.niki914.neomusic.lyrics.model.Lyrics
import com.niki914.neomusic.lyrics.ui.LyricsPanel
import com.niki914.neomusic.lyrics.ui.composable.lyrics.LyricsAnchor
import com.niki914.neomusic.lyrics.ui.internal.rendering.LocalLyricsRenderCache
import com.niki914.neomusic.lyrics.ui.internal.rendering.LyricsRenderCache
import com.niki914.neomusic.playback.pearmesh.PearMeshState
import com.niki914.neomusic.playback.pearmesh.PearMeshSurface
import com.niki914.neomusic.ui.BarToneDark
import com.niki914.neomusic.ui.BarToneLight
import com.niki914.neomusic.ui.ExplicitText
import com.niki914.neomusic.ui.MenuActionToneDark
import com.niki914.neomusic.ui.MenuActionToneLight
import com.niki914.neomusic.ui.MiniContentToneDark
import com.niki914.neomusic.ui.MiniContentToneLight
import com.niki914.neomusic.ui.MiniVariantToneDark
import com.niki914.neomusic.ui.MiniVariantToneLight
import com.niki914.neomusic.ui.SongMenuContent
import com.nevoit.material.core.animation.rememberPressAnimatable
import com.nevoit.material.core.component.BottomPopupMenu
import com.nevoit.material.core.component.BottomPopupMenuColors
import com.nevoit.material.core.component.CircleIconButton
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.component.WavyLinearProgress
import com.nevoit.material.core.interaction.AlphaIndication
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.core.interaction.pressable
import com.nevoit.material.core.modifier.drawBackground
import com.nevoit.material.core.modifier.marquee
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.local.ProvideContentColor
import com.nevoit.material.theme.tokens.Springs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
internal val CoverSideCap = 360.dp
internal const val ExpandedCoverDipFraction = 0.75f
private val ContentPadding = 24.dp
private val MetaButtonSize = 40.dp
private val CollapsedCoverSize = 48.dp
private const val LyricsPanelScale = 0.92f
private val LyricsScaleSpring =
    Springs.smooth(durationMillis = 400, visibilityThreshold = 0.0001f)
private const val LyricsFadeInMs = 220
private const val LyricsFadeOutMs = 160
private const val LyricsToQueueGapMs = 0L
private const val QueueToLyricsGapMs = 0L
private const val LyricsCoverReadyFallbackMs = 900L
private const val BackgroundReadyFallbackMs = 1_000L
private const val CollapseSettled = 0.98f
private val CollapsedCoverGap = 12.dp
// WHY: real 56dp frame is required because a minimum-touch-target near-hit is deleted when a sibling below the player wins a positive hit
private val PanelTouchTargetSize = 56.dp
internal const val BackdropScrim = 0.5f
internal const val BgToneDark = 30
internal const val BgToneLight = 80
private const val VariantToneDark = 80
private const val VariantToneLight = 40
internal const val ButtonToneDark = 40
internal const val ButtonToneLight = 90
internal const val ButtonIconToneDark = 90
internal const val ButtonIconToneLight = 40
internal const val PlayToneDark = 90
internal const val PlayToneLight = 20
internal const val PlayIconToneDark = 20
internal const val PlayIconToneLight = 90
private const val ThemeColorMs = 500
private const val AudioQualityFadeMs = 500
private const val ProgressTweenMs = 500
private val TrackThickness = 4.dp
private val TrackWaveHeight = 10.dp
private val TrackWavelength = 40.dp
private val TrackPlayheadWidth = 4.dp
private val TrackPlayheadHeight = 32.dp
private val TrackTouchHeight = 32.dp
internal object LastMeshPreset {
    var portrait = PearMeshState.DefaultPortraitPresetIndex
    var landscape = PearMeshState.DefaultLandscapePresetIndex
}
private fun pickMeshPreset(count: Int, last: Int): Int {
    if (count <= 1) return 0
    val skip = last.coerceIn(0, count - 1)
    val offset = Random.nextInt(count - 1)
    return if (offset < skip) offset else offset + 1
}
@Composable
fun PlayerLayer(
    controller: PlayerUiController,
    connection: PlaybackConnection,
    expansion: PlayerExpansionState,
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
    modifier: Modifier = Modifier,
) {
    val header by remember(connection) {
        connection.state.map { it.song to it.isPlayingOptimistic }.distinctUntilChanged()
    }.collectAsState(initial = remember(connection) { connection.state.value.let { it.song to it.isPlayingOptimistic } })
    if (!controller.present) return
    BackHandler(enabled = controller.acceptsInput) { controller.close() }
    DisposableEffect(expansion) {
        onDispose { expansion.releasePage() }
    }
    LaunchedEffect(controller, expansion) {
        snapshotFlow { controller.animationRequest to controller.isDragging }
            .collectLatest {
                if (controller.isDragging || controller.animationTarget().first > 0f) {
                    snapshotFlow { expansion.ready }.first { it }
                    expansion.takeOver()
                    if (!controller.isDragging) {
                        snapshotFlow { expansion.backgroundReady }.first { it }
                    }
                }
                if (controller.isDragging) return@collectLatest
                // WHY: HostShell also drives animate(); the Animatable mutex loser is cancelled while still active, so only rethrow when this coroutine itself is cancelled
                try {
                    controller.animate()
                } catch (cancelled: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw cancelled
                    return@collectLatest
                }
                controller.onAnimationSettled()
            }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                if (expansion.ownsVisual) {
                    drawRect(Color.Black, alpha = 0.6f * expansion.progress.coerceIn(0f, 1f))
                }
            },
    )
    PlayerOverlay(
        controller = controller,
        connection = connection,
        expansion = expansion,
        song = header.first,
        isPlaying = header.second,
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
        modifier = modifier,
    )
}
@Composable
internal fun rememberThemedColor(target: Color, label: String): ColorProducer =
    rememberColorProducer(
        animateColorAsState(
            targetValue = target,
            animationSpec = tween(ThemeColorMs),
            label = label,
        )
    )
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerOverlay(
    controller: PlayerUiController,
    connection: PlaybackConnection,
    expansion: PlayerExpansionState,
    song: NowPlaying?,
    isPlaying: Boolean,
    analysisStore: AudioAnalysisStore,
    lyricsRepository: LyricsRepository,
    sleepTimer: SleepTimer,
    preferencesStore: PlaybackPreferencesStore,
    uiPreferences: PlayerUiPreferences,
    likeState: PlayerLikeUiState,
    onToggleLike: () -> Unit,
    onOpenArtist: (Long, String) -> Unit,
    onOpenAlbum: (Long, String) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onOpenCredits: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seekState = remember(connection, song?.id) { PlayerSeekState() }
    LaunchedEffect(song) { if (song == null) controller.close() }
    if (song == null) return
    val lyricsBlurEnabled by uiPreferences.lyricsBlurEnabled.collectAsState()
    val fluidBackgroundBlurDisabled by uiPreferences.fluidBackgroundBlurDisabled.collectAsState()
    val playerControlStyle by uiPreferences.playerControlStyle.collectAsStateWithLifecycle()
    val audioVisualizationEnabled by uiPreferences.audioVisualizationEnabled.collectAsState()
    val cover = song.cover.orEmpty()
    val palettePresentation = expansion.palettePresentation
    val seed = palettePresentation.seed
    var themeInitialized by remember { mutableStateOf(false) }
    if (!themeInitialized) {
        if (!palettePresentation.ready) return
        SideEffect { themeInitialized = true }
    }
    val dark = seed?.dark == true || MaterialTheme.darkTheme
    fun tone(darkTone: Int, lightTone: Int): Color? =
        seed?.primaryTone(if (dark) darkTone else lightTone)?.let(::Color)
    val contentColorTarget = if (dark) Color.White else Color.Black
    val backgroundColor = rememberThemedColor(
        tone(BgToneDark, BgToneLight) ?: MaterialTheme.colors.pageBackground,
        label = "playerBackground",
    )
    val contentColor = rememberThemedColor(contentColorTarget, label = "playerContent")
    val contentVariantColor = rememberThemedColor(
        tone(VariantToneDark, VariantToneLight) ?: MaterialTheme.colors.contentVariant,
        label = "playerVariant",
    )
    val buttonColor = rememberThemedColor(
        tone(ButtonToneDark, ButtonToneLight) ?: MaterialTheme.colors.cardBackground,
        label = "playerButton",
    )
    val panelSelectedBackground = remember(buttonColor) {
        ColorProducer {
            val color = buttonColor()
            color.copy(alpha = color.alpha * 0.5f)
        }
    }
    val buttonIconColor = rememberThemedColor(
        tone(ButtonIconToneDark, ButtonIconToneLight) ?: MaterialTheme.colors.content,
        label = "playerButtonIcon",
    )
    val outputSelectedColor = rememberThemedColor(
        tone(30, 85) ?: MaterialTheme.colors.cardBackground,
        label = "playerOutputSelected",
    )
    val menuBackgroundColor = rememberThemedColor(
        tone(BarToneDark, BarToneLight) ?: MaterialTheme.colors.elevatedCardBackground,
        label = "playerMenuBackground",
    )
    val menuContentColor = rememberThemedColor(
        tone(MiniContentToneDark, MiniContentToneLight) ?: MaterialTheme.colors.content,
        label = "playerMenuContent",
    )
    val menuVariantColor = rememberThemedColor(
        tone(MiniVariantToneDark, MiniVariantToneLight) ?: MaterialTheme.colors.contentVariant,
        label = "playerMenuVariant",
    )
    val menuActionColor = rememberThemedColor(
        tone(MenuActionToneDark, MenuActionToneLight) ?: MaterialTheme.colors.menuActionBackground,
        label = "playerMenuAction",
    )
    val menuColors = remember(
        menuBackgroundColor,
        menuContentColor,
        menuVariantColor,
        menuActionColor,
    ) {
        BottomPopupMenuColors(
            menuBackgroundColor,
            menuContentColor,
            menuVariantColor,
            menuActionColor,
            menuContentColor
        )
    }
    val playButtonColor = rememberThemedColor(
        tone(PlayToneDark, PlayToneLight) ?: contentColorTarget,
        label = "playerPlayButton",
    )
    val playButtonIconColor = rememberThemedColor(
        tone(PlayIconToneDark, PlayIconToneLight) ?: if (dark) Color.Black else Color.White,
        label = "playerPlayButtonIcon",
    )
    val initialBackdropWash = tone(BgToneDark, BgToneLight) ?: MaterialTheme.colors.pageBackground
    val meshBackdrop = remember {
        val portrait = pickMeshPreset(PearMeshState.PortraitPresetCount, LastMeshPreset.portrait)
            .also { LastMeshPreset.portrait = it }
        val landscape = pickMeshPreset(PearMeshState.LandscapePresetCount, LastMeshPreset.landscape)
            .also { LastMeshPreset.landscape = it }
        PearMeshState(
            portraitPresetIndex = portrait,
            landscapePresetIndex = landscape,
            blurEnabled = !fluidBackgroundBlurDisabled,
        ).apply {
            setScrimAlpha(BackdropScrim)
            setBackdropWashColor(
                initialBackdropWash.red,
                initialBackdropWash.green,
                initialBackdropWash.blue
            )
        }
    }
    val artwork = expansion.artwork?.takeIf { it.cover == cover }
    var meshStarted by remember { mutableStateOf(false) }
    var meshFramePresented by remember(meshBackdrop) { mutableStateOf(false) }
    if (artwork != null) SideEffect { meshStarted = true }
    val onBackgroundReady = remember(expansion) {
        { ready: Boolean -> if (ready) expansion.backgroundReady = true }
    }
    LaunchedEffect(cover) {
        if (cover.isEmpty()) expansion.backgroundReady = true
    }
    // WHY: latch backgroundReady on timeout (and immediately without cover) so expansion never stalls waiting for a mesh first frame that never presents
    LaunchedEffect(cover) {
        delay(BackgroundReadyFallbackMs)
        expansion.backgroundReady = true
    }
    var collapsed by remember { mutableStateOf(false) }
    LaunchedEffect(isPlaying) { meshBackdrop.setPlaybackPlaying(isPlaying) }
    SideEffect { meshBackdrop.setBlurEnabled(!fluidBackgroundBlurDisabled) }
    LaunchedEffect(backgroundColor, meshBackdrop) {
        snapshotFlow { backgroundColor() }.collectLatest { color ->
            meshBackdrop.setBackdropWashColor(color.red, color.green, color.blue)
        }
    }
    DisposableEffect(analysisStore, isPlaying, audioVisualizationEnabled) {
        if (!isPlaying || !audioVisualizationEnabled) {
            analysisStore.setListener(null)
            meshBackdrop.setAudioVisualizationEnabled(false)
        } else {
            analysisStore.setListener { lanes, generation ->
                meshBackdrop.setAudioPower(lanes, generation)
                meshBackdrop.setAudioVisualizationEnabled(true)
            }
        }
        onDispose {
            analysisStore.setListener(null)
            meshBackdrop.setAudioVisualizationEnabled(false)
        }
    }
    val heightPx = LocalWindowInfo.current.containerSize.height.toFloat().coerceAtLeast(1f)
    val dragState = rememberDraggableState { delta ->
        controller.onDrag(-delta / heightPx)
    }
    var panel by remember { mutableStateOf<PlayerPanel?>(null) }
    val queueVisible = panel == PlayerPanel.QUEUE
    var queuePresent by remember { mutableStateOf(false) }
    var queueReady by remember { mutableStateOf(false) }
    var queueBackdropVisible by remember { mutableStateOf(false) }
    val queueAlpha = remember { Animatable(0f) }
    val queueScale = remember { Animatable(LyricsPanelScale) }
    val queueAlphaProducer = remember(queueAlpha) { { queueAlpha.value } }
    val queueScaleProducer = remember(queueScale) { { queueScale.value } }
    val onQueueReady: () -> Unit = remember { { queueReady = true } }
    val behindLyricsProgress = remember(meshBackdrop) { Animatable(1f) }
    LaunchedEffect(meshBackdrop, queueBackdropVisible) {
        behindLyricsProgress.animateTo(
            targetValue = if (queueBackdropVisible) 0f else 1f,
            animationSpec = Springs.smooth(durationMillis = 400),
        ) {
            meshBackdrop.setBehindLyricsProgress(value)
        }
    }
    val lyricsAnchor = remember { LyricsAnchor.Fraction(0.3f) }
    var lyricsPresent by remember { mutableStateOf(false) }
    val lyricsSong = remember(song.id, connection) {
        val queue = connection.queue.value
        queue.entries.getOrNull(queue.currentIndex)?.song
            ?.takeIf { it.id == song.id }
            ?: Song(
                id = song.id,
                name = song.title,
                artists = listOf(song.artist).filter { it.isNotBlank() },
                cover = song.cover.orEmpty(),
                explicit = song.explicit,
            )
    }
    val lyricsState by remember(lyricsSong) {
        lyricsRepository.observe(lyricsSong)
    }.collectAsState(initial = LyricsLoadState.Idle)
    val lyricsResult: Result<Lyrics>? = when (val loadState = lyricsState) {
        is LyricsLoadState.Ready -> Result.success(loadState.lyrics)
        is LyricsLoadState.Error -> Result.failure(Exception(loadState.message))
        LyricsLoadState.Empty -> Result.failure(Exception("lyrics unavailable"))
        else -> null
    }
    val lyricsPanelState = remember(panel, lyricsResult) {
        PlayerLyricsPanelState(panel == PlayerPanel.LYRICS, lyricsResult)
    }
    val visiblePanel = panel.takeUnless {
        it == PlayerPanel.LYRICS && !lyricsPanelState.showPanel
    }
    val lyricsVisible = visiblePanel == PlayerPanel.LYRICS
    val lyrics = lyricsResult?.getOrNull()
    val hasLyrics = lyricsPanelState.hasLyrics
    val lyricsAlpha = remember(song.id) { Animatable(0f) }
    val lyricsScale = remember(song.id) { Animatable(LyricsPanelScale) }
    val lyricsAlphaProducer = remember(lyricsAlpha) { { lyricsAlpha.value } }
    val lyricsScaleProducer = remember(lyricsScale) { { lyricsScale.value } }
    var singAnchor by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var singOverlay by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val singPosition = remember { mutableStateOf<Offset?>(null) }
    fun updateSingPosition() {
        val anchor = singAnchor
        val overlay = singOverlay
        if (anchor?.isAttached == true && overlay?.isAttached == true) {
            singPosition.value = overlay.localPositionOf(anchor, Offset.Zero)
        }
    }
    val lyricsRenderCache = remember { LyricsRenderCache() }
    var lyricsWarmed by remember(song.id) { mutableStateOf(false) }
    val lyricsEnterTogether = remember(song.id, lyricsVisible) {
        lyricsVisible && lyricsWarmed && hasLyrics
    }
    val lyricsFromCover = remember(song.id, lyricsVisible) { lyricsVisible && !collapsed }
    val lyricsFromColdQueue = remember(song.id, lyricsVisible) {
        lyricsVisible && queuePresent && !lyricsWarmed
    }
    var lyricsReady by remember(song.id, lyrics) { mutableStateOf(false) }
    var lyricsCompositionAllowed by remember(song.id, lyrics) { mutableStateOf(false) }
    var lyricsCoverWaitExpired by remember(song.id, lyricsVisible) { mutableStateOf(false) }
    val onLyricsReady: () -> Unit = remember(song.id, lyrics) {
        {
            lyricsReady = true
            lyricsWarmed = true
        }
    }
    LaunchedEffect(song.id, lyricsVisible) {
        if (lyricsEnterTogether) {
            delay(LyricsCoverReadyFallbackMs.milliseconds)
            if (!lyricsReady) {
                lyricsCoverWaitExpired = true
                collapsed = true
            }
        }
    }
    val collapseCover = animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = if (collapsed) Springs.smooth(
            durationMillis = 400,
            visibilityThreshold = 0.0001f,
            extraBounce = 0.15
        ) else Springs.smooth(
            durationMillis = 400,
            visibilityThreshold = 0.0001f
        ),
        label = "PlayerCollapse",
    )
    // WHY: ponytail: no motion artwork in this build, so no motion hold/handoff; collapse progress drives placement directly
    val coverArtwork = remember { PlayerStaticCoverArtwork(initialMotion = false) }
    val holdCoverArtwork = remember { mutableStateOf(false) }
    val coverPlacement = collapseCover
    val panelCoverProgress = collapseCover
    val panelCoverScale = remember { mutableStateOf(1f) }
    val collapseMeta = animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = Springs.smooth(durationMillis = 400, visibilityThreshold = 0.0001f),
        label = "PlayerCollapse",
    )
    var metaCell by remember { mutableStateOf(false) }
    LaunchedEffect(collapsed) {
        if (collapsed) snapshotFlow { collapseMeta.value }.first { it > 0f }
        else snapshotFlow { collapseMeta.value }.first { it < 1f }
        metaCell = collapsed
    }
    LaunchedEffect(song.id, visiblePanel, hasLyrics) {
        suspend fun exitLyrics() {
            if (!lyricsPresent) return
            animatePlayerPanel(lyricsAlpha, lyricsScale, visible = false)
            lyricsPresent = false
            lyricsCompositionAllowed = false
            lyricsReady = false
        }
        suspend fun exitQueue() {
            if (!queuePresent) return
            animatePlayerPanel(queueAlpha, queueScale, visible = false)
            queuePresent = false
            queueReady = false
        }
        val target = visiblePanel
        if (target == null) {
            collapsed = false
            queueBackdropVisible = false
            coroutineScope {
                launch { exitLyrics() }
                launch { exitQueue() }
            }
            return@LaunchedEffect
        }
        if (target == PlayerPanel.LYRICS && !hasLyrics) {
            collapsed = true
            queueBackdropVisible = false
            coroutineScope {
                launch { exitLyrics() }
                launch { exitQueue() }
            }
            return@LaunchedEffect
        }
        val coldQueueToLyrics = target == PlayerPanel.LYRICS && lyricsFromColdQueue
        if (coldQueueToLyrics) {
            launch { exitQueue() }
            queueBackdropVisible = false
            lyricsAlpha.snapTo(0f)
            lyricsScale.snapTo(LyricsPanelScale)
        }
        val switchingPanels = !coldQueueToLyrics && if (target == PlayerPanel.QUEUE) {
            lyricsPresent && lyricsAlpha.value > 0f
        } else {
            queuePresent && queueAlpha.value > 0f
        }
        when (target) {
            PlayerPanel.QUEUE -> {
                queuePresent = true
                snapshotFlow { queueReady }.first { it }
            }
            PlayerPanel.LYRICS -> {
                lyricsPresent = true
                if (!lyricsReady && !lyricsCompositionAllowed) {
                    lyricsAlpha.snapTo(0f)
                    lyricsScale.snapTo(LyricsPanelScale)
                }
                if (lyricsFromCover && !lyricsEnterTogether) {
                    collapsed = true
                    snapshotFlow { panelCoverProgress.value }.first { it >= CollapseSettled }
                }
                lyricsCompositionAllowed = true
                snapshotFlow { lyricsReady }.first { it }
                if (lyricsFromCover && lyricsCoverWaitExpired) {
                    snapshotFlow { panelCoverProgress.value }.first { it >= CollapseSettled }
                }
            }
        }
        val gapMillis = if (!switchingPanels) 0L else when (target) {
            PlayerPanel.QUEUE -> LyricsToQueueGapMs
            PlayerPanel.LYRICS -> QueueToLyricsGapMs
        }
        val enterOffset = if (switchingPanels) LyricsFadeOutMs + gapMillis else 0L
        queueBackdropVisible = target == PlayerPanel.QUEUE
        coroutineScope {
            if (!coldQueueToLyrics) {
                launch {
                    delay((-enterOffset).coerceAtLeast(0L).milliseconds)
                    if (target == PlayerPanel.QUEUE) exitLyrics() else exitQueue()
                }
            }
            delay(enterOffset.coerceAtLeast(0L).milliseconds)
            collapsed = true
            if (target == PlayerPanel.QUEUE) {
                animatePlayerPanel(queueAlpha, queueScale, visible = true)
            } else {
                animatePlayerPanel(lyricsAlpha, lyricsScale, visible = true)
            }
        }
    }
    var metaRow by remember { mutableStateOf<LayoutCoordinates?>(null) }
    PlayerExpansion(
        state = expansion,
        modifier = modifier
            .fillMaxSize()
            .then(
                if (controller.acceptsInput) Modifier.draggable(
                    orientation = Orientation.Vertical,
                    state = dragState,
                    onDragStopped = { velocity -> controller.onDragEnd(-velocity / heightPx) },
                ) else Modifier
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    if (!meshFramePresented) drawRect(backgroundColor())
                }
        )
        if (meshStarted || artwork != null) {
            PearMeshSurface(
                state = meshBackdrop,
                modifier = Modifier.fillMaxSize(),
                artwork = artwork?.bitmap,
                onFrameReady = onBackgroundReady,
                renderingEnabled = true,
                onFramePresented = { meshFramePresented = it },
            )
        }
        val onTogglePlay = remember(connection) { { connection.togglePlayPause() } }
        val onPrevious = remember(connection) { { connection.skipToPrevious() } }
        val onNext = remember(connection) { { connection.skipToNext() } }
        val onNextHoldChange = rememberFastForwardPress(connection)
        val onSeek = remember(connection) { { ms: Long -> connection.seekTo(ms) } }
        val onLyrics = remember { {} }
        val onQueue = remember { {} }
        val currentLyricsPanelState by rememberUpdatedState(lyricsPanelState)
        val togglePanel = remember {
            { target: PlayerPanel ->
                panel = if (target == PlayerPanel.LYRICS) {
                    if (currentLyricsPanelState.toggle()) PlayerPanel.LYRICS
                    else panel.takeUnless { it == PlayerPanel.LYRICS }
                } else if (panel == target) null else target
            }
        }
        ProvideContentColor(contentColorTarget) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Layout(
                    modifier = Modifier
                        .zIndex(999f)
                        .weight(1f)
                        .fillMaxWidth(),
                    content = {
                        Box(Modifier.fillMaxSize()) {
                            if (lyricsVisible || lyricsPresent) {
                                if (hasLyrics && lyrics != null && lyricsCompositionAllowed) CompositionLocalProvider(
                                    LocalLyricsRenderCache provides lyricsRenderCache
                                ) {
                                    LyricsPanel(
                                        songId = song.id,
                                        lyrics = lyrics,
                                        connection = connection,
                                        seekPreviewPosition = seekState.previewPosition,
                                        isSeeking = seekState.isDragging,
                                        uiPreferences = uiPreferences,
                                        modifier = Modifier
                                            .padding(12.dp)
                                            .fillMaxSize(),
                                        panelAlpha = lyricsAlphaProducer,
                                        panelScale = lyricsScaleProducer,
                                        onContentReady = onLyricsReady,
                                        inputEnabled = lyricsVisible && controller.acceptsInput,
                                        blurEnabled = lyricsBlurEnabled,
                                        anchor = lyricsAnchor,
                                    )
                                }
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            if (queueVisible || queuePresent) {
                                QueuePanel(
                                    connection = connection,
                                    analysisStore = analysisStore,
                                    modifier = Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 12.dp).fillMaxSize(),
                                    panelAlpha = queueAlphaProducer,
                                    panelScale = queueScaleProducer,
                                    onContentReady = onQueueReady,
                                )
                            }
                        }
                        PlayerStage(
                            modifier = Modifier
                                .padding(24.dp),
                            cover = cover,
                            holdArtwork = holdCoverArtwork,
                            artwork = coverArtwork,
                            collapse = coverPlacement,
                            appearanceScale = panelCoverScale,
                            metaRow = metaRow,
                            expansion = expansion,
                            onCoverClick = if (panel == null && lyricsPanelState.canToggle && controller.acceptsInput) {
                                { togglePanel(PlayerPanel.LYRICS) }
                            } else null,
                        )
                    },
                ) { measurables, constraints ->
                    val lyrics = measurables[0].measure(
                        constraints.copy(minHeight = 0)
                    )
                    val queue = measurables[1].measure(constraints)
                    val cover = measurables[2].measure(
                        constraints.copy(minHeight = 0)
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        lyrics.place(0, 0)
                        queue.place(0, 0)
                        cover.place(0, 0)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ContentPadding)
                        .onGloballyPositioned { metaRow = it },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (metaCell) {
                        Spacer(
                            Modifier
                                .width(CollapsedCoverSize)
                                .height(MetaButtonSize)
                                .then(
                                    if (panel != null && controller.acceptsInput) {
                                        Modifier.clickable(
                                            interactionSource = null,
                                            indication = null,
                                            onClickLabel = "关闭面板",
                                            onClick = { panel = null },
                                        )
                                    } else Modifier
                                )
                        )
                        Spacer(Modifier.width(CollapsedCoverGap))
                    }
                    PlayerMeta(
                        song = song,
                        connection = connection,
                        onOpenArtist = onOpenArtist,
                        titleColor = contentColor,
                        artistColor = contentVariantColor,
                        menuContainerColor = buttonColor,
                        modifier = Modifier.graphicsLayer {
                            val shift = (CollapsedCoverSize + CollapsedCoverGap).toPx()
                            val progress = collapseMeta.value.coerceIn(0f, 1f)
                            translationX =
                                if (metaCell) -shift * (1f - progress) else shift * progress
                        },
                    )
                    HGap()
                    PlayerLikeButton(
                        songId = song.id,
                        background = buttonColor,
                        tint = buttonIconColor,
                        likeState = likeState,
                        onToggleLike = onToggleLike,
                    )
                    HGap()
                    Box(Modifier.onGloballyPositioned {
                        singAnchor = it
                        updateSingPosition()
                    }) {
                        PlayerMoreButton(
                            song = song,
                            connection = connection,
                            sleepTimer = sleepTimer,
                            likeState = likeState,
                            onToggleLike = onToggleLike,
                            onOpenArtist = onOpenArtist,
                            onOpenAlbum = onOpenAlbum,
                            onAddToPlaylist = onAddToPlaylist,
                            onOpenCredits = onOpenCredits,
                            background = buttonColor,
                            tint = buttonIconColor,
                            menuColors = menuColors,
                        )
                    }
                }
                VGap(8.dp)
                PlayerProgress(
                    stateFlow = connection.state,
                    onSeek = onSeek,
                    seekState = seekState,
                    preferencesStore = preferencesStore,
                    contentColor = contentColor,
                    contentVariantColor = contentVariantColor,
                    modifier = Modifier.padding(horizontal = ContentPadding),
                )
                VGap(24.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (playerControlStyle) {
                        PlayerControlStyle.Default -> PlayerControls(
                            isPlaying = isPlaying,
                            onTogglePlay = onTogglePlay,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onNextHoldChange = onNextHoldChange,
                            buttonColor = buttonColor,
                            buttonIconColor = buttonIconColor,
                            playButtonColor = playButtonColor,
                            playButtonIconColor = playButtonIconColor,
                        )
                        PlayerControlStyle.Immersive -> ImmersivePlayerControls(
                            isPlaying = isPlaying,
                            onTogglePlay = onTogglePlay,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onNextHoldChange = onNextHoldChange,
                            contentColor = playButtonColor,
                        )
                    }
                }
                VGap(36.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    PlayerPanelIcon(
                        iconRes = R.drawable.lyrics,
                        label = "歌词",
                        selected = lyricsPanelState.selected,
                        enabled = lyricsPanelState.canToggle && controller.acceptsInput,
                        selectedBackground = panelSelectedBackground,
                        tint = contentVariantColor,
                        onClick = {
                            togglePanel(PlayerPanel.LYRICS)
                            onLyrics()
                        },
                    )
                    PlayerAudioOutputButton(
                        connection = connection,
                        analysisStore = analysisStore,
                        menuColors = menuColors,
                        iconTint = contentVariantColor,
                        selectedBackground = panelSelectedBackground,
                        selectedColor = outputSelectedColor,
                        selectedTint = playButtonColor,
                        enabled = controller.acceptsInput,
                    )
                    PlayerPanelIcon(
                        iconRes = R.drawable.list_play,
                        label = "待播列表",
                        selected = queueVisible,
                        selectedBackground = panelSelectedBackground,
                        tint = contentVariantColor,
                        onClick = {
                            togglePanel(PlayerPanel.QUEUE)
                            onQueue()
                        },
                    )
                }
                VGap(24.dp)
            }
            Layout(
                content = {
                    PlayerSingControl(
                        present = lyricsPanelState.showLyrics,
                        inputEnabled = lyricsPanelState.showLyrics && controller.acceptsInput,
                        background = buttonColor,
                        tint = buttonIconColor,
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned {
                        singOverlay = it
                        updateSingPosition()
                    },
            ) { measurables, constraints ->
                val control = measurables.firstOrNull()?.measure(
                    Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
                )
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val top = singPosition.value
                    if (control != null && top != null) {
                        control.place(
                            top.x.roundToInt(),
                            top.y.roundToInt() - 24.dp.roundToPx() - control.height
                        )
                    }
                }
            }
        }
    }
}
private enum class PlayerPanel { LYRICS, QUEUE }
private suspend fun animatePlayerPanel(
    alpha: Animatable<Float, AnimationVector1D>,
    scale: Animatable<Float, AnimationVector1D>,
    visible: Boolean,
) = coroutineScope {
    launch {
        alpha.animateTo(
            if (visible) 1f else 0f,
            tween(if (visible) LyricsFadeInMs else LyricsFadeOutMs),
        )
    }
    scale.animateTo(if (visible) 1f else LyricsPanelScale, LyricsScaleSpring)
}
@Composable
private fun PlayerPanelIcon(
    iconRes: Int,
    label: String,
    selected: Boolean,
    selectedBackground: ColorProducer,
    tint: ColorProducer,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .wrapContentSize(Alignment.Center, unbounded = true)
            .requiredSize(PanelTouchTargetSize)
            .semantics { this.selected = selected }
            .drawBehind {
                if (selected) {
                    drawCircle(
                        color = selectedBackground(),
                        radius = 20.dp.toPx(),
                    )
                }
            }
            .pressable(
                onClick = onClick,
                enabled = enabled,
                indication = AlphaIndication(),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = tint,
            modifier = Modifier
                .size(28.dp)
                .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        )
    }
}
@Composable
private fun PlayerStage(
    modifier: Modifier = Modifier,
    cover: String,
    holdArtwork: State<Boolean>,
    artwork: PlayerStaticCoverArtwork,
    collapse: State<Float>,
    appearanceScale: State<Float>,
    metaRow: LayoutCoordinates?,
    expansion: PlayerExpansionState,
    onCoverClick: (() -> Unit)?,
) {
    val stageModifier = remember {
        modifier
            .fillMaxSize()
    }
    BoxWithConstraints(
        modifier = stageModifier,
        contentAlignment = Alignment.Center,
    ) {
        val side = minOf(maxWidth, maxHeight).coerceAtMost(CoverSideCap)
        PlayerCover(
            cover = cover,
            holdArtwork = holdArtwork,
            artwork = artwork,
            side = side,
            collapse = collapse,
            appearanceScale = appearanceScale,
            metaRow = metaRow,
            expansion = expansion,
            onCoverClick = onCoverClick,
        )
    }
}
@Composable
private fun PlayerCover(
    cover: String,
    holdArtwork: State<Boolean>,
    artwork: PlayerStaticCoverArtwork,
    side: Dp,
    collapse: State<Float>,
    appearanceScale: State<Float>,
    metaRow: LayoutCoordinates?,
    expansion: PlayerExpansionState,
    onCoverClick: (() -> Unit)?,
) {
    val coverLayer = rememberGraphicsLayer()
    DisposableEffect(expansion, coverLayer) {
        expansion.targetCoverLayer = coverLayer
        onDispose {
            expansion.targetCoverLayer = null
            expansion.targetCoverContent = null
            expansion.targetCoverOpaque = false
            expansion.targetCoverTransparent = false
        }
    }
    val waitExpired = expansion.expandedArtworkExpiredCover == cover
    val thumbnailSize =
        with(LocalDensity.current) { CollapsedCoverSize.roundToPx() }.coerceAtLeast(1)
    val palette = expansion.palettePresentation
    val sourceColor = remember(expansion, cover) { expansion.sourceColor().copy(alpha = 1f) }
    val placeholderColor = palette.resolvedSeed?.takeIf { palette.resolvedCover == cover }
        ?.let { Color(it.seed) } ?: sourceColor
    val placeholder = remember(placeholderColor) { ColorPainter(placeholderColor) }
    val thumbnail = rememberPlayerSquareCover(
        cover,
        artwork,
        false,
        holdArtwork,
        thumbnailSize,
        expansion.expandedArtwork,
        placeholder,
        waitExpired,
        thumbnail = expansion.artwork,
    )
    val coverIsSmall by remember(collapse) { derivedStateOf { collapse.value >= CollapseSettled } }
    val self = remember { mutableStateOf<LayoutCoordinates?>(null) }
    var anchor by remember { mutableStateOf<Offset?>(null) }
    val expandedShape = remember { RoundedRectangle(16.dp) }
    val transparentCover = false
    val coverBackground = MaterialTheme.colors.scrimMedium
    val density = LocalDensity.current
    val transform: GraphicsLayer.() -> Unit =
        remember(expansion, collapse, appearanceScale, anchor, density) {
            {
                with(density) {
                    val width = size.width.toFloat()
                    val height = size.height.toFloat()
                    val collapseProgress = collapse.value
                    val collapseTarget = anchor
                    val collapsedSide = CollapsedCoverSize.toPx()
                    val panelScale = if (collapseTarget != null) {
                        lerp(1f, collapsedSide / width, collapseProgress) * appearanceScale.value
                    } else 1f
                    val panelX = if (collapseTarget != null) {
                        (collapseTarget.x + collapsedSide / 2f - width / 2f) * collapseProgress
                    } else 0f
                    val panelY = if (collapseTarget != null) {
                        (collapseTarget.y - height / 2f) * collapseProgress
                    } else 0f
                    val progress = expansion.progress.coerceIn(0f, 1f)
                    val source = expansion.sourceCoverBounds
                    val targetBounds = expansion.targetCoverBounds
                    scaleX = lerp(source.width / width, panelScale, progress)
                    scaleY = lerp(source.height / height, panelScale, progress)
                    translationX = lerp(source.center.x - targetBounds.center.x, panelX, progress)
                    val dip =
                        expansion.sourceBounds.top.coerceAtLeast(0f) * ExpandedCoverDipFraction *
                                progress * (1f - progress) * (1f - collapseProgress.coerceIn(
                            0f,
                            1f
                        ))
                    translationY =
                        lerp(source.center.y - targetBounds.center.y, panelY, progress) + dip
                }
            }
        }
    val coverShape =
        remember(expansion, collapse, appearanceScale, anchor, density, expandedShape) {
            { size: Size ->
                with(density) {
                    val progress = expansion.progress.coerceIn(0f, 1f)
                    if (progress >= 1f) expandedShape else {
                        val panelScale = if (anchor != null) {
                            lerp(
                                1f,
                                CollapsedCoverSize.toPx() / size.width,
                                collapse.value
                            ) * appearanceScale.value
                        } else 1f
                        val scale = lerp(
                            expansion.sourceCoverBounds.width / size.width,
                            panelScale,
                            progress
                        )
                        val radius =
                            lerp(MiniPlayerCoverRadius.toPx(), 16.dp.toPx() * panelScale, progress)
                        RoundedRectangle((radius / scale.coerceAtLeast(0.0001f)).toDp())
                    }
                }
            }
        }
    SideEffect {
        expansion.targetCoverTransform = transform
        expansion.targetCoverShape = coverShape
        expansion.targetCoverBackground = coverBackground
        expansion.targetCoverTransparent = transparentCover
    }
    fun resample(coords: LayoutCoordinates) {
        val row = metaRow ?: return
        if (!coords.isAttached || !row.isAttached) return
        self.value = coords
        anchor = coords.localPositionOf(row, Offset(0f, row.size.height / 2f))
    }
    LaunchedEffect(metaRow) {
        val coords = self.value ?: return@LaunchedEffect
        resample(coords)
    }
    val coverContent: @Composable () -> Unit = remember(
        coverLayer, expansion, artwork, coverIsSmall, thumbnail,
    ) {
        {
            PlayerCoverArtwork(artwork, expansion, coverLayer, coverIsSmall, thumbnail)
        }
    }
    SideEffect { expansion.targetCoverContent = coverContent }
    Box(
        modifier = Modifier
            .size(side)
            .then(
                if (onCoverClick != null) Modifier.clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = "打开歌词",
                    onClick = onCoverClick,
                ) else Modifier
            )
            .onGloballyPositioned {
                expansion.onTargetCoverPositioned(it)
                resample(it)
            },
    )
}
@Composable
private fun PlayerMoreButton(
    song: NowPlaying,
    connection: PlaybackConnection,
    sleepTimer: SleepTimer,
    likeState: PlayerLikeUiState,
    onToggleLike: () -> Unit,
    onOpenArtist: (Long, String) -> Unit,
    onOpenAlbum: (Long, String) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onOpenCredits: (Song) -> Unit,
    background: ColorProducer,
    tint: ColorProducer,
    menuColors: BottomPopupMenuColors,
) {
    val context = LocalContext.current
    BottomPopupMenu(
        colors = menuColors,
        callerShape = remember {
            RoundedRectangle(MetaButtonSize / 2)
        },
        callerContainerColor = background,
        menuContent = {
            val queue = remember { connection.queue.value }
            val currentSong =
                queue.entries.getOrNull(queue.currentIndex)?.song?.takeIf { it.id == song.id }
                    ?: queue.entries.firstOrNull { it.song.id == song.id }?.song
                    ?: Song(
                        id = song.id,
                        name = song.title,
                        artists = listOf(song.artist).filter { it.isNotBlank() },
                        cover = song.cover.orEmpty(),
                        explicit = song.explicit,
                    )
            SongMenuContent(
                song = currentSong,
                likeState = likeState,
                onToggleLike = onToggleLike,
                onShare = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "${currentSong.name} - ${currentSong.artistText}\nhttps://music.163.com/song?id=${currentSong.id}",
                        )
                    }
                    context.startActivity(Intent.createChooser(intent, "分享歌曲"))
                },
                onAddToPlaylist = { onAddToPlaylist(currentSong) },
                onOpenAlbum = onOpenAlbum,
                onOpenArtist = onOpenArtist,
                onOpenCredits = onOpenCredits,
                sleepTimer = sleepTimer,
                playerMenu = true,
            )
        },
    ) { openMenu ->
        CircleIconButton(
            iconRes = R.drawable.ellipsis,
            label = "更多",
            background = background,
            tint = tint,
            onClick = openMenu,
            size = MetaButtonSize,
        )
    }
}
@Composable
private fun PlayerLikeButton(
    songId: Long,
    background: ColorProducer,
    tint: ColorProducer,
    likeState: PlayerLikeUiState,
    onToggleLike: () -> Unit,
) {
    val liked = likeState.songId == songId && likeState.liked == true
    CircleIconButton(
        iconRes = if (liked) R.drawable.star_fill else R.drawable.star,
        label = if (liked) "取消喜爱" else "喜爱",
        background = background,
        tint = tint,
        onClick = onToggleLike,
        enabled = likeState.songId == songId && !likeState.busy,
        size = MetaButtonSize,
    )
}
@Composable
private fun RowScope.PlayerMeta(
    song: NowPlaying,
    connection: PlaybackConnection,
    onOpenArtist: (Long, String) -> Unit,
    titleColor: ColorProducer,
    artistColor: ColorProducer,
    menuContainerColor: ColorProducer,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val menuClick = remember { mutableStateOf({}) }
    val queue by connection.queue.collectAsState()
    val queueSong = queue.entries.getOrNull(queue.currentIndex)?.song
        ?.takeIf { it.id == song.id }
    val names = queueSong?.artists?.filter { it.isNotBlank() }
        ?: listOf(song.artist).filter { it.isNotBlank() }
    val ids = queueSong?.artistIds.orEmpty()
    val pairs = names.mapIndexedNotNull { index, name ->
        ids.getOrNull(index)?.let { id -> if (id > 0L) id to name else null }
    }.distinctBy { it.first }
    Column(
        modifier = modifier
            .weight(1f)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { menuClick.value() },
            ),
    ) {
        PlayerText(
            text = song.title,
            explicit = song.explicit,
            explicitColor = artistColor,
            style = MaterialTheme.type.title4,
            color = titleColor,
            modifier = Modifier
                .fillMaxWidth()
                .marquee(),
        )
        VGap(2.dp)
        if (pairs.isNotEmpty()) {
            PlayerArtistMenu(
                artists = pairs,
                onOpenArtist = onOpenArtist,
                containerColor = menuContainerColor,
                contentColor = titleColor,
                contentVariantColor = artistColor,
            ) { openMenu ->
                SideEffect { menuClick.value = openMenu }
                PlayerText(
                    text = song.artist,
                    style = MaterialTheme.type.body,
                    color = artistColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .indication(interactionSource, AlphaIndication())
                        .marquee(),
                )
            }
        } else {
            PlayerText(
                text = song.artist,
                style = MaterialTheme.type.body,
                color = artistColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .marquee(),
            )
        }
    }
}
@Composable
private fun PlayerText(
    text: String,
    style: TextStyle,
    color: ColorProducer,
    modifier: Modifier = Modifier,
    explicit: Boolean = false,
    explicitColor: ColorProducer? = null,
) {
    ExplicitText(
        text = text,
        explicit = explicit,
        explicitColor = explicitColor?.invoke() ?: Color.Unspecified,
        style = style.merge(textMotion = TextMotion.Animated),
        color = color(),
        maxLines = 1,
        modifier = modifier,
    )
}
@Composable
internal fun PlayerProgress(
    stateFlow: StateFlow<PlaybackState>,
    onSeek: (Long) -> Unit,
    seekState: PlayerSeekState,
    preferencesStore: PlaybackPreferencesStore,
    contentColor: ColorProducer,
    contentVariantColor: ColorProducer,
    modifier: Modifier = Modifier,
) {
    val state by stateFlow.collectAsStateWithLifecycle()
    val positionMs = state.positionMs
    val durationMs = state.durationMs
    val dragging by seekState.isDragging
    val previewPosition by seekState.previewPosition
    val target = previewPosition?.takeIf { durationMs > 0L }?.let {
        (it.toFloat() / durationMs).coerceIn(0f, 1f)
    } ?: state.progress
    DisposableEffect(seekState) { onDispose { seekState.cancel() } }
    LaunchedEffect(seekState, state.discontinuity) {
        seekState.onPlaybackDiscontinuity(stateFlow.value.discontinuity)
    }
    LaunchedEffect(seekState, dragging, previewPosition != null) {
        if (!dragging && seekState.previewPosition.value != null) {
            delay(1500.milliseconds)
            seekState.cancel()
        }
    }
    val smooth = key(state.discontinuity) {
        animateFloatAsState(
            targetValue = target,
            animationSpec = if (dragging) snap() else tween(ProgressTweenMs, easing = LinearEasing),
            label = "PlayerProgress",
        )
    }
    val currentProgress by rememberUpdatedState(smooth)
    Column(modifier = modifier.fillMaxWidth()) {
        WavyLinearProgress(
            progress = { currentProgress.value },
            modifier = Modifier
                .padding(top = 8.dp)
                .fillMaxWidth()
                .height(TrackTouchHeight)
                .pointerInput(seekState, durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            seekState.begin(
                                (currentProgress.value * durationMs).toLong(),
                                durationMs
                            )
                        },
                        onDragEnd = {
                            seekState.commit(stateFlow.value.discontinuity)?.let(onSeek)
                        },
                        onDragCancel = seekState::cancel,
                        onHorizontalDrag = { change, delta ->
                            change.consume()
                            seekState.dragBy(delta / size.width.coerceAtLeast(1), durationMs)
                        },
                    )
                },
            activeColor = contentColor,
            trackColor = contentVariantColor,
            strokeWidth = TrackThickness,
            waveHeight = TrackWaveHeight,
            wavelength = TrackWavelength,
            rolling = state.isPlaying,
            interacting = dragging,
            playheadWidth = TrackPlayheadWidth,
            playheadHeight = TrackPlayheadHeight,
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            PlayerText(
                text = formatTime(previewPosition ?: positionMs),
                style = MaterialTheme.type.footnote,
                color = contentVariantColor,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            PlayerAudioQuality(
                preferencesStore = preferencesStore,
                song = state.song,
                resolving = state.isBuffering || state.pendingPlay,
                color = contentVariantColor,
                modifier = Modifier.align(Alignment.Center),
            )
            PlayerText(
                text = formatTime(durationMs),
                style = MaterialTheme.type.footnote,
                color = contentVariantColor,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}
@Composable
private fun PlayerAudioQuality(
    preferencesStore: PlaybackPreferencesStore,
    song: NowPlaying?,
    resolving: Boolean,
    color: ColorProducer,
    modifier: Modifier = Modifier,
) {
    val resolved by preferencesStore.resolved.collectAsState()
    val requestedQuality by preferencesStore.effectiveQuality.collectAsState()
    val key = song?.queueEntryUid?.let { "${song.id}@$it" }
    var retained by remember(preferencesStore) { mutableStateOf<Pair<String?, ResolvedAudioQuality>?>(null) }
    val sameEntry = key != null && retained?.first == key
    val actual = resolved[key]?.takeIf {
        it.songId == song?.id && (!resolving || sameEntry || it.requestedQuality == requestedQuality)
    }
    val shown = actual ?: retained?.second?.takeIf {
        song != null && (sameEntry || (resolving && it.requestedQuality == requestedQuality))
    }
    SideEffect {
        if (actual != null) retained = key to actual
        else if (shown == null) retained = null
    }
    val badgeQuality = shown?.quality?.takeIf {
        it == AudioQuality.LOSSLESS || it == AudioQuality.HIRES
    }
    val displayRequest = remember(preferencesStore, key) { shown?.requestedQuality ?: requestedQuality }
    var lastBadgeQuality by remember(preferencesStore, displayRequest) { mutableStateOf<AudioQuality?>(null) }
    SideEffect { if (badgeQuality != null) lastBadgeQuality = badgeQuality }
    val visibility = remember(preferencesStore, displayRequest) { MutableTransitionState(false) }
    visibility.targetState = badgeQuality != null
    AnimatedVisibility(
        visibleState = visibility,
        modifier = modifier,
        enter = fadeIn(tween(AudioQualityFadeMs)),
        exit = fadeOut(tween(AudioQualityFadeMs)),
    ) {
        val displayedQuality = badgeQuality ?: lastBadgeQuality ?: return@AnimatedVisibility
        val iconRes = R.drawable.lossless
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
            PlayerText(
                text = displayedQuality.displayName,
                style = MaterialTheme.type.footnote,
                color = color
            )
        }
    }
}
@Composable
internal fun PlayerControls(
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onNextHoldChange: ((Boolean) -> Unit)? = null,
    buttonColor: ColorProducer,
    buttonIconColor: ColorProducer,
    playButtonColor: ColorProducer,
    playButtonIconColor: ColorProducer,
    modifier: Modifier = Modifier,
) {
    val indication = remember { DimIndication(color = Color.White) }
    val previousMotion = remember { SkipIconMotion() }
    val nextMotion = remember { SkipIconMotion() }
    val scope = rememberCoroutineScope()
    val press = rememberPressAnimatable(
        atRest = 0f,
        whenPressed = 1f,
        onPressSpec = Springs.smooth(150),
        onReleaseSpec = Springs.smooth(200, 0.3),
    )
    val playShape = remember { RoundedRectangle(20.dp) }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .width(80.dp)
                .height(80.dp)
                .graphicsLayer {
                    translationX = direction * 8.dp.toPx() * (1f - press.progress.value)
                }
                .clip(Capsule())
                .drawBackground(buttonColor)
                .pressable(
                    interactionSource = null,
                    indication = indication,
                    onClick = {
                        previousMotion.play(scope)
                        onPrevious()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            CanvasSkipIcon(
                forward = false,
                color = buttonIconColor,
                motion = previousMotion,
                modifier = Modifier.size(32.dp),
            )
        }
        HGap(8.dp)
        Box(
            modifier = Modifier
                .width(144.dp)
                .height(80.dp)
                .graphicsLayer {
                    shape = CenteredPlayButtonShape(
                        width = (128.dp + 16.dp * press.progress.value).toPx(),
                        shape = playShape,
                    )
                    clip = true
                }
                .drawBackground(playButtonColor)
                .pressable(
                    onClick = onTogglePlay,
                    interactionSource = press.interactionSource,
                    indication = indication,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CanvasPlayPauseIcon(
                isPlaying = isPlaying,
                color = playButtonIconColor,
                modifier = Modifier.size(32.dp),
            )
        }
        HGap(8.dp)
        Box(
            modifier = Modifier
                .width(80.dp)
                .height(80.dp)
                .graphicsLayer {
                    translationX = -direction * 8.dp.toPx() * (1f - press.progress.value)
                }
                .clip(Capsule())
                .drawBackground(buttonColor)
                .pressable(
                    interactionSource = null,
                    indication = indication,
                    onClick = {
                        nextMotion.play(scope)
                        onNext()
                    },
                    onLongPressChange = onNextHoldChange,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CanvasSkipIcon(
                forward = true,
                color = buttonIconColor,
                motion = nextMotion,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}
private class CenteredPlayButtonShape(private val width: Float, private val shape: Shape) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val visibleWidth = width.coerceAtLeast(0f)
        val outline = shape.createOutline(Size(visibleWidth, size.height), layoutDirection, density)
        val path = Path().apply {
            when (outline) {
                is Outline.Generic -> addPath(outline.path)
                is Outline.Rounded -> addRoundRect(outline.roundRect)
                is Outline.Rectangle -> addRect(outline.rect)
            }
            translate(Offset((size.width - visibleWidth) / 2f, 0f))
        }
        return Outline.Generic(path)
    }
}
private fun formatTime(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
}
