package com.niki914.neomusic.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.shapes.RoundedRectangle
import com.nevoit.material.core.animation.rememberPressAnimatable
import com.nevoit.material.core.component.BottomPopupMenuScope
import com.nevoit.material.core.component.Icon
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.tokens.Springs
import coil3.compose.AsyncImage
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.playback.SleepTimer

private const val SongMenuNavigationDelayMillis = 200L

@Composable
fun BottomPopupMenuScope.SongMenuContent(
    song: Song,
    likeState: PlayerLikeUiState,
    onToggleLike: () -> Unit,
    onShare: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenAlbum: (Long, String) -> Unit,
    onOpenArtist: (Long, String) -> Unit,
    onOpenCredits: (Song) -> Unit,
    sleepTimer: SleepTimer? = null,
    canInsertQueue: Boolean = false,
    hasInsertQueue: Boolean = false,
    onPlay: () -> Unit = {},
    onAddNext: () -> Unit = {},
    onAddToInsertQueue: () -> Unit = {},
    playerMenu: Boolean = false,
    currentCollection: Pair<CollectionKind, Long>? = null,
    currentCreditsSongId: Long? = null,
    artistCovers: Map<Long, String> = emptyMap(),
) {
    fun navigate(finishBeforeAction: Boolean = true, action: () -> Unit) = dismissThen(
        SongMenuNavigationDelayMillis,
        finishBeforeAction = finishBeforeAction,
        action = action,
    )
    fun navigateToCollection(target: Pair<CollectionKind, Long>, action: () -> Unit) {
        if (currentCollection == target) dismiss() else navigate(action = action)
    }

    val liked = likeState.songId == song.id && likeState.liked == true
    val likeEnabled = likeState.songId == song.id && !likeState.busy
    var choosingArtist by remember(song.id) { mutableStateOf(false) }
    val artists = remember(song.artistIds, song.artists) {
        song.artists.mapIndexedNotNull { index, name ->
            song.artistIds.getOrNull(index)?.takeIf { it > 0L }?.let { it to name }
        }.distinctBy { it.first }
    }

    Column {
        Submenu(
            expanded = choosingArtist,
            onDismiss = { choosingArtist = false },
        ) {
            artists.forEach { (id, name) ->
                val cover = artistCovers[id].orEmpty()
                SongMenuItem(
                    text = name,
                    icon = if (cover.isBlank()) R.drawable.microphone_stand else null,
                    color = contentColor,
                    leadingContent = if (cover.isBlank()) null else {
                        {
                            AsyncImage(
                                model = rememberCoverRequest(cover),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(40.dp).clip(CircleShape),
                            )
                        }
                    },
                ) {
                    navigateToCollection(CollectionKind.ARTIST to id) { onOpenArtist(id, name) }
                }
            }
        }
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!playerMenu) {
                    SongMenuAction(
                        text = "播放",
                        icon = R.drawable.play,
                        color = actionContentColor,
                        backgroundColor = actionContainerColor,
                    ) {
                        onPlay()
                        dismiss()
                    }
                }
                SongMenuAction(
                    text = if (liked) "取消喜爱" else "喜爱",
                    icon = if (liked) R.drawable.star_fill else R.drawable.star,
                    color = actionContentColor,
                    backgroundColor = actionContainerColor,
                    selected = liked,
                    enabled = likeEnabled,
                ) { onToggleLike() }
                SongMenuAction(
                    text = "分享",
                    icon = R.drawable.share,
                    color = actionContentColor,
                    backgroundColor = actionContainerColor,
                ) {
                    navigate(finishBeforeAction = false, action = onShare)
                }
            }
            SongMenuItem("添加到播放列表", R.drawable.list_add, contentColor) {
                dismiss()
                onAddToPlaylist()
            }
            if (canInsertQueue) {
                SongMenuItem(
                    text = "下一首播放",
                    icon = R.drawable.list_insert,
                    color = contentColor,
                ) {
                    onAddNext()
                    dismiss()
                }
            }
            if (hasInsertQueue) {
                SongMenuItem(
                    text = "添加到插播队列",
                    icon = R.drawable.list_append,
                    color = contentColor,
                    enabled = canInsertQueue,
                ) {
                    onAddToInsertQueue()
                    dismiss()
                }
            }
            SongMenuDivider(contentVariantColor)
            SongMenuItem(
                text = "前往专辑",
                icon = R.drawable.album,
                color = contentColor,
                enabled = song.albumId > 0L,
                subtitle = song.album,
                subtitleColor = contentVariantColor,
            ) {
                navigateToCollection(CollectionKind.ALBUM to song.albumId) {
                    onOpenAlbum(song.albumId, song.album)
                }
            }
            SongMenuItem(
                text = "前往艺人",
                icon = R.drawable.microphone_stand,
                color = contentColor,
                enabled = artists.isNotEmpty(),
                subtitle = song.artistText,
                subtitleColor = contentVariantColor,
            ) {
                if (artists.size == 1) {
                    val (id, name) = artists.single()
                    navigateToCollection(CollectionKind.ARTIST to id) { onOpenArtist(id, name) }
                } else {
                    choosingArtist = true
                }
            }
            if (playerMenu && sleepTimer != null) {
                val sleepDeadline by sleepTimer.deadline.collectAsState()
                var choosingSleepTimer by remember { mutableStateOf(false) }
                Submenu(
                    expanded = choosingSleepTimer,
                    onDismiss = { choosingSleepTimer = false },
                ) {
                    SleepTimerContent(sleepTimer)
                }
                SongMenuItem(
                    text = "定时关闭",
                    icon = R.drawable.timer,
                    color = contentColor,
                    subtitle = if (sleepDeadline != null) "计时中" else null,
                    subtitleColor = contentVariantColor,
                ) { choosingSleepTimer = true }
            }
            if (currentCreditsSongId != song.id) {
                SongMenuItem(
                    text = "查看制作人员",
                    icon = R.drawable.info_circle,
                    color = contentColor,
                ) {
                    navigate { onOpenCredits(song) }
                }
            }
        }
    }
}

