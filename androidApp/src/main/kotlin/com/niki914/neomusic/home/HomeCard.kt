package com.niki914.neomusic.home

import com.niki914.neomusic.data.model.CollectionKind

data class HomeCard(
    val key: String,
    val image: HomeCardImage,
    val title: HomeCardTitle,
    val action: HomeCardAction,
    val failed: Boolean = false,
) {
    val covers: List<String> get() = image.covers
}

sealed interface HomeCardImage {
    val covers: List<String>

    data class Crop(override val covers: List<String>) : HomeCardImage, MemoryCardImage

    data class SquareBlur(override val covers: List<String>) : HomeCardImage, MemoryCardImage

    data class ThreeCircles(
        val main: String,
        val second: String,
        val third: String,
    ) : HomeCardImage {
        override val covers: List<String> get() = listOf(main, second, third).filter { it.isNotEmpty() }
    }
}

sealed interface HomeCardTitle {
    data class Artists(val subtitle: String, val artists: List<String>) : HomeCardTitle

    data class Headline(
        val title: String,
        val overline: String? = null,
        val subtitle: String? = null,
    ) : HomeCardTitle
}

sealed interface HomePageDestination

sealed interface HomeCardAction {
    data class Collection(val kind: CollectionKind, val id: Long, val title: String) : HomeCardAction, HomePageDestination

    data class DisplayPage(val key: String, val title: String) : HomeCardAction, HomePageDestination

    data class QuickAction(val actionKey: String, val title: String) : HomeCardAction
}

internal fun entryCard(
    title: String,
    kind: CollectionKind,
    id: Long,
    detail: Section<EntryDetail>,
): HomeCard = HomeCard(
    key = "entry:$kind:$id",
    image = HomeCardImage.SquareBlur(detail.dataOrNull?.covers.orEmpty()),
    title = HomeCardTitle.Artists(title, detail.dataOrNull?.artists.orEmpty()),
    action = HomeCardAction.Collection(kind, id, title),
    failed = detail is Section.Failed,
)

internal fun quickActionCard(
    key: String,
    actionKey: String,
    title: String,
    eyebrow: String,
    subtitle: String,
    covers: List<String>,
): HomeCard = HomeCard(
    key = key,
    image = if (covers.size >= 3) {
        HomeCardImage.ThreeCircles(
            main = covers[0],
            second = covers[1],
            third = covers[2],
        )
    } else {
        HomeCardImage.SquareBlur(covers)
    },
    title = HomeCardTitle.Headline(
        title = title,
        overline = eyebrow.takeIf { it.isNotBlank() },
        subtitle = subtitle.takeIf { it.isNotBlank() },
    ),
    action = HomeCardAction.QuickAction(actionKey, title),
)

