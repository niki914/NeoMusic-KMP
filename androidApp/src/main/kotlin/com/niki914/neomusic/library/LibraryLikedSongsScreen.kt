package com.niki914.neomusic.library

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.niki914.neomusic.data.model.Playlist
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.hasPendingInserts
import com.niki914.neomusic.home.LoginCard
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.ui.BottomShade
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.PageBackButton
import com.niki914.neomusic.ui.PlaybackButtons
import com.niki914.neomusic.ui.StatusText
import com.niki914.neomusic.ui.TopShade
import com.niki914.neomusic.ui.TopShadeContentHeight
import com.niki914.neomusic.ui.rememberTopShadeAlpha
import com.niki914.neomusic.ui.resolvePosition
import com.niki914.neomusic.ui.xiaomiListTopBlur
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.tokens.Springs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun BoxScope.LibraryLikedSongsRoute(
    viewModel: LibraryViewModel,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    onBack: () -> Unit,
    onOpenCollection: OpenCollection,
    onAddToPlaylist: (Song) -> Unit = {},
    onOpenCredits: (Song) -> Unit = {},
    onOpenLogin: () -> Unit = {},
    renderLikedCollection: (@Composable (Playlist) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        viewModel.ensureLikedSongsLoaded()
    }
    val songs = state.likedSongs
    val currentSongId by remember(connection) {
        connection.state.map { it.song?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val queueActions by remember(connection) {
        connection.queue.map { it.entries.isNotEmpty() to it.hasPendingInserts }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false to false)
    val likedPlaylist = state.likedPlaylist
    if (likedPlaylist != null && likedPlaylist.id > 0L && renderLikedCollection != null) {
        renderLikedCollection(likedPlaylist)
        return
    }
    val source = remember { QueueSource(title = "喜爱歌曲") }
    val subTitle = if (songs.isNotEmpty()) "${songs.size} 首" else null
    val listState = rememberLazyListState()
    val shadeAlpha = rememberTopShadeAlpha(listState)
    VerticalStack(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .background(MaterialTheme.colors.pageBackground)
            .xiaomiListTopBlur { shadeAlpha.value },
    ) {
        item(key = "title") {
            PageHeader(
                title = "喜爱歌曲",
                subTitle = subTitle,
                modifier = Modifier
                    .animateItem(tween(200), Springs.crisp(), tween(200))
                    .padding(horizontal = 12.dp),
            )
        }
        if (state.session == Session.LoggedOut) {
            item(key = "login") { LoginCard(onOpenLogin, Modifier.padding(horizontal = 12.dp)) }
        } else if (!state.restored) {
            item(key = "loading") {
                StatusText(if (state.session == Session.Offline) "恢复登录后加载资料库" else "正在加载资料库…")
            }
        } else {
            if (songs.isNotEmpty()) {
                item(key = "play") {
                    Column(
                        Modifier
                            .animateItem(tween(200), Springs.crisp(), tween(200))
                            .padding(horizontal = 12.dp)
                    ) {
                        PlaybackButtons(
                            enabled = true,
                            onPlay = { connection.playSongs(songs, 0, source) },
                            onShuffle = {
                                connection.playSongs(songs, 0, source, shuffle = true)
                            },
                        )
                        VGap(24.dp)
                    }
                }
            }
            if (state.error != null) item(key = "error") {
                LoadFailure({ viewModel.refresh() }, Modifier.padding(horizontal = 12.dp))
            }
            if (songs.isEmpty()) item(key = "liked_loading") {
                StatusText(if (state.isLoading) "正在加载喜爱歌曲…" else "暂无喜爱歌曲")
            }
            itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                LibrarySongRow(
                    song = song,
                    source = source,
                    connection = connection,
                    analysisStore = analysisStore,
                    position = resolvePosition(songs.size, index),
                    isPlaying = currentSongId == song.id,
                    liked = true,
                    queueActions = queueActions,
                    onPlay = { connection.playSongs(songs, index, source) },
                    onToggleLike = { viewModel.toggleLike(song) },
                    onAddToPlaylist = { onAddToPlaylist(song) },
                    onOpenCollection = onOpenCollection,
                    onOpenCredits = onOpenCredits,
                    modifier = Modifier.animateItem(tween(200), Springs.crisp(), tween(200)),
                )
                if (index < songs.lastIndex) VGap(4.dp)
            }
        }
    }
    TopShade(
        color = MaterialTheme.colors.pageBackground,
        alpha = { shadeAlpha.value },
        modifier = Modifier.height(TopShadeContentHeight),
    )
    BottomShade(color = MaterialTheme.colors.pageBackground)
    PageBackButton(onBack, label = "返回资料库")
}
