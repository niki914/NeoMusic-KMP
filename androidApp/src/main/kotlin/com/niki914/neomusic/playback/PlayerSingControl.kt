package com.niki914.neomusic.playback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.shapes.Capsule
import com.nevoit.material.clip.cornerMaskClip
import com.nevoit.material.core.component.Icon
import com.nevoit.material.theme.tokens.Springs
import com.niki914.neomusic.R
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun PlayerSingControl(
    present: Boolean,
    inputEnabled: Boolean,
    background: ColorProducer,
    tint: ColorProducer,
    state: SingUiState = SingUiState(),
    onToggle: () -> Unit = {},
    onVocalLevelChange: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val visible = present
    val opacity = remember { Animatable(0f) }
    var retained by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            retained = true
            opacity.animateTo(1f, tween(220))
        } else {
            opacity.animateTo(0f, tween(160))
            retained = false
        }
    }
    if (!retained) return

    SingControl(
        state = state,
        onToggle = onToggle,
        onVocalLevelChange = onVocalLevelChange,
        inputEnabled = inputEnabled && visible,
        background = background,
        tint = tint,
        modifier = modifier.graphicsLayer { alpha = opacity.value },
    )
}

@Composable
private fun SingControl(
    state: SingUiState,
    onToggle: () -> Unit,
    onVocalLevelChange: (Float) -> Unit,
    inputEnabled: Boolean,
    background: ColorProducer,
    tint: ColorProducer,
    modifier: Modifier = Modifier,
) {
    val currentState by rememberUpdatedState(state)
    val changeToggle by rememberUpdatedState(onToggle)
    val changeLevel by rememberUpdatedState(onVocalLevelChange)
    var expanded by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragLevel by remember { mutableFloatStateOf(state.vocalLevel) }
    var interaction by remember { mutableStateOf(0) }
    LaunchedEffect(state.enabled) {
        if (!state.enabled) expanded = false
    }
    LaunchedEffect(inputEnabled) {
        if (!inputEnabled) expanded = false
    }
    LaunchedEffect(state.enabled, state.loading, dragging, expanded, interaction) {
        if (state.enabled && !state.loading && expanded && !dragging) {
            delay(3_000.milliseconds)
            expanded = false
            if (currentState.enabled && currentState.vocalLevel == 1f) changeToggle()
        }
    }

    val revealedHeight = animateDpAsState(
        if (expanded && state.enabled) 128.dp else 40.dp,
        Springs.smooth(300),
    )
    val inversion = animateFloatAsState(
        if (state.enabled) 1f else 0f,
        Springs.smooth(200),
    )
    val controlBackground: ColorProducer = remember(background, tint, inversion) {
        ColorProducer { lerp(background(), tint(), inversion.value) }
    }
    val controlTint: ColorProducer = remember(background, tint, inversion) {
        ColorProducer { lerp(tint(), background(), inversion.value) }
    }
    // WHY: while the accompaniment swap is in flight the icon breathes subtly instead of spinning; the transition only runs while loading
    val loadingAlpha: Float = if (state.loading) {
        val alpha by rememberInfiniteTransition(label = "SingLoading").animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(600)),
            label = "SingLoadingAlpha",
        )
        alpha
    } else {
        1f
    }
    val density = LocalDensity.current
    val travel = with(density) { 128.dp.toPx() }
    val capsule = remember { Capsule() }
    val dragState = rememberDraggableState { delta ->
        dragLevel = (dragLevel - delta / travel).coerceIn(0f, 1f)
        changeLevel(dragLevel)
    }
    val interactive = inputEnabled && state.available && !state.loading
    Box(
        modifier = modifier
            .width(40.dp)
            // WHY: the 128dp height is the coordinate space for drag travel, so revealing only changes the clip
            .height(128.dp)
            .alpha(if (state.available || state.enabled) 1f else 0.45f)
            .graphicsLayer {
                // WHY: clipping hit testing too keeps the hidden slider from intercepting lyric gestures
                shape = SingRevealShape(revealedHeight.value.toPx())
                clip = true
            }
            .cornerMaskClip(
                bounds = { size ->
                    val height = with(density) { revealedHeight.value.toPx() }.coerceIn(0f, size.height)
                    Rect(0f, size.height - height, size.width, size.height)
                },
                shape = { capsule },
            )
            .drawBehind {
                val color = controlBackground()
                val reveal = ((revealedHeight.value - 40.dp) / 88.dp).coerceIn(0f, 1f)
                drawRect(color.copy(alpha = color.alpha * (1f - 0.75f * reveal)))
                if (state.enabled) {
                    val fillHeight = size.height * state.vocalLevel
                    drawRect(
                        color = color,
                        topLeft = Offset(0f, size.height - fillHeight),
                        size = Size(size.width, fillHeight),
                    )
                }
            }
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                enabled = interactive && state.enabled,
                onDragStarted = {
                    dragLevel = currentState.vocalLevel
                    dragging = true
                    expanded = true
                },
                onDragStopped = {
                    dragging = false
                    interaction++
                },
            )
            .clickable(enabled = interactive, role = Role.Button) {
                if (!state.enabled) {
                    expanded = true
                    changeToggle()
                } else if (!expanded) changeToggle()
            }
            .semantics {
                contentDescription = "唱歌"
                stateDescription = when {
                    state.loading -> "正在准备人声分离"
                    state.enabled -> "已开启，人声 ${(state.vocalLevel * 100).toInt()}%"
                    !state.available -> "当前歌曲暂无伴奏"
                    else -> "已关闭"
                }
                if (state.enabled) {
                    progressBarRangeInfo = ProgressBarRangeInfo(state.vocalLevel, 0f..1f)
                    setProgress { value ->
                        if (!interactive) false else {
                            changeLevel(value.coerceIn(0f, 1f))
                            expanded = true
                            interaction++
                            true
                        }
                    }
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Icon(
            painter = painterResource(R.drawable.sing_sparkle),
            contentDescription = null,
            tint = controlTint,
            modifier = Modifier
                .padding(bottom = 6.dp)
                .size(28.dp)
                .alpha(if (state.loading) loadingAlpha else 1f),
        )
    }
}

private data class SingRevealShape(val height: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(0f, size.height - height.coerceIn(0f, size.height), size.width, size.height))
}
