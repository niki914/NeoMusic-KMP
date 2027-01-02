package com.niki914.neomusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayingCoverIndicator
import com.niki914.neomusic.playback.PlayingOutputIndicator
import com.niki914.neomusic.playback.rememberPlayingOpacity
import com.nevoit.material.core.component.BottomPopupMenu
import com.nevoit.material.core.component.BottomPopupMenuScope
import com.nevoit.material.core.component.CircleIconButton
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.core.modifier.drawBackground
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.theme.MaterialTheme

private const val UnplayableAlpha = 0.5f

private val TransparentBackground = ColorProducer { Color.Transparent }

@Composable
internal fun TrackRow(
    song: Song,
    backgroundColor: ColorProducer,
    showArtist: Boolean,
    index: Int?,
    position: ItemPosition,
    isPlaying: Boolean,
    content: ColorProducer,
    contentVariant: ColorProducer,

    subtitle: String? = null,
    showStar: Boolean = true,
    starColor: ColorProducer = contentVariant,
    isLiked: Boolean = false,
    connection: PlaybackConnection? = null,
    analysisStore: AudioAnalysisStore? = null,
    onClick: () -> Unit,
    menuContent: @Composable BottomPopupMenuScope.() -> Unit,
    modifier: Modifier = Modifier,
    coverSize: Dp = 40.dp,
    coverVerticalPadding: Dp = 0.dp,
    loadCover: Boolean = true,
) {
    val shape = position.roundedShape()
    val liked = showStar && isLiked
    val playable = song.playable

    Box(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 12.dp)
                .drawBackground(backgroundColor, shape)
                .clickable(
                    enabled = playable,
                    onClick = onClick,
                    interactionSource = null,
                    indication = DimIndication(shape = shape)
                )
                .padding(start = 12.dp)
                .graphicsLayer { alpha = if (playable) 1f else UnplayableAlpha },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (index == null) {
                Box(
                    modifier = Modifier
                        .padding(vertical = coverVerticalPadding)
                        .size(coverSize)
                        .clip(RoundedRectangle(8.dp)),
                ) {
                    if (loadCover) {
                        AsyncImage(
                            model = rememberCoverRequest(song.cover),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    if (connection != null && analysisStore != null) {
                        PlayingCoverIndicator(
                            isPlaying,
                            connection,
                            analysisStore,
                            Modifier.matchParentSize(),
                        )
                    }
                }
            } else {
                TrackIndex(
                    index = index,
                    isCurrent = isPlaying,
                    color = contentVariant,
                    style = MaterialTheme.type.body.copy(fontFeatureSettings = "tnum"),
                    connection = connection,
                    analysisStore = analysisStore,
                    modifier = Modifier.width(32.dp),
                )
            }
            HGap()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp)
            ) {
                TrackText(
                    text = song.name,
                    explicit = song.explicit,
                    explicitColor = contentVariant,
                    style = MaterialTheme.type.body,
                    color = content,
                    maxLines = 2,
                )
                val second = subtitle ?: song.artistText.takeIf { showArtist }
                if (second != null) {
                    TrackText(
                        text = second,
                        style = MaterialTheme.type.subHeadline2,
                        color = contentVariant,
                        maxLines = 1,
                    )
                }
            }
            HGap()
            var menuActivated by remember { mutableStateOf(false) }
            var pendingAutoOpen by remember { mutableStateOf(false) }
            if (!menuActivated) {
                CircleIconButton(
                    iconRes = R.drawable.ellipsis_vertical,
                    label = "更多",
                    background = TransparentBackground,
                    tint = contentVariant,
                    onClick = {
                        menuActivated = true
                        pendingAutoOpen = true
                    },
                    enabled = playable,
                    iconSize = 24.dp,
                )
            } else {
                BottomPopupMenu(
                    menuContent = menuContent,
                    callerShape = remember { Capsule() },
                    callerContainerColor = TransparentBackground,
                ) { openMenu ->
                    LaunchedEffect(pendingAutoOpen) {
                        if (!pendingAutoOpen) return@LaunchedEffect
                        withFrameNanos { }
                        withFrameNanos { }
                        if (pendingAutoOpen) {
                            pendingAutoOpen = false
                            openMenu()
                        }
                    }
                    CircleIconButton(
                        iconRes = R.drawable.ellipsis_vertical,
                        label = "更多",
                        background = TransparentBackground,
                        tint = contentVariant,
                        onClick = {
                            pendingAutoOpen = false
                            openMenu()
                        },
                        enabled = playable,
                        iconSize = 24.dp,
                    )
                }
            }
        }

        if (liked) {
            Icon(
                painter = painterResource(R.drawable.star_fill_small),
                tint = starColor,
                contentDescription = "已喜爱",
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .graphicsLayer { alpha = if (playable) 1f else UnplayableAlpha }
                    .size(12.dp),
            )
        }
    }
}

