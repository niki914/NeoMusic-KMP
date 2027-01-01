package com.niki914.neomusic.home

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.home.HeroReleaseCandidate
import com.niki914.neomusic.feature.home.HomeSelectors
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.feature.home.heroFeaturedPlaylists
import com.niki914.neomusic.feature.home.heroReleaseCandidates
import com.niki914.neomusic.feature.home.hotChart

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

internal fun coverCandidates(tracks: List<Track>, fallback: String?): List<String> =
    (tracks.take(5).mapNotNull { it.artworkUrl } + listOfNotNull(fallback))
        .filter { it.isNotEmpty() }
        .distinct()

internal fun HomeState.fallbackHeroCards(): List<HomeCard> {
    val cards = mutableListOf<HomeCard>()
    daily?.tracks?.takeIf { it.isNotEmpty() }?.let { tracks ->
        cards += quickActionCard(
            key = "hero-fallback:daily",
            actionKey = "quick:" + HomeQuickAction.DAILY_SONGS.name,
            title = "每日推荐",
            eyebrow = "",
            subtitle = HomeSelectors.uniqueArtistNames(tracks).joinToString("、"),
            covers = coverCandidates(tracks, null),
        )
    }
    val usedPlaylistIds = mutableSetOf<Long>()
    fun addPlaylist(resource: HomeResource) {
        val id = resource.numericId?.takeIf { it > 0L } ?: return
        if (resource.title.isBlank() || !usedPlaylistIds.add(id)) return
        val tracks = cachedDetails[id]?.tracks.orEmpty()
        cards += entryCard(
            title = resource.title,
            kind = CollectionKind.PLAYLIST,
            id = id,
            detail = Section.Ready(
                EntryDetail(
                    covers = coverCandidates(tracks, resource.artworkUrl),
                    artists = HomeSelectors.uniqueArtistNames(tracks)
                        .ifEmpty {
                            listOfNotNull(
                                resource.uiElement?.subTitle?.title?.takeIf { it.isNotBlank() },
                            )
                        },
                )
            ),
        )
    }
    val usedAlbumIds = mutableSetOf<Long>()
    fun addRelease(candidate: HeroReleaseCandidate): Boolean {
        val resource = candidate.resource
        val id = resource.numericId?.takeIf { it > 0L } ?: return false
        if (resource.title.isBlank() || !usedAlbumIds.add(id)) return false
        cards += entryCard(
            title = resource.title,
            kind = CollectionKind.ALBUM,
            id = id,
            detail = Section.Ready(
                EntryDetail(
                    covers = listOfNotNull(resource.artworkUrl?.takeIf { it.isNotEmpty() }),
                    artists = listOfNotNull(
                        resource.uiElement?.subTitle?.title?.takeIf { it.isNotBlank() },
                    ),
                )
            ),
        )
        return true
    }
    val releases = heroReleaseCandidates
    val featured = heroFeaturedPlaylists
    if (releases.getOrNull(0)?.let(::addRelease) != true) {
        featured.firstOrNull()?.let(::addPlaylist)
    }
    if (releases.getOrNull(1)?.let(::addRelease) != true) {
        featured.firstOrNull { it.numericId !in usedPlaylistIds }?.let(::addPlaylist)
    }
    hotChart?.let(::addPlaylist)
    return cards
}

internal fun List<HomeCard>.distinctByKindAndId(): List<HomeCard> {
    val seenCollections = mutableSetOf<Pair<CollectionKind, Long>>()
    val seenKeys = mutableSetOf<String>()
    return filter { card ->
        val action = card.action
        if (action is HomeCardAction.Collection) {
            seenCollections.add(action.kind to action.id)
        } else {
            seenKeys.add(card.key)
        }
    }
}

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

