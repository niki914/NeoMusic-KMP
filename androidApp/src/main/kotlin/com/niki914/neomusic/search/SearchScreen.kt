// githooks:ignore-file file-token-limit
package com.niki914.neomusic.search

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.interaction.AlphaIndication
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.theme.MaterialTheme
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.SearchCandidate
import com.niki914.neomusic.data.model.SearchCandidates
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.albumDisplayTitle
import com.niki914.neomusic.data.model.hasPendingInserts
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLikeUiState
import com.niki914.neomusic.ui.ExplicitText
import com.niki914.neomusic.ui.GroupedRow
import com.niki914.neomusic.ui.ItemPosition
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.LoadingMore
import com.niki914.neomusic.ui.ProgressView
import com.niki914.neomusic.ui.SongMenuContent
import com.niki914.neomusic.ui.StatusText
import com.niki914.neomusic.ui.TrackRow
import com.niki914.neomusic.ui.rememberCoverRequest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val SearchCoverSize = 48.dp

@Composable
internal fun SearchRoute(
    viewModel: SearchViewModel,
    presentation: SearchPresentation,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    visible: Boolean,
    onOpenCollection: OpenCollection,
    likeStateFor: (Song) -> PlayerLikeUiState = { PlayerLikeUiState(songId = it.id, liked = null) },
    onToggleLike: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit = {},
    onOpenCredits: (Song) -> Unit = {},
    listBlurEnabled: Boolean = true,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentSongId by remember(connection) {
        connection.state.map { it.song?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val queueActions by remember(connection) {
        connection.queue.map { it.entries.isNotEmpty() to it.hasPendingInserts }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false to false)
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val query = presentation.input.text
    val sourceTitle = if (query.isBlank()) "搜索历史" else "搜索：${query.trim()}"
    val source = remember(sourceTitle) {
        QueueSource(CollectionKind.PLAYLIST, "0", sourceTitle)
    }
    val requestMatched = uiState.query.trim() == query.trim() &&
        uiState.selectedCategory == presentation.category
    val candidates = if (presentation.submitted) {
        if (requestMatched) uiState.results else SearchCandidates()
    } else {
        uiState.suggestions
    }
    val candidateItems = remember(candidates, query, presentation.submitted) {
        if (presentation.submitted) candidates.orderedItems() else candidates.suggestionItems(query)
    }
    val displayedItems = remember(uiState.history, candidateItems, query, candidates.keywords) {
        if (query.isBlank()) uiState.history.map { SearchCandidate.Keyword(it) }
        else candidates.keywords.take(3)
            .map { SearchCandidate.Keyword(it) } + candidateItems
    }
    LaunchedEffect(viewModel) {
        viewModel.loadHistory()
    }
    var lastSubmission by remember { mutableIntStateOf(-1) }
    LaunchedEffect(
        query,
        presentation.active,
        visible,
        presentation.submitted,
        presentation.submission,
        presentation.category,
    ) {
        if (!visible) return@LaunchedEffect
        if (!presentation.active) {
            viewModel.cancelQuery()
            return@LaunchedEffect
        }
        if (presentation.submitted) {
            if (lastSubmission != presentation.submission) {
                lastSubmission = presentation.submission
                viewModel.submit(query, presentation.category)
            } else {
                viewModel.selectCategory(presentation.category, query)
            }
        } else {
            viewModel.onQueryChange(query)
        }
    }
    val submit = {
        if (presentation.submit()) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }
    val listState = rememberLazyGridState()
    val homeState = rememberLazyGridState()
    var resetScroll by rememberSaveable(
        query,
        presentation.submission,
        presentation.category,
    ) {
        mutableStateOf(true)
    }
    LaunchedEffect(
        query,
        presentation.active,
        presentation.submission,
        presentation.category,
    ) {
        if (presentation.active && resetScroll) {
            listState.scrollToItem(0)
            resetScroll = false
        }
    }
    LaunchedEffect(listState, visible, presentation.active, presentation.submitted) {
        if (!visible || !presentation.active || !presentation.submitted) {
            return@LaunchedEffect
        }
        snapshotFlow {
            val page = uiState
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index
            if (!page.isLoading && !page.isLoadingMore &&
                page.moreError == null && page.hasMore && lastVisible != null &&
                lastVisible >= layout.totalItemsCount - 1 - 5
            ) page.query to (page.results.songs.size + page.results.collections.size) else null
        }.collect { nextPage ->
            if (nextPage != null) viewModel.loadMore()
        }
    }
    val itemFadeOut = if (presentation.active) tween<Float>(200) else null
    SearchLayout(
        presentation,
        visible,
        onSubmit = submit,
        blurEnabled = listBlurEnabled,
        listState = listState,
        homeState = homeState,
        homeContent = { opacity ->
            if (uiState.history.isEmpty()) {
                item(key = "search-empty-prompt", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 360.dp)
                            .animateItem(tween(200), null, tween(200))
                            .graphicsLayer { alpha = opacity() }
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "无最近搜索",
                            style = MaterialTheme.type.title3,
                            color = MaterialTheme.colors.content,
                        )
                        VGap(6.dp)
                        Text(
                            "搜索歌曲、艺人、专辑或歌单",
                            style = MaterialTheme.type.body,
                            color = MaterialTheme.colors.contentVariant,
                        )
                    }
                }
            } else {
                items(
                    uiState.history,
                    key = { "history:$it" },
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = { "keyword" },
                ) { keyword ->
                    Box(
                        Modifier
                            .animateItem(tween(200), null, tween(200))
                            .graphicsLayer { alpha = opacity() }) {
                        SearchKeywordRow(
                            keyword = keyword,
                            onClick = {
                                presentation.useKeyword(keyword)
                                submit()
                            },
                        )
                    }
                }
            }
        },
    ) {
        if (query.isBlank() && uiState.history.isNotEmpty()) {
            item(key = "history-title") {
                Row(
                    Modifier
                        .animateItem(tween(200), null, itemFadeOut)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("搜索历史", style = MaterialTheme.type.bodyEmphasized)
                    Text(
                        "清除",
                        style = MaterialTheme.type.subHeadline,
                        color = MaterialTheme.colors.primary,
                        modifier = Modifier.clickable(
                            interactionSource = null,
                            indication = AlphaIndication(),
                            role = Role.Button,
                            onClick = viewModel::clearHistory,
                        ),
                    )
                }
            }
        }
        if (query.isNotBlank()) {
            val errorText = if (presentation.submitted) uiState.error else uiState.suggestionError
            if (errorText != null) {
                item(key = "message") {
                    Box(Modifier.animateItem(tween(200), null, itemFadeOut)) {
                        LoadFailure(
                            onRetry = {
                                if (presentation.submitted) {
                                    viewModel.submit(query, presentation.category, force = true)
                                } else {
                                    viewModel.onQueryChange(query)
                                }
                            },
                        )
                    }
                }
            }
            if (presentation.submitted && requestMatched && candidates.isEmpty &&
                !uiState.isLoading && uiState.error == null
            ) {
                item(key = "empty") {
                    Box(Modifier.animateItem(tween(200), null, itemFadeOut)) {
                        StatusText("没有找到相关内容")
                    }
                }
            }
        }
        if (presentation.submitted && uiState.isLoading && displayedItems.isEmpty()) {
            item(key = "loading") {
                Box(
                    Modifier
                        .animateItem(tween(200), null, itemFadeOut)
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ProgressView(color = MaterialTheme.colors.contentVariant)
                }
            }
        }
        itemsIndexed(
            displayedItems,
            key = { _, candidate -> candidate.key },
            contentType = { _, candidate ->
                when (candidate) {
                    is SearchCandidate.Keyword -> "keyword"
                    is SearchCandidate.Track -> "song"
                    is SearchCandidate.Collection -> "collection"
                }
            },
        ) { index, candidate ->
            val firstInGroup = index == 0 || displayedItems[index - 1] is SearchCandidate.Keyword
            val lastInGroup =
                index == displayedItems.lastIndex || displayedItems[index + 1] is SearchCandidate.Keyword
            val position = when {
                firstInGroup && lastInGroup -> ItemPosition.Single
                firstInGroup -> ItemPosition.First
                lastInGroup -> ItemPosition.Last
                else -> ItemPosition.Middle
            }
            Column(Modifier.animateItem(tween(200), null, itemFadeOut)) {
                if (index > 0 &&
                    (displayedItems[index - 1] is SearchCandidate.Keyword) != (candidate is SearchCandidate.Keyword)
                ) VGap(4.dp)
                when (candidate) {
                    is SearchCandidate.Keyword -> SearchKeywordRow(
                        keyword = candidate.text,
                        onClick = {
                            presentation.useKeyword(candidate.text)
                            submit()
                        },
                    )

                    is SearchCandidate.Track -> {
                        val song = candidate.song
                        val play = {
                            keyboard?.hide()
                            viewModel.playSong(listOf(song), 0, sourceTitle)
                        }
                        TrackRow(
                            song,
                            MaterialTheme.colors.cardBackground,
                            showArtist = true,
                            index = null,
                            position = position,
                            isPlaying = currentSongId == song.id,
                            connection = connection,
                            analysisStore = analysisStore,
                            content = MaterialTheme.colors.content,
                            contentVariant = MaterialTheme.colors.contentVariant,
                            subtitle = listOf("歌曲", song.artistText).filter { it.isNotBlank() }
                                .joinToString(" · "),
                            starColor = MaterialTheme.colors.primary,
                            coverSize = SearchCoverSize,
                            coverVerticalPadding = 12.dp,
                            onClick = play,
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
                                    onOpenAlbum = { id, name ->
                                        onOpenCollection(CollectionKind.ALBUM, id, name, "", "", false)
                                    },
                                    onOpenArtist = { id, name ->
                                        onOpenCollection(CollectionKind.ARTIST, id, name, "", "", false)
                                    },
                                    onOpenCredits = onOpenCredits,
                                    canInsertQueue = queueActions.first,
                                    hasInsertQueue = queueActions.second,
                                    onPlay = play,
                                    onAddNext = { connection.addNext(song, source) },
                                    onAddToInsertQueue = { connection.addToInsertQueue(song, source) },
                                )
                            },
                        )
                    }

                    is SearchCandidate.Collection -> {
                        val info = candidate.info
                        SearchCollectionRow(info, position) {
                            keyboard?.hide()
                            onOpenCollection(
                                info.kind,
                                info.id,
                                info.title,
                                info.cover,
                                info.author,
                                info.explicit,
                            )
                        }
                    }
                }
                if (candidate !is SearchCandidate.Keyword && !lastInGroup) VGap(4.dp)
            }
        }
        if (query.isNotBlank()) {
            if (uiState.isLoadingMore) item(key = "loading-more") {
                LoadingMore(Modifier.animateItem(tween(200), null, itemFadeOut))
            } else if (uiState.moreError != null) item(key = "more-error") {
                LoadFailure(
                    onRetry = viewModel::loadMore,
                    modifier = Modifier
                        .animateItem(tween(200), null, itemFadeOut)
                        .padding(horizontal = 24.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchKeywordRow(keyword: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .heightIn(min = 52.dp)
            .clickable(
                onClick = onClick,
                interactionSource = null,
                indication = DimIndication(shape = Capsule())
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.magnifyingglass),
            null,
            tint = MaterialTheme.colors.contentVariant,
            modifier = Modifier.size(24.dp),
        )
        HGap()
        Text(
            keyword, style = MaterialTheme.type.body, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 16.dp),
        )
    }
}

@Composable
private fun SearchCollectionRow(info: CollectionInfo, position: ItemPosition, onClick: () -> Unit) {
    val colors = MaterialTheme.colors
    val artist = info.kind == CollectionKind.ARTIST
    val type = when (info.kind) {
        CollectionKind.ARTIST -> "艺人"
        CollectionKind.ALBUM -> "专辑"
        else -> "歌单"
    }
    val icon = when (info.kind) {
        CollectionKind.ARTIST -> R.drawable.microphone_stand
        CollectionKind.ALBUM -> R.drawable.album
        else -> R.drawable.music_note_list
    }
    GroupedRow(
        position = position,
        onClick = onClick,
        contentPadding = PaddingValues(12.dp),
    ) {
        Box(
            Modifier
                .size(SearchCoverSize)
                .clip(if (artist) Capsule() else RoundedRectangle(8.dp))
                .background(colors.iconButtonBackground), contentAlignment = Alignment.Center
        ) {
            if (info.cover.isNotBlank()) AsyncImage(
                model = rememberCoverRequest(info.cover),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            else Icon(
                painterResource(icon),
                null,
                tint = colors.contentVariant,
                modifier = Modifier.size(24.dp)
            )
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            ExplicitText(
                if (info.kind == CollectionKind.ALBUM) albumDisplayTitle(
                    info.title,
                    info.albumType
                ) else info.title,
                explicit = info.kind == CollectionKind.ALBUM && info.explicit,
                explicitColor = colors.contentVariant,
                style = MaterialTheme.type.body, maxLines = 1,
            )
            Text(
                listOf(type, info.author.takeUnless { it == type })
                    .filterNotNull()
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.type.subHeadline, color = colors.contentVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}
