package com.niki914.neomusic.home

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.feature.home.HomeState
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCardTest {

    private fun albumResource(id: Long, title: String) = HomeResource(
        resourceType = "album",
        resourceId = id.toString(),
        uiElement = HomeElement(
            mainTitle = HomeTextTitle(title),
            subTitle = HomeTextTitle("歌手"),
            image = HomeImage("https://img/$id.jpg"),
        ),
    )

    private fun collectionKeys(cards: List<HomeCard>): List<Pair<CollectionKind, Long>> =
        cards.mapNotNull { card ->
            (card.action as? HomeCardAction.Collection)?.let { it.kind to it.id }
        }

    @Test
    fun fallbackHeroCardsNeverEmitDuplicateReleaseAlbums() {
        val petal = albumResource(42L, "petal")
        val state = HomeState(
            restored = true,
            followedReleases = HomeBlock(
                blockCode = "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW",
                creatives = listOf(
                    HomeCreative(
                        resources = listOf(
                            petal,
                            petal.copy(),
                            albumResource(43L, "other"),
                        ),
                    ),
                ),
            ),
        )

        val keys = collectionKeys(state.fallbackHeroCards())

        assertEquals(keys.distinct(), keys)
        assertEquals(1, keys.count { it == (CollectionKind.ALBUM to 42L) })
    }

    @Test
    fun distinctByKindAndIdDropsDuplicateCollectionsOnly() {
        fun card(kind: CollectionKind, id: Long) = entryCard(
            title = "title-$kind-$id",
            kind = kind,
            id = id,
            detail = Section.Ready(EntryDetail()),
        )

        val distinct = listOf(
            card(CollectionKind.ALBUM, 42L),
            card(CollectionKind.ALBUM, 42L),
            card(CollectionKind.PLAYLIST, 42L),
            card(CollectionKind.ALBUM, 43L),
        ).distinctByKindAndId()

        assertEquals(
            listOf(
                CollectionKind.ALBUM to 42L,
                CollectionKind.PLAYLIST to 42L,
                CollectionKind.ALBUM to 43L,
            ),
            collectionKeys(distinct),
        )
    }
}
