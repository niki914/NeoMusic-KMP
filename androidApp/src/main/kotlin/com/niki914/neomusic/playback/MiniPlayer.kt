package com.niki914.neomusic.playback

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.ui.ExplicitText
import com.nevoit.material.clip.cornerMaskClip
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.interaction.pressable
import com.nevoit.material.core.modifier.drawBackground
import com.nevoit.material.core.modifier.marquee
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.theme.MaterialTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map


@Composable
fun MiniPlayer(
    stateFlow: StateFlow<PlaybackState>,
    onClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.cardBackground),
    contentColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.content),
    contentVariantColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.contentVariant),
    progressColor: ColorProducer = rememberColorProducer(MaterialTheme.colors.primary),
    expansion: PlayerExpansionState? = null,
) {
    val header by remember(stateFlow) {
        stateFlow.map { Triple(it.song, it.isPlayingOptimistic, it.error) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = remember {
        stateFlow.value.let {
            Triple(it.song, it.isPlayingOptimistic, it.error)
        }
    })
    val progressState = stateFlow.collectAsStateWithLifecycle()
    val song = header.first ?: return
    val cover = song.cover.orEmpty()
    val localWaitExpired = remember(cover) { mutableStateOf(false) }
    LaunchedEffect(cover, expansion) {
        if (expansion != null) return@LaunchedEffect
        delay(PlayerArtworkWaitTimeoutMs)
        localWaitExpired.value = true
    }
    val waitExpired = expansion?.let { it.expandedArtworkExpiredCover == cover } ?: localWaitExpired.value
    val nextMotion = remember { SkipIconMotion() }
    val scope = rememberCoroutineScope()
    val boxWidth = LocalWindowInfo.current.containerDpSize.width - 24.dp
    val boxHeight = 56.dp
    val coverSize = MiniPlayerCoverSize
    val progressBarWidth = boxWidth - boxHeight
    val heightPx = LocalWindowInfo.current.containerSize.height.toFloat().coerceAtLeast(1f)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    var dragDistance by remember { mutableFloatStateOf(0f) }
    val dragState = rememberDraggableState { delta ->
        dragDistance += delta
        val controller = expansion?.controller
        if (controller != null && (controller.isDragging || delta < 0f)) {
            controller.onDrag(-delta / heightPx)
        }
    }

    val error = header.third
    val errorColor = rememberColorProducer(MaterialTheme.colors.error)
    val visual = remember(expansion, containerColor) {
        if (expansion == null) Modifier.drawBackground(containerColor)
        else Modifier
            .onGloballyPositioned(expansion::onSourcePositioned)
            .drawWithContent {


                expansion.foregroundLayer.record { this@drawWithContent.drawContent() }
                if (!expansion.ownsVisual) {
                    expansion.foregroundLayer.alpha = 1f
                    drawRect(containerColor())
                    drawLayer(expansion.foregroundLayer)
                }
            }
    }
    val coverVisual = remember(expansion) {
        if (expansion == null) Modifier
        else Modifier
            .onGloballyPositioned(expansion::onSourceCoverPositioned)
            .drawWithContent {
                expansion.sourceCoverLayer.record { this@drawWithContent.drawContent() }

                if (!expansion.ownsVisual) drawLayer(expansion.sourceCoverLayer)
            }
    }

    Box(
        modifier = modifier
            .then(
                if (expansion?.ownsVisual == true && expansion.controller.acceptsInput) {
                    Modifier.clearAndSetSemantics {}
                } else Modifier
            )
            .cornerMaskClip(Capsule())
            .then(visual)
            .height(boxHeight)
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStarted = { dragDistance = 0f },
                onDragStopped = { velocity ->
                    val controller = expansion?.controller
                    if (controller?.isDragging == true) controller.onDragEnd(-velocity / heightPx)
                    else if (controller == null && dragDistance < -touchSlop) onClick()
                },
            )

            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .padding(start = 16.dp)
                    .width(coverSize)
                    .height(coverSize)
                    .clip(RoundedRectangle(MiniPlayerCoverRadius))
                    .then(coverVisual)
                    .background(MaterialTheme.colors.scrimNormal),
            ) {
                MiniPlayerSquareCover(cover, waitExpired)
            }
            HGap(10.dp)
            Column(modifier = Modifier.weight(1f)) {
                MiniPlayerText(
                    text = song.title,
                    explicit = song.explicit,
                    explicitColor = contentVariantColor,
                    style = MaterialTheme.type.subHeadline2,
                    fontWeight = FontWeight.Medium,
                    color = contentColor,
                    restartKey = song.id,
                )
                MiniPlayerText(
                    text = error ?: song.artist,
                    style = MaterialTheme.type.footnote,
                    color = if (error != null) errorColor else contentVariantColor,
                    restartKey = song.id,
                )
            }
            HGap()
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .pressable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                CanvasPlayPauseIcon(
                    isPlaying = header.second,
                    modifier = Modifier.size(28.dp),
                    color = contentColor,
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .pressable(onClick = {
                        nextMotion.play(scope)
                        onSkipNext()
                    }),
                contentAlignment = Alignment.Center,
            ) {
                CanvasSkipIcon(
                    forward = true,
                    motion = nextMotion,
                    modifier = Modifier.size(28.dp),
                    color = contentColor,
                )
            }
            HGap(4.dp)
        }

        Canvas(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .clip(Capsule())
                .width(progressBarWidth)
                .height(2.dp)
        ) {
            drawRect(
                color = progressColor(),
                size = size.copy(width = size.width * progressState.value.progress),
            )
        }
    }
}


