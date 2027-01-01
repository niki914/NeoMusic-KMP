package com.niki914.neomusic.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.Playlist
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.library.LibraryViewModel
import com.nevoit.kinetic.layout.indicator.ScrollIndicatorSpec
import com.nevoit.material.core.component.BottomSheet
import com.nevoit.material.core.component.CircleIconButton
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.ModalTopBarShade
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.core.layout.VerticalStack
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.tokens.Springs
import kotlinx.coroutines.launch

@Composable
fun AddToPlaylistSheet(
    viewModel: LibraryViewModel,
    song: Song,
    onDismissed: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.session) {
        if (state.session == Session.LoggedOut) {
            viewModel.requireLogin()
            onDismissed()
        }
    }
    AddToPlaylistSheet(
        playlists = state.createdPlaylists,
        playlistError = state.error,
        addingPlaylistId = null,
        onRetry = { viewModel.refresh() },
        onAdd = { playlist -> viewModel.addSongToPlaylistAsync(playlist.id, song) },
        onCreate = { name -> viewModel.createPlaylistAndAddSongAsync(name, song, isPublic = true) },
        onDismissed = onDismissed,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddToPlaylistSheet(
    playlists: List<Playlist>,
    playlistError: String?,
    addingPlaylistId: Long?,
    onRetry: () -> Unit,
    onAdd: (Playlist) -> Unit,
    onCreate: (String) -> Unit,
    onDismissed: () -> Unit,
) {
    val colors = MaterialTheme.colors
    var query by remember { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val searchActive = searching || query.isNotEmpty()
    val imeVisible = WindowInsets.isImeVisible
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun closeSearch() {
        query = ""
        searching = false
        searchFocused = false
        keyboard?.hide()
        focus.clearFocus()
    }

    val filtered = remember(playlists, query) {
        val term = query.trim()
        playlists.filter { it.name.contains(term, ignoreCase = true) }
    }
    val listState = rememberLazyListState()
    val contentTop = 72.dp
    val bottom = maxOf(
        WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding(),
        WindowInsets.ime.asPaddingValues().calculateBottomPadding(),
    ) + 24.dp
    BottomSheet(onDismissed = onDismissed) { dismiss ->
        BackHandler(enabled = searchActive) {
            if (imeVisible) keyboard?.hide() else closeSearch()
        }
        VerticalStack(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .semantics { paneTitle = "添加到播放列表" }
                .testTag("add-to-playlist-sheet"),
            contentPadding = PaddingValues(top = contentTop, bottom = bottom),
            scrollIndicator = ScrollIndicatorSpec(startPadding = contentTop, endPadding = bottom),
        ) {
            item(key = "search") {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    ListSearchField(
                        query = query,
                        focused = searchFocused,
                        onQueryChange = { query = it },
                        onFocusChange = {
                            searchFocused = it
                            if (it) searching = true
                        },
                        onDismiss = ::closeSearch,
                        placeholder = "查找播放列表",
                    )
                    VGap()
                }
            }
            if (!searchActive) item(key = "create") {
                val shape = remember { ItemPosition.Single.roundedShape() }
                Row(
                    modifier = Modifier
                        .animateItem(tween(200), Springs.crisp(), tween(200))
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .background(colors.cardBackground, shape)
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                        }
                        .clickable(
                            enabled = !creating,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = DimIndication(shape = shape),
                        ) { creating = true }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .background(colors.scrimNormal, RoundedRectangle(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(32.dp)) {
                            val strokeWidth = 2.dp.toPx()
                            val color = colors.content.copy(alpha = 0.5f)
                            drawLine(
                                color,
                                Offset(size.width / 2, size.height * 0.15f),
                                Offset(size.width / 2, size.height * 0.85f),
                                strokeWidth,
                                StrokeCap.Round,
                            )
                            drawLine(
                                color,
                                Offset(size.width * 0.15f, size.height / 2),
                                Offset(size.width * 0.85f, size.height / 2),
                                strokeWidth,
                                StrokeCap.Round,
                            )
                        }
                    }
                    HGap()
                    if (creating) {
                        BasicTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            singleLine = true,
                            textStyle = MaterialTheme.type.body.copy(color = colors.content),
                            cursorBrush = SolidColor(colors.primary),
                            modifier = Modifier.weight(1f),
                            decorationBox = { field ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (newName.isEmpty()) {
                                        Text(
                                            text = "播放列表名称",
                                            style = MaterialTheme.type.body,
                                            color = colors.contentVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    field()
                                }
                            },
                        )
                        HGap()
                        Text(
                            text = "创建",
                            style = MaterialTheme.type.body,
                            color = colors.primary,
                            modifier = Modifier
                                .clickable(
                                    enabled = newName.isNotBlank() && addingPlaylistId == null && !submitted,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = DimIndication(),
                                ) {
                                    if (!submitted) {
                                        submitted = true
                                        val name = newName.trim()
                                        newName = ""
                                        creating = false
                                        dismiss()
                                        onCreate(name)
                                    }
                                }
                                .padding(8.dp),
                        )
                    } else {
                        Text(
                            "新建播放列表",
                            style = MaterialTheme.type.body,
                            color = colors.content,
                        )
                    }
                }
                VGap(24.dp)
            }
            when {
                playlistError != null && playlists.isEmpty() -> item(key = "error") {
                    LoadFailure(onRetry = onRetry, modifier = Modifier.padding(24.dp))
                }

                filtered.isEmpty() && query.isBlank() -> item(key = "empty") {
                    PlaylistSheetStatus("暂无播放列表")
                }

                else -> itemsIndexed(
                    filtered,
                    key = { _, playlist -> playlist.id }) { index, playlist ->
                    val shape = resolvePosition(filtered.size, index).roundedShape()
                    Row(
                        modifier = Modifier
                            .animateItem(tween(200), Springs.crisp(), tween(200))
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .background(
                                colors.cardBackground,
                                shape
                            )
                            .clickable(
                                enabled = addingPlaylistId == null && !submitted,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = DimIndication(shape = shape)
                            ) {
                                if (!submitted) {
                                    submitted = true
                                    dismiss()
                                    onAdd(playlist)
                                }
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = rememberCoverRequest(playlist.cover),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedRectangle(8.dp)),
                        )
                        HGap()
                        Column(Modifier.weight(1f)) {
                            Text(
                                playlist.name,
                                style = MaterialTheme.type.body,
                                color = colors.content,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${playlist.trackCount} 首歌曲",
                                style = MaterialTheme.type.footnote,
                                color = colors.contentVariant,
                            )
                        }
                    }
                    if (index < filtered.lastIndex) VGap(4.dp)
                }
            }
        }
        ModalTopBarShade(listState = listState)
        CircleIconButton(
            iconRes = R.drawable.xmark,
            label = "关闭",
            background = colors.scrimNormal,
            tint = colors.primary,
            onClick = dismiss,
            size = 48.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
        )
    }
}

@Composable
private fun PlaylistSheetStatus(text: String) {
    Text(
        text,
        color = MaterialTheme.colors.contentVariant,
        style = MaterialTheme.type.body,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 24.dp),
    )
}
