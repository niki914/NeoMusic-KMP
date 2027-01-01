package com.niki914.neomusic.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niki914.neomusic.R
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.ui.isListTopBlurSupported
import com.niki914.neomusic.ui.listTopBlur
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.nevoit.kinetic.layout.indicator.ScrollIndicatorSpec
import com.nevoit.material.core.animation.animatePremultipliedColorAsState
import com.nevoit.material.core.component.BottomSheet
import com.nevoit.material.core.component.CircleIconButton
import com.nevoit.material.core.component.ModalTopBar
import com.nevoit.material.core.component.ModalTopBarShade
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.layout.LocalOverscrollVisualOffset
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.core.layout.isScrolledPast
import com.nevoit.material.core.modifier.BlurInputScale
import com.nevoit.material.core.modifier.progressiveTopBlur
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.theme.MaterialTheme

data class ArtistDetailsRequest(
    val id: Long,
    val name: String,
    val cover: String,
    val description: String,
    val appleArtwork: String = "",
)

internal val LocalOpenArtistDetails =
    staticCompositionLocalOf<(ArtistDetailsRequest) -> Unit> { {} }

@Composable
internal fun ArtistDetailsSheet(
    request: ArtistDetailsRequest,
    onDismissed: () -> Unit,
    palette: CoverPalette? = null,
    listBlurEnabled: Boolean = true,
) {
    MaterialTheme(darkTheme = true, specs = MaterialTheme.specs, type = MaterialTheme.type) {
        ArtistDetailsContent(request, onDismissed, palette, listBlurEnabled)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistDetailsContent(
    request: ArtistDetailsRequest,
    onDismissed: () -> Unit,
    palette: CoverPalette?,
    listBlurEnabled: Boolean,
) {
    val useListBlur = listBlurEnabled && isListTopBlurSupported()
    var coverFailed by remember(request.id, request.cover) { mutableStateOf(false) }
    val cover = request.cover.takeUnless { coverFailed }.orEmpty()
    var seed by remember(cover) { mutableStateOf(palette?.cached(cover)) }
    LaunchedEffect(cover) {
        if (palette != null && cover.isNotEmpty()) seed = palette.seed(cover)
    }
    val baseColors = MaterialTheme.colors
    val background by animateColorAsState(
        seed?.primaryTone(BgToneDark)?.let(::Color) ?: baseColors.elevatedPageBackground,
        tween(300), label = "artistDetailsBackground",
    )
    val content = seed?.primaryTone(100)?.let(::Color) ?: baseColors.content
    val backBackground by animatePremultipliedColorAsState(
        seed?.primaryTone(CircleToneDark.toInt())?.let(::Color) ?: baseColors.iconButtonBackground,
        tween(500), label = "artistDetailsBackBackground",
    )
    val backTint by animateColorAsState(
        seed?.primaryTone(CircleIconToneDark.toInt())?.let(::Color) ?: baseColors.onIconButton,
        tween(500), label = "artistDetailsBackTint",
    )
    val contentVariant by animateColorAsState(
        seed?.primaryTone(VariantToneDark.toInt())?.let(::Color) ?: baseColors.contentVariant,
        tween(300), label = "artistDetailsVariant",
    )
    val colors = baseColors.copy(
        pageBackground = background,
        elevatedPageBackground = background,
        content = content,
        contentVariant = contentVariant,
        primary = content,
        scrimNormal = content.copy(alpha = .1f),
    )
    val biography = remember(request.description) {
        AnnotatedString(request.description.trim())
    }
    val listState = rememberLazyListState()
    val controlsBottom = 72.dp
    val bottom = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues()
        .calculateBottomPadding() + 24.dp
    val width = LocalWindowInfo.current.containerDpSize.width
    val scrolled by listState.isScrolledPast(width * 0.8f)
    val shadeAlpha = rememberTopShadeAlpha(scrolled)
    val title = request.name

    MaterialTheme(
        darkTheme = true,
        colors = colors,
        specs = MaterialTheme.specs,
        type = MaterialTheme.type,
    ) {
        BottomSheet(onDismissed = onDismissed) { slideOut ->
            VerticalStack(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .listTopBlur(
                        height = controlsBottom + 12.dp,
                        radius = 16.dp,
                        background = rememberColorProducer(colors.elevatedPageBackground),
                        enabled = useListBlur,
                        progress = { shadeAlpha.value },
                    )
                    .progressiveTopBlur(
                        height = controlsBottom,
                        radius = 16.dp,
                        inputScale = BlurInputScale.Fixed(1 / 3f),
                        enabled = listBlurEnabled && !useListBlur,
                        alpha = { shadeAlpha.value },
                    )
                    .testTag("artist-details-sheet"),
                contentPadding = PaddingValues(bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(-HeaderRise),
                scrollIndicator = ScrollIndicatorSpec(
                    startPadding = controlsBottom,
                    endPadding = bottom,
                ),
            ) {
                item(key = "artist-details-header") {
                    val overscrollVisual = LocalOverscrollVisualOffset.current
                    Box(
                        Modifier
                            .animateItem(tween(200), null, tween(200))
                            .fillMaxWidth()
                            .height(width + HeaderRise),
                    ) {
                        HeaderCoverImage(
                            url = cover,
                            widthDp = width.value.toInt(),
                            memoryCover = false,
                            onError = { coverFailed = true },
                            crossfadeFromMemory = true,
                            modifier = Modifier
                                .graphicsLayer {
                                    val offset =
                                        overscrollVisual?.visualOffset?.y?.coerceAtLeast(0f) ?: 0f
                                    val scale = 1f + offset / size.height.coerceAtLeast(1f)
                                    scaleX = scale
                                    scaleY = scale
                                    transformOrigin = TransformOrigin(.5f, 1f)
                                }
                                .fillMaxSize(),
                        )
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(HeaderRise * HeaderGradientRiseMultiplier)
                                .headerCoverGradient(rememberColorProducer(background)),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(width),
                            contentAlignment = Alignment.BottomStart,
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.type.largeTitleEmphasized,
                                color = content,
                                modifier = Modifier.padding(horizontal = 24.dp),
                            )
                        }
                    }
                }
                if (biography.isNotEmpty()) item(key = "artist-details-biography") {
                    Column(
                        Modifier
                            .animateItem(tween(200), null, tween(200))
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .padding(top = 36.dp),
                    ) {
                        Text("简介", style = MaterialTheme.type.title3Emphasized, color = content)
                        VGap(12.dp)
                        Text(
                            biography,
                            style = MaterialTheme.type.body.copy(lineHeight = 22.sp),
                            color = contentVariant,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        alpha = shadeAlpha.value
                    },
            ) {
                ModalTopBarShade(visible = true)
            }
            ModalTopBar(
                leading = {
                    CircleIconButton(
                        iconRes = R.drawable.chevron_left_nav,
                        label = "返回",
                        background = backBackground,
                        tint = backTint,
                        onClick = slideOut,
                    )
                },
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}