@Composable
private fun SongMenuDivider(color: ColorProducer) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(1.dp)
            .drawBehind {
                drawRect(color().let { it.copy(alpha = it.alpha * 0.2f) })
            }
    )
}

@Composable
internal fun RowScope.SongMenuAction(
    text: String,
    @DrawableRes icon: Int,
    color: ColorProducer,
    backgroundColor: ColorProducer,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val press = rememberPressAnimatable(
        1f,
        0f,
        Springs.smooth(100, 0.0, 0.0001f),
        Springs.smooth(200, 0.2, 0.0001f),
    )

    Box(
        modifier = modifier
            .weight(1f)
            .height(64.dp)
            .graphicsLayer {
                this.shape = RoundedRectangle(16.dp + 16.dp * press.progress.value)
                clip = true
            }
            .drawBehind { drawRect(backgroundColor()) }
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = press.interactionSource,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painterResource(icon),
                tint = color,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
            BasicText(
                text,
                style = MaterialTheme.type.footnote.copy(textMotion = TextMotion.Animated),
                color = color,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun SongMenuItem(
    text: String,
    @DrawableRes icon: Int? = null,
    color: ColorProducer,
    enabled: Boolean = true,
    subtitle: String? = null,
    subtitleColor: ColorProducer = color,
    leadingContent: @Composable (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.38f
    val iconColor = remember(color, alpha) { ColorProducer { color().copy(alpha = alpha) } }
    val secondaryColor = remember(subtitleColor, alpha) {
        ColorProducer { subtitleColor().let { it.copy(alpha = it.alpha * alpha) } }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (leadingContent != null) {
            leadingContent()
        } else if (icon != null) {
            Icon(
                painterResource(icon),
                tint = iconColor,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = text,
                style = MaterialTheme.type.body.copy(textMotion = TextMotion.Animated),
                color = iconColor,
            )
            if (!subtitle.isNullOrBlank()) {
                BasicText(
                    subtitle,
                    style = MaterialTheme.type.footnote.copy(textMotion = TextMotion.Animated),
                    color = secondaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
