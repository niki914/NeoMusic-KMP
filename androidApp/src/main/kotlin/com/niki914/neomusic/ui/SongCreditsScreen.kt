package com.niki914.neomusic.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.hasPendingInserts
import com.niki914.neomusic.detail.formatDuration
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.invoke
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.nevoit.material.core.component.BottomPopupMenu
import com.nevoit.material.core.component.CircleIconButton
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.core.layout.ListStack
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.local.ProvideContentColor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun SongCreditsScreen(
    song: Song,
    onBack: () -> Unit,
    onOpenCollection: OpenCollection,
    connection: PlaybackConnection,
    likeStateFor: (Song) -> PlayerLikeUiState = { PlayerLikeUiState(songId = it.id, liked = null) },
    onToggleLike: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit = {},
    onOpenAlbum: (Long, String) -> Unit = { albumId, name ->
        onOpenCollection(CollectionKind.ALBUM, albumId, name, song.cover, "", song.albumExplicit)
    },
    onOpenArtist: (Long, String) -> Unit = { artistId, name ->
        onOpenCollection(CollectionKind.ARTIST, artistId, name, "", "热门歌曲")
    },
) {
    val context = LocalContext.current
    val queueActions by remember(connection) {
        connection.queue.map { it.entries.isNotEmpty() to it.hasPendingInserts }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false to false)
    val onPlay = { connection.playSongs(listOf(song), 0) }
    val listState = rememberLazyListState()
    val shadeAlpha = rememberTopShadeAlpha(listState)
    val groups = remember(song) {
        buildList {
            val artists = song.artists.filter { it.isNotBlank() }
            if (artists.isNotEmpty()) {
                add("艺人" to artists.map { it to emptyList<String>() })
            }
            if (song.album.isNotBlank()) {
                add("专辑" to listOf(song.album to emptyList<String>()))
            }
            val facts = buildList {
                formatDuration(song.durationMs).takeIf { it.isNotEmpty() }?.let {
                    add("时长" to listOf(it))
                }
            }
            if (facts.isNotEmpty()) {
                add("歌曲信息" to facts)
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        ListStack(
            modifier = Modifier.fillMaxSize().xiaomiListTopBlur(shadeHeight = TopShadeContentHeight) {
                shadeAlpha.value
            },
            state = listState,
        ) {
            item(key = "song-info") {
                CreditsSongInfo(song, null, onPlay)
            }
            if (groups.isEmpty()) {
                Section(header = { "制作人员" }, key = "credits-empty") {
                    Row {
                        Column {
                            Text(
                                "制作人员信息暂不可用",
                                style = MaterialTheme.type.body,
                                color = MaterialTheme.colors.contentVariant,
                            )
                        }
                    }
                }
            }
            groups.forEach { (title, people) ->
                Section(header = { title }, key = "credits-$title") {
                    people.forEach { (name, roles) ->
                        Row {
                            Column {
                                Text(name, style = MaterialTheme.type.body)
                                if (roles.isNotEmpty()) {
                                    Text(
                                        text = roles.joinToString("、"),
                                        style = MaterialTheme.type.footnote,
                                        color = MaterialTheme.colors.contentVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        TopShade(
            color = MaterialTheme.colors.pageBackground,
            alpha = { shadeAlpha.value },
            modifier = Modifier.height(TopShadeContentHeight),
        )
        BottomShade(color = MaterialTheme.colors.pageBackground)
        Box(
            Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(12.dp),
        ) {
            CircleIconButton(
                iconRes = R.drawable.chevron_left_nav,
                label = "返回",
                background = MaterialTheme.colors.iconButtonBackground,
                tint = MaterialTheme.colors.onIconButton,
                onClick = onBack,
            )
        }
        BottomPopupMenu(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp),
            callerShape = remember { Capsule() },
            callerContainerColor = rememberColorProducer(MaterialTheme.colors.iconButtonBackground),
            menuContent = {
                SongMenuContent(
                    song = song,
                    likeState = likeStateFor(song),
                    onToggleLike = { onToggleLike(song) },
                    onShare = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "${song.name} - ${song.artistText}\nhttps://music.163.com/song?id=${song.id}",
                            )
                        }
                        context.startActivity(Intent.createChooser(intent, "分享歌曲"))
                    },
                    onAddToPlaylist = { onAddToPlaylist(song) },
                    onOpenAlbum = onOpenAlbum,
                    onOpenArtist = onOpenArtist,
                    onOpenCredits = {},
                    currentCreditsSongId = song.id,
                    canInsertQueue = queueActions.first,
                    hasInsertQueue = queueActions.second,
                    onPlay = onPlay,
                    onAddNext = { connection.addNext(song) },
                    onAddToInsertQueue = { connection.addToInsertQueue(song) },
                )
            },
        ) { openMenu ->
            CircleIconButton(
                iconRes = R.drawable.ellipsis,
                label = "更多",
                background = MaterialTheme.colors.iconButtonBackground,
                tint = MaterialTheme.colors.onIconButton,
                onClick = openMenu,
            )
        }
    }
}

@Composable
private fun CreditsSongInfo(song: Song, releaseDate: String?, onPlay: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 24.dp, top = 84.dp, end = 24.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AsyncImage(
            model = rememberCoverRequest(song.cover),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(180.dp)
                .clip(RoundedRectangle(12.dp))
                .background(MaterialTheme.colors.cardBackground),
        )
        VGap(20.dp)
        ExplicitText(
            text = song.name,
            explicit = song.explicit,
            explicitColor = MaterialTheme.colors.contentVariant,
            style = MaterialTheme.type.title4Emphasized,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        VGap(4.dp)
        val subtitle = song.artists.filter { it.isNotBlank() }.joinToString(" & ") + " · " +
            listOfNotNull(
                song.album.takeIf { it.isNotBlank() },
                releaseDate,
            ).joinToString(" · ")
        if (subtitle.isNotEmpty()) {
            Text(
                text = subtitle,
                style = MaterialTheme.type.subHeadline,
                color = MaterialTheme.colors.contentVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        VGap(20.dp)
        Row(
            modifier = Modifier
                .width(160.dp)
                .height(48.dp)
                .background(MaterialTheme.colors.iconButtonBackground, Capsule())
                .clickable(
                    enabled = song.playable,
                    onClick = onPlay,
                    indication = DimIndication(shape = Capsule()),
                    interactionSource = null,
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProvideContentColor(MaterialTheme.colors.primary) {
                Icon(
                    painter = painterResource(R.drawable.play_fill),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
                Text(text = "播放", style = MaterialTheme.type.body)
            }
        }
    }
}

