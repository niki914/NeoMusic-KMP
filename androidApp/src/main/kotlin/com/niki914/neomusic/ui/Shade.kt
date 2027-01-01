package com.niki914.neomusic.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.nevoit.material.core.layout.isScrolledPast
import com.nevoit.material.core.modifier.smoothGradient
import com.nevoit.material.core.utility.rememberColorProducer

private val BottomShadeContentHeight = 156.dp + 24.dp
private val BottomShadeTouchHeight = 156.dp - 12.dp
internal val TopShadeContentHeight = 72.dp + 48.dp

@Composable
internal fun rememberTopShadeAlpha(visible: Boolean): State<Float> = animateFloatAsState(
    targetValue = if (visible) 1f else 0f,
    animationSpec = tween(durationMillis = 200),
    label = "topShadeAlpha",
)

@Composable
fun BoxScope.BottomShade(
    color: ColorProducer,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .smoothGradient(
                color = color,
                start = 0f,
                end = 0.5f,
                intensity = 0.8f,
            )

            .padding(top = BottomShadeContentHeight - BottomShadeTouchHeight)
            .clickable(
                interactionSource = null,
                indication = null,
            ) {}
            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
            .height(BottomShadeTouchHeight)
    )
}

@Composable
fun BoxScope.BottomShade(
    color: Color,
    modifier: Modifier = Modifier,
) = BottomShade(color = rememberColorProducer(color), modifier = modifier)

@Composable
fun BoxScope.TopShade(
    color: ColorProducer,
    alpha: () -> Float = { 1f },
    modifier: Modifier = Modifier,
    fadeStart: Float = 0.5f,
) {
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .graphicsLayer { this.alpha = alpha() }
            .fillMaxWidth()
            .smoothGradient(color = color, start = 1f, end = fadeStart, intensity = 0.8f)
            .statusBarsPadding()
            .then(modifier),
    )
}

@Composable
fun BoxScope.TopShade(
    color: Color,
    alpha: () -> Float = { 1f },
    modifier: Modifier = Modifier,
    fadeStart: Float = 0.5f,
) = TopShade(
    color = rememberColorProducer(color),
    alpha = alpha,
    modifier = modifier,
    fadeStart = fadeStart,
)

@Composable
internal fun rememberTopShadeAlpha(listState: LazyListState): State<Float> {
    val threshold = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp
    val visible by listState.isScrolledPast(threshold)
    return rememberTopShadeAlpha(visible)
}

@Composable
internal fun rememberTopShadeAlpha(listState: LazyGridState): State<Float> {
    val threshold = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp
    val visible by listState.isScrolledPast(threshold)
    return rememberTopShadeAlpha(visible)
}
