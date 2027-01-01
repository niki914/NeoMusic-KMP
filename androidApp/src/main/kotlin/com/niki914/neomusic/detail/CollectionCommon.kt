package com.niki914.neomusic.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.compose.AsyncImage
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.request.transformations
import coil3.request.transitionFactory
import coil3.transition.CrossfadeTransition
import coil3.transition.Transition
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.playback.pearmesh.rememberMemoryCoverRequest
import com.niki914.neomusic.ui.ReflectionTransformation
import com.niki914.neomusic.ui.GlReflection
import com.niki914.neomusic.ui.LoadFailure
import com.nevoit.material.core.animation.rememberPressAnimatable
import com.nevoit.material.core.component.CircleIconButton
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.MaterialShapeButton
import com.nevoit.material.core.component.PopupMenu
import com.nevoit.material.core.component.PopupMenuAnchor
import com.nevoit.material.core.component.PopupMenuEntry
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.modifier.smoothGradient
import com.nevoit.material.theme.MaterialShapes
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.scaled
import com.nevoit.material.theme.tokens.Springs
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

internal val PagePadding = 12.dp

internal val TrackCorner = 8.dp

internal val HeaderRise = 128.dp

internal const val HeaderGradientRiseMultiplier = 2f

private const val HeaderGradientEdgeOverlapPx = 2f

internal const val HeaderBleedRatio = 0.35f

internal const val HeaderCoverCapPx = 1024

internal const val BgToneDark = 30

internal const val BgToneLight = 80

internal const val VariantToneDark = 80.0

internal const val VariantToneLight = 40.0

internal const val ButtonToneDark = 50.0

internal const val ButtonToneLight = 90.0

internal const val ButtonIconToneDark = 90.0

internal const val ButtonIconToneLight = 40.0

internal const val ItemBgToneDark = 40.0

internal const val ItemBgToneLight = 90.0

internal const val CircleToneDark = 40.0

internal const val CircleToneLight = 90.0

internal const val CircleIconToneDark = 90.0

internal const val CircleIconToneLight = 30.0

internal fun Modifier.headerCoverGradient(color: ColorProducer): Modifier =
    smoothGradient(color, start = 0f, end = 1f, intensity = 1f).drawBehind {
        drawRect(
            color = color(),
            topLeft = Offset(0f, size.height - HeaderGradientEdgeOverlapPx),
            size = Size(size.width, HeaderGradientEdgeOverlapPx * 2f),
        )
    }

@Composable
internal fun HeaderActions(
    canCollect: Boolean,
    subscribed: Boolean,
    subBusy: Boolean,
    leadingIconRes: Int,
    leadingLabel: String,
    onLeading: () -> Unit,
    buttonColor: ColorProducer,
    buttonIconColor: ColorProducer,
    onPlay: () -> Unit,
    onToggleSubscribed: () -> Unit,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val hapticController = LocalHapticFeedback.current

    val press = rememberPressAnimatable(
        atRest = 28f,
        whenPressed = 12f,
        onPressSpec = Springs.smooth(150),
        onReleaseSpec = Springs.smooth(200, 0.3),
        onReleased = { hapticController.performHapticFeedback(HapticFeedbackType.ContextClick) },
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        MaterialShapeButton(
            iconRes = leadingIconRes,
            shape = MaterialShapes.Cookie4Sided,
            label = leadingLabel,
            background = buttonColor,
            tint = buttonIconColor,
            onClick = onLeading,
        )
        HGap(8.dp)
        Box(
            modifier = Modifier
                .height(56.dp)
                .width(128.dp + (28.dp - press.progress.value.dp) / 2)
                .clip(RoundedRectangle(press.progress.value.dp))
                .background(Color.White)
                .clickable(
                    onClick = onPlay,
                    interactionSource = press.interactionSource
                ),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.play_fill),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = Color.Black,
                )
            }
        }
        HGap(8.dp)
        if (trailingContent != null) {
            trailingContent()
        } else if (canCollect) {
            MaterialShapeButton(
                iconRes = if (subscribed) R.drawable.star_fill else R.drawable.star,
                label = if (subscribed) "已收藏" else "收藏",
                shape = MaterialShapes.Sunny.scaled(0.97f),
                background = buttonColor,
                tint = buttonIconColor,
                enabled = !subBusy,
                onClick = onToggleSubscribed,
            )
        } else {
            Spacer(modifier = Modifier.size(56.dp))
        }
    }
}

@Composable
internal fun HeaderConfirmationAction(
    message: String,
    actionLabel: String,
    iconRes: Int,
    label: String,
    busy: Boolean,
    buttonColor: ColorProducer,
    buttonIconColor: ColorProducer,
    contentColor: ColorProducer,
    contentVariantColor: ColorProducer,
    onConfirm: () -> Unit,
) {
    val items = remember(message, actionLabel, busy, onConfirm) {
        listOf(
            PopupMenuEntry.Text(message, textAlign = TextAlign.Center),
            PopupMenuEntry.Divider(),
            PopupMenuEntry.Item(
                text = actionLabel,
                textAlign = TextAlign.Center,
                enabled = !busy,
                onClick = onConfirm,
            )
        )
    }
    PopupMenu(
        items = items,
        enabled = !busy,
        anchor = PopupMenuAnchor.BottomEnd,
        containerColor = buttonColor,
        contentColor = contentColor,
        contentVariantColor = contentVariantColor,
    ) { openMenu ->
        MaterialShapeButton(
            iconRes = iconRes,
            label = label,
            shape = MaterialShapes.Sunny.scaled(0.97f),
            background = buttonColor,
            tint = buttonIconColor,
            enabled = !busy,
            onClick = openMenu,
        )
    }
}

