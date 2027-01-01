package com.niki914.neomusic.lyrics.ui.composable.lyrics

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.indication
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.lyrics.ui.internal.effects.lyricsVisualLayer
import com.niki914.neomusic.lyrics.ui.internal.effects.lyricsAlignmentOrigin
import com.niki914.neomusic.lyrics.ui.internal.effects.lyricsScaleHeightTranslation
import com.niki914.neomusic.lyrics.ui.internal.interaction.detectLyricsLineGestures
import com.nevoit.material.core.animation.rememberPressAnimatable
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.theme.tokens.Springs

@Composable
fun LyricsLineItem(
    isFocused: Boolean,
    isRightAligned: Boolean,
    onLineClicked: () -> Unit,
    onLinePressed: () -> Unit,
    blurRadius: () -> Float,
    modifier: Modifier = Modifier,
    activeAlpha: Float = 1f,
    inactiveAlpha: Float = 0.4f,
    blendMode: BlendMode = BlendMode.SrcOver,
    isInteractive: Boolean = true,
    visualHeight: Float = 0f,
    verticalOverflow: Float = 0f,
    heightOffset: () -> Float = { 0f },
    content: @Composable () -> Unit,
) {
    val scaleState by
    animateFloatAsState(
        targetValue = if (isFocused) 1f else 0.98f,
        animationSpec =
            if (isFocused) {
                Springs.smooth(600, 0.0, 0.0001f)
            } else {
                Springs.smooth(300, 0.0, 0.0001f)
            },
        label = "scale",
    )

    val alphaState by
    animateFloatAsState(
        targetValue = if (isFocused) activeAlpha else inactiveAlpha,
        label = "alpha",
    )

    val press = rememberPressAnimatable(
        atRest = 1f,
        whenPressed = 0.95f,
        onPressSpec = Springs.snappy(500, 0.1, 0.0001f),
        onReleaseSpec = Springs.snappy(400, 0.0, 0.0001f),
        interrupt = true,
        minPressMillis = 100L
    )
    val onClick by rememberUpdatedState(onLineClicked)
    val onLongClick by rememberUpdatedState(onLinePressed)
    val hapticFeedback = LocalHapticFeedback.current

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .lyricsVisualLayer(visualHeight, verticalOverflow) {
                    scaleX = scaleState
                    scaleY = scaleState
                    transformOrigin = lyricsAlignmentOrigin(isRightAligned)

                    translationY = lyricsScaleHeightTranslation(scaleState, heightOffset())
                    this.blendMode = blendMode
                    compositingStrategy = CompositingStrategy.Auto
                }
                .graphicsLayer {
                    scaleX = press.progress.value
                    scaleY = press.progress.value
                }
    ) {

        if (isInteractive)
            Box(
                Modifier
                    .matchParentSize()
                    .clip(RoundedRectangle(20.dp))
                    .indication(
                        interactionSource = press.interactionSource,
                        indication = DimIndication(
                            color = Color.White,
                            finishPressOnRelease = true,
                            maxAlpha = 0.05f
                        )
                    )
                    .pointerInput(press.interactionSource, hapticFeedback) {
                        detectLyricsLineGestures(
                            interactionSource = press.interactionSource,
                            onTap = { onClick() },
                            onLongPress = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClick()
                            },
                        )
                    }
                    .semantics {
                        onClick {
                            onClick()
                            true
                        }
                        onLongClick {
                            onLongClick()
                            true
                        }
                    }
            )

        Box(
            Modifier.lyricsVisualLayer(visualHeight, verticalOverflow) {
                alpha = alphaState
                val radius = blurRadius()
                renderEffect =
                    if (radius > 0f) {
                        BlurEffect(
                            radiusX = radius,
                            radiusY = radius,
                            edgeTreatment = TileMode.Clamp,
                        )
                    } else null
            }
        ) {
            content()
        }
    }
}