@Composable
internal fun TrackRow(
    song: Song,
    backgroundColor: Color,
    showArtist: Boolean,
    index: Int?,
    position: ItemPosition,
    isPlaying: Boolean,
    content: Color,
    contentVariant: Color,
    subtitle: String? = null,
    showStar: Boolean = true,
    starColor: Color = contentVariant,
    isLiked: Boolean = false,
    connection: PlaybackConnection? = null,
    analysisStore: AudioAnalysisStore? = null,
    onClick: () -> Unit,
    menuContent: @Composable BottomPopupMenuScope.() -> Unit,
    modifier: Modifier = Modifier,
    coverSize: Dp = 40.dp,
    coverVerticalPadding: Dp = 0.dp,
) = TrackRow(
    song = song,
    backgroundColor = rememberColorProducer(backgroundColor),
    showArtist = showArtist,
    index = index,
    position = position,
    isPlaying = isPlaying,
    content = rememberColorProducer(content),
    contentVariant = rememberColorProducer(contentVariant),
    subtitle = subtitle,
    showStar = showStar,
    starColor = rememberColorProducer(starColor),
    isLiked = isLiked,
    connection = connection,
    analysisStore = analysisStore,
    onClick = onClick,
    menuContent = menuContent,
    modifier = modifier,
    coverSize = coverSize,
    coverVerticalPadding = coverVerticalPadding,
)

@Composable
private fun TrackText(
    text: String,
    style: TextStyle,
    color: ColorProducer,
    maxLines: Int,
    explicit: Boolean = false,
    explicitColor: ColorProducer? = null,
) {
    ExplicitText(
        text = text,
        explicit = explicit,
        explicitColor = explicitColor?.invoke() ?: Color.Unspecified,
        style = style,
        color = color(),
        maxLines = maxLines,
    )
}

@Composable
private fun TrackIndex(
    index: Int,
    isCurrent: Boolean,
    color: ColorProducer,
    style: TextStyle,
    connection: PlaybackConnection?,
    analysisStore: AudioAnalysisStore?,
    modifier: Modifier = Modifier,
) {
    val opacity = rememberPlayingOpacity(isCurrent)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = index.toString(),
            style = style,
            color = color(),
            modifier = if (opacity == null) Modifier else {
                Modifier.graphicsLayer { alpha = 1f - opacity() }
            },
        )
        // WHY: 本地无 Cirro PlayingTrackNumber，PlayingOutputIndicator 即其同色谱线画布，共用同一 opacity 交叉淡化序号。
        if (opacity != null && connection != null && analysisStore != null) {
            PlayingOutputIndicator(
                connection,
                analysisStore,
                color,
                Modifier.matchParentSize().graphicsLayer { alpha = opacity() },
            )
        }
    }
}

internal fun resolvePosition(size: Int, index: Int): ItemPosition {
    return when {
        size <= 1 -> ItemPosition.Single
        index == 0 -> ItemPosition.First
        index == size - 1 -> ItemPosition.Last
        else -> ItemPosition.Middle
    }
}