@Composable
private fun MiniPlayerText(
    text: String,
    style: TextStyle,
    color: ColorProducer,
    restartKey: Any?,
    fontWeight: FontWeight? = null,
    explicit: Boolean = false,
    explicitColor: ColorProducer? = null,
) {
    ExplicitText(
        text = text,
        explicit = explicit,
        explicitColor = explicitColor?.invoke() ?: Color.Unspecified,
        style = style.merge(textMotion = TextMotion.Animated),
        color = color(),
        fontWeight = fontWeight,
        maxLines = 1,
        modifier = Modifier
            .fillMaxWidth()
            .marquee(
                restartKey = restartKey,
                initialDelayMillis = 2000,
                startFadeOffset = 6.dp,
                endFadeOffset = 12.dp,
                spacing = 24.dp,
            ),
    )
}

@Composable
private fun MiniPlayerSquareCover(cover: String, waitExpired: Boolean) {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { MiniPlayerCoverSize.roundToPx() }.coerceAtLeast(1)
    val request = remember(context, cover, sizePx) {
        ImageRequest.Builder(context).data(cover.takeIf { it.isNotEmpty() }).size(sizePx).build()
    }
    val painter = rememberAsyncImagePainter(request, contentScale = ContentScale.Crop)
    val loaded by painter.state.collectAsState()
    val placeholder = remember { ColorPainter(Color.Transparent) }
    val ready = (loaded as? AsyncImagePainter.State.Success)?.takeIf { it.result.request.data == cover }?.painter
    val failed = (loaded as? AsyncImagePainter.State.Error)?.result?.request?.data == cover
    MiniPlayerCover(cover, ready, placeholder, waitExpired, failed)
}

@Composable
internal fun MiniPlayerCover(
    cover: String,
    ready: Painter?,
    placeholder: Painter,
    waitExpired: Boolean,
    failed: Boolean = false,
) {
    var shown by remember { mutableStateOf(ready ?: placeholder) }
    LaunchedEffect(cover, ready, placeholder, waitExpired, failed) {
        if (cover.isEmpty() || failed) shown = placeholder
        else if (ready != null) shown = ready
        else if (waitExpired) shown = placeholder
    }
    PlayerCoverCrossfade(updateTransition(shown, label = "MiniPlayerCover"), CoverCrossfadeMs)
}
