package com.niki914.neomusic.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.home.OpenDisplayPage
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.home.StylePicks
import com.niki914.neomusic.home.StyleShelf
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.ui.LoadFailure
import com.niki914.neomusic.ui.ShelfSection
import com.niki914.neomusic.ui.StatusText
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.theme.MaterialTheme

internal enum class ContentState { Loading, Ready, Failed }

internal data class DisplayPageLink(val key: String, val title: String)

internal sealed interface PageBlockContent {
    data class Text(val text: String, val maxLines: Int = 3) : PageBlockContent {
        init {
            require(maxLines > 0) { "简介最大行数必须为正数" }
        }
    }

    data class Songs(
        val columns: List<List<Song>>,
        val source: QueueSource,
        val resolveSongDetails: Boolean = false,
    ) : PageBlockContent

    data class Collections(
        val items: List<CollectionInfo>,
        val showSubtitle: Boolean = true,
    ) : PageBlockContent

    data class Group(val blocks: List<ContentBlock>, val spacingDp: Int = 0) : PageBlockContent {
        init {
            require(blocks.all { it.key.isNotBlank() } && blocks.map { it.key }.distinct().size == blocks.size) {
                "组合内的模块 key 必须非空且唯一"
            }
        }
    }
}

internal data class ContentBlock(
    val key: String,
    val content: PageBlockContent,
    val title: String = "",
    val destination: DisplayPageLink? = null,
    val requestKey: String? = null,
    val state: ContentState = ContentState.Ready,
    val error: String = "",
)

@Composable
internal fun ContentBlockView(
    block: ContentBlock,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    currentSongId: Long?,
    onRetry: (ContentBlock) -> Unit,
    onOpenDisplayPage: OpenDisplayPage,
    onOpenCard: OpenCollectionFromCaller,
    onOpenCollection: OpenCollection,
    onPlay: (List<Song>, Int, QueueSource, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    palette: CoverPalette? = null,
) {
    if (block.state == ContentState.Loading) return
    val colors = MaterialTheme.colors
    val body: @Composable () -> Unit = {
        if (block.state == ContentState.Failed) {
            LoadFailure({ onRetry(block) }, Modifier.padding(horizontal = 24.dp))
        } else when (val content = block.content) {
            is PageBlockContent.Text -> if (content.text.isNotBlank()) CollectionDescription(
                text = content.text,
                html = null,
                background = rememberColorProducer(colors.pageBackground),
                content = colors.content,
                contentVariant = rememberColorProducer(colors.contentVariant),
                modifier = Modifier.padding(horizontal = 24.dp),
                maxLines = content.maxLines,
            )
            is PageBlockContent.Songs -> if (content.columns.isEmpty()) StatusText("暂无歌曲") else StyleShelf(
                picks = remember(block.title, content) { Section.Ready(StylePicks(block.title, content.columns)) },
                onPlay = { songs, index -> onPlay(songs, index, content.source, content.resolveSongDetails) },
                onRetry = { onRetry(block) },
                connection = connection,
                analysisStore = analysisStore,
                currentSongId = currentSongId,
            )
            is PageBlockContent.Collections -> if (content.items.isEmpty()) StatusText("暂无内容") else CollectionWorksRow(
                title = block.title,
                items = content.items,
                content = colors.content,
                contentVariant = colors.contentVariant,
                onOpen = {},
                onOpenFromCaller = onOpenCard::openWork,
                showSubtitle = content.showSubtitle,
                palette = palette,
            )
            is PageBlockContent.Group -> Column(verticalArrangement = Arrangement.spacedBy(content.spacingDp.dp)) {
                content.blocks.forEach { child ->
                    key(child.key) {
                        ContentBlockView(
                            child, connection, analysisStore, currentSongId, onRetry,
                            onOpenDisplayPage, onOpenCard, onOpenCollection, onPlay,
                            visible = visible, palette = palette,
                        )
                    }
                }
            }
        }
    }
    if (block.title.isBlank()) {
        Column(modifier) { body() }
    } else {
        ShelfSection(
            title = block.title,
            modifier = modifier,
            onOpen = block.destination?.let { target -> { onOpenDisplayPage(target.key, target.title) } },
            content = body,
        )
    }
}