@Composable
internal fun FloatingBar(
    onBack: () -> Unit,
    onShare: () -> Unit,
    background: ColorProducer,
    tint: ColorProducer,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .statusBarsPadding()
            .padding(PagePadding)
            .fillMaxWidth()
            .height(48.dp),
    ) {
        CircleIconButton(
            iconRes = R.drawable.chevron_left_nav,
            label = "返回",
            background = background,
            tint = tint,
            onClick = onBack,
        )
        Spacer(modifier = Modifier.weight(1f))
        CircleIconButton(
            iconRes = R.drawable.share,
            label = "分享",
            background = background,
            tint = tint,
            onClick = onShare,
        )
    }
}

@Composable
internal fun InfoFailure(
    onRetry: () -> Unit,
    contentVariant: Color,
    retryColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PagePadding)
            .padding(top = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LoadFailure(
            onRetry = onRetry,
            modifier = Modifier.padding(horizontal = 8.dp),
            color = contentVariant,
            retryColor = retryColor,
        )
        VGap(24.dp)
    }
}

@Composable
internal fun HeaderCoverImage(
    url: String,
    widthDp: Int,
    memoryCover: Boolean,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
    crossfadeFromMemory: Boolean = false,
) {
    val model = headerCoverModel(url, widthDp, memoryCover, crossfadeFromMemory)
    if (model != null) AsyncImage(
        model = model,
        contentDescription = null,
        onError = { onError() },
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

@Composable
internal fun headerCoverModel(
    url: String,
    widthDp: Int,
    memoryCover: Boolean = false,
    crossfadeFromMemory: Boolean = false,
): Any? {
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = with(density) { widthDp.dp.roundToPx() }
    val side = minOf(widthPx, HeaderCoverCapPx)
    val riseRatio = HeaderRise.value / widthDp
    val risePx = (side * riseRatio).roundToInt()
    val blurRadius = GlReflection.VideoRadiusPx * 1.6f

    if (memoryCover) {
        if (url.isEmpty()) return null
        return rememberMemoryCoverRequest(
            url, side, side + risePx,
            ReflectionTransformation(
                context = context,
                squareDp = side.toFloat(),
                stripDp = side * riseRatio / 3,
                riseDp = side * riseRatio,
                bleedDp = side * riseRatio * HeaderBleedRatio,
                blurDp = blurRadius,
            ),
            crossfadeFromDisk = true,
        )
    }

    return remember(url, side, risePx, crossfadeFromMemory) {
        url.takeIf { it.isNotEmpty() }?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(side, side + risePx)
                .allowHardware(false)
                .transformations(
                    ReflectionTransformation(
                        context = context,
                        squareDp = side.toFloat(),
                        stripDp = side * riseRatio / 3,
                        riseDp = side * riseRatio,
                        bleedDp = side * riseRatio * HeaderBleedRatio,
                        blurDp = blurRadius
                    )
                )
                .crossfade(true)
                .apply { if (crossfadeFromMemory) transitionFactory(ArtistCoverCrossfade) }
                .build()
        }
    }
}

private val ArtistCoverCrossfade = Transition.Factory { target, result ->
    if (result is SuccessResult) CrossfadeTransition(target, result)
    else Transition.Factory.NONE.create(target, result)
}

internal fun metaLine(info: CollectionInfo?): String {
    info ?: return ""
    return when (info.kind) {
        CollectionKind.ALBUM -> {
            val parts = mutableListOf<String>()
            val year = yearOf(info.updateTimeMs)
            if (year > 0) parts += year.toString()
            if (info.albumType.isNotEmpty() && info.albumType != "专辑") parts += info.albumType
            parts.joinToString(" · ")
        }

        CollectionKind.PLAYLIST, CollectionKind.CHART -> formatDate(info.updateTimeMs).orEmpty()
        CollectionKind.DAILY, CollectionKind.ARTIST, CollectionKind.RADIO -> ""
    }
}

internal fun yearOf(ms: Long): Int {
    if (ms <= 0) return 0
    return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).year
}

internal fun footerText(info: CollectionInfo?, songCount: Int, totalMs: Long): String {
    info ?: return ""
    if (songCount <= 0) return ""
    val countLine = buildString {
        append(songCount).append("首歌曲")
        val minutes = totalMs / 60_000
        if (minutes > 0) {
            append(", ")
            val hours = minutes / 60
            if (hours > 0) append(hours).append("小时").append(minutes % 60).append("分钟")
            else append(minutes).append("分钟")
        }
    }
    return when (info.kind) {
        CollectionKind.ALBUM -> {
            val lines = mutableListOf<String>()
            formatDate(info.updateTimeMs)?.let { lines += it }
            lines += countLine
            if (info.company.isNotEmpty()) lines += "Ⓟ ${info.company}"
            lines.joinToString("\n")
        }

        CollectionKind.PLAYLIST, CollectionKind.CHART, CollectionKind.ARTIST, CollectionKind.DAILY,
        CollectionKind.RADIO -> countLine
    }
}

internal fun formatDuration(ms: Long): String {
    if (ms <= 0) return ""
    val totalSeconds = ms / 1000
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}
