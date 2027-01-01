package com.niki914.neomusic.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.MemoryPeriod
import com.niki914.neomusic.data.model.MemoryPlaylist
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.ui.ShelfSection

data class HomeSectionHeader(
    val title: String,
    val destination: HomePageDestination? = null,
)

sealed interface HomeShelfItem {
    val header: HomeSectionHeader
    val code: String
}

data class CoverShelf(
    override val header: HomeSectionHeader,
    val content: Section<List<ShelfCard>>,
    val kind: CollectionKind,
    val showSubtitle: Boolean,
    val revealNewItems: Boolean = false,
    override val code: String = "",
) : HomeShelfItem

data class SongShelf(
    override val header: HomeSectionHeader,
    val content: Section<StylePicks>,
    override val code: String = "",
) : HomeShelfItem

data class MemoryShelf(
    val header: HomeSectionHeader,
    val content: Section<List<MemoryHomeCard>>,
)

sealed interface MemoryCardImage {
    val covers: List<String>

    data class FluidGradient(override val covers: List<String>) : MemoryCardImage
}

data class MemoryHomeCard(
    val key: String,
    val image: MemoryCardImage,
    val period: MemoryPeriod,
    val artists: List<String>,
    val action: HomeCardAction.Collection,
)

internal fun MemoryPlaylist.toHomeCard(): MemoryHomeCard? {
    val period = period ?: return null
    return MemoryHomeCard(
        key = "memory:$id",
        image = MemoryCardImage.FluidGradient(listOf(cover)),
        period = period,
        artists = subtitle.split('、').filter { it.isNotBlank() },
        action = HomeCardAction.Collection(CollectionKind.PLAYLIST, id, title),
    )
}

@Composable
internal fun HomeCoverSection(
    section: CoverShelf,
    onRetry: () -> Unit,
    onOpen: OpenCollectionFromCaller,
    onOpenTitle: OpenCollection,
    modifier: Modifier = Modifier,
    onOpenDisplayPage: OpenDisplayPage = { _, _ -> },
) {
    ShelfSection(section.header.title, modifier, onOpen = section.header.onOpen(onOpenTitle, onOpenDisplayPage)) {
        PlaylistShelf(section, onRetry, onOpen)
    }
}

@Composable
internal fun HomeSongSection(
    section: SongShelf,
    onPlay: (List<Song>, Int) -> Unit,
    onRetry: () -> Unit,
    onOpenTitle: OpenCollection,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    currentSongId: Long?,
    modifier: Modifier = Modifier,
    onOpenDisplayPage: OpenDisplayPage = { _, _ -> },
) {
    ShelfSection(section.header.title, modifier, onOpen = section.header.onOpen(onOpenTitle, onOpenDisplayPage)) {
        StyleShelf(section.content, onPlay, onRetry, connection, analysisStore, currentSongId)
    }
}

@Composable
internal fun HomeMemorySection(
    section: MemoryShelf,
    onRetry: () -> Unit,
    onOpen: OpenCollectionFromCaller,
    onOpenFluid: OpenCollectionFromCaller,
    onOpenTitle: OpenCollection,
    palette: CoverPalette,
    modifier: Modifier = Modifier,
    onOpenDisplayPage: OpenDisplayPage = { _, _ -> },
) {
    ShelfSection(section.header.title, modifier, onOpen = section.header.onOpen(onOpenTitle, onOpenDisplayPage)) {
        MemoryPlaylistShelf(section.content, onRetry, onOpen, onOpenFluid, palette)
    }
}

internal fun HomeSectionHeader.onOpen(
    onOpen: OpenCollection,
    onOpenDisplayPage: OpenDisplayPage = { _, _ -> },
): (() -> Unit)? = when (val target = destination) {
    is HomeCardAction.Collection -> { { onOpen(target.kind, target.id, target.title, "", "") } }
    is HomeCardAction.DisplayPage -> { { onOpenDisplayPage(target.key, target.title) } }
    null -> null
}
