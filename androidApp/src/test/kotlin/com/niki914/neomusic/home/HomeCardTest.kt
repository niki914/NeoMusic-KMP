package com.niki914.neomusic.home

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.playback.NowPlaying
import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.home.HomeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardTest {

    private fun albumResource(id: Long, title: String, artist: String = "歌手") = HomeResource(
        resourceType = "album",
        resourceId = id.toString(),
        uiElement = HomeElement(
            mainTitle = HomeTextTitle(title),
            subTitle = HomeTextTitle(artist),
            image = HomeImage("https://img/$id.jpg"),
        ),
    )

    private fun playlistResource(id: Long, title: String) = HomeResource(
        resourceType = "list",
        resourceId = id.toString(),
        uiElement = HomeElement(
            mainTitle = HomeTextTitle(title),
            subTitle = HomeTextTitle("官方歌单"),
            image = HomeImage("https://img/$id.jpg"),
        ),
    )

    private fun track(id: Long, title: String, artist: String, artworkUrl: String?) = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        artworkUrl = artworkUrl,
        durationSeconds = 180.0,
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
    fun duplicateAlbumEditionsWithDifferentIdsAppearOnce() {
        val state = HomeState(
            restored = true,
            followedReleases = HomeBlock(
                blockCode = "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW",
                creatives = listOf(
                    HomeCreative(
                        resources = listOf(
                            albumResource(101L, "petal - the complete live album"),
                            albumResource(102L, "petal - the complete live album"),
                            albumResource(103L, "other"),
                        ),
                    ),
                ),
            ),
        )

        val albumKeys = collectionKeys(state.fallbackHeroCards())
            .filter { it.first == CollectionKind.ALBUM }

        assertEquals(
            listOf(CollectionKind.ALBUM to 101L, CollectionKind.ALBUM to 103L),
            albumKeys,
        )
    }

    @Test
    fun distinctByKindAndIdDropsDuplicateCollectionsOnly() {
        fun card(kind: CollectionKind, id: Long, title: String = "title-$kind-$id") = HomeCard(
            key = "entry:$kind:$id",
            visual = HeroVisual.FeaturedCover(
                covers = emptyList(),
                eyebrow = "",
                title = title,
                subtitle = "",
            ),
            action = HomeCardAction.Collection(kind, id, title),
        )

        val distinct = listOf(
            card(CollectionKind.ALBUM, 42L),
            card(CollectionKind.ALBUM, 42L),
            card(CollectionKind.PLAYLIST, 42L, title = "精选歌单"),
            card(CollectionKind.PLAYLIST, 43L, title = "精选歌单"),
            card(CollectionKind.ALBUM, 43L),
        ).distinctByKindAndId()

        assertEquals(
            listOf(
                CollectionKind.ALBUM to 42L,
                CollectionKind.PLAYLIST to 42L,
                CollectionKind.PLAYLIST to 43L,
                CollectionKind.ALBUM to 43L,
            ),
            collectionKeys(distinct),
        )
    }

    @Test
    fun distinctByKindAndIdDropsSemanticDuplicateAlbums() {
        fun album(id: Long, title: String) = HomeCard(
            key = "entry:album:$id",
            visual = HeroVisual.FeaturedCover(
                covers = emptyList(),
                eyebrow = "最新发行",
                title = title,
                subtitle = "歌手",
            ),
            action = HomeCardAction.Collection(CollectionKind.ALBUM, id, title),
        )

        val distinct = listOf(
            album(101L, "petal (Explicit)"),
            album(102L, "Petal"),
            album(103L, "other"),
        ).distinctByKindAndId()

        assertEquals(
            listOf(CollectionKind.ALBUM to 101L, CollectionKind.ALBUM to 103L),
            collectionKeys(distinct),
        )
    }

    @Test
    fun fallbackHeroDeckOrderMatchesIos() {
        val seed = track(301L, "种子歌", "种子歌手", "https://img/seed.jpg")
        val state = HomeState(
            restored = true,
            daily = DailySnapshot(
                date = "2026-01-01",
                tracks = listOf(track(1L, "Song1", "Artist1", "https://img/1.jpg")),
            ),
            followedReleases = HomeBlock(
                blockCode = "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW",
                creatives = listOf(
                    HomeCreative(
                        resources = listOf(
                            albumResource(201L, "专辑一", "歌手甲"),
                            albumResource(202L, "专辑二", "歌手乙"),
                        ),
                    ),
                ),
            ),
            feed = HomeFeed(
                blocks = listOf(
                    HomeBlock(
                        blockCode = "HOMEPAGE_BLOCK_VIP_RCMD",
                        uiElement = HomeElement(subTitle = HomeTextTitle("为你推荐歌曲")),
                        creatives = listOf(
                            HomeCreative(
                                resources = listOf(
                                    HomeResource(
                                        resourceType = "song",
                                        resourceId = seed.id.toString(),
                                        uiElement = HomeElement(
                                            mainTitle = HomeTextTitle(seed.title),
                                            subTitle = HomeTextTitle(seed.artist),
                                            image = HomeImage(seed.artworkUrl),
                                        ),
                                        track = seed,
                                    )
                                )
                            )
                        ),
                    )
                ),
                heroCards = emptyList(),
            ),
            charts = HomeBlock(
                blockCode = "HOMEPAGE_BLOCK_TOPLIST",
                creatives = listOf(
                    HomeCreative(resources = listOf(playlistResource(999L, "热歌榜")))
                ),
            ),
            cachedDetails = mapOf(
                999L to PlaylistDetail(
                    playlist = Playlist(
                        id = 999L,
                        title = "热歌榜",
                        creator = "官方歌单",
                        creatorId = 0L,
                        trackCount = 2,
                        isFavorites = false,
                    ),
                    tracks = listOf(
                        track(901L, "Hot1", "歌手丙", "https://img/901.jpg"),
                        track(902L, "Hot2", "歌手丁", "https://img/902.jpg"),
                    ),
                )
            ),
        )

        val cards = state.fallbackHeroCards()

        assertEquals(
            listOf(
                HeroVisual.Ribbon::class,
                HeroVisual.FeaturedCover::class,
                HeroVisual.HeartMode::class,
                HeroVisual.FeaturedCover::class,
                HeroVisual.PrivateRoaming::class,
                HeroVisual.FeaturedCover::class,
                HeroVisual.FeaturedCover::class,
            ),
            cards.map { it.visual::class },
        )
        val daily = cards[0].visual as HeroVisual.Ribbon
        assertEquals("https://img/1.jpg", daily.artworkUrl)
        assertEquals(listOf("Artist1"), daily.artistNames)

        val firstRelease = cards[1].visual as HeroVisual.FeaturedCover
        assertEquals("最新发行", firstRelease.eyebrow)
        assertEquals("专辑一", firstRelease.title)
        assertEquals("歌手甲", firstRelease.subtitle)
        assertEquals(
            HomeCardAction.Collection(CollectionKind.ALBUM, 201L, "专辑一"),
            cards[1].action,
        )

        val similar = cards[3].visual as HeroVisual.FeaturedCover
        assertEquals("从「种子歌」听起", similar.eyebrow)
        assertEquals("相似歌曲推荐", similar.title)
        assertEquals("种子歌手 与相似曲风", similar.subtitle)
        assertEquals(listOf("https://img/seed.jpg"), similar.covers)
        assertEquals(
            HomeCardAction.QuickAction("similarSong:similar:301:301", "相似歌曲推荐"),
            cards[3].action,
        )

        assertEquals("专辑二", (cards[5].visual as HeroVisual.FeaturedCover).title)

        val hot = cards[6].visual as HeroVisual.FeaturedCover
        assertEquals("榜单精选", hot.eyebrow)
        assertEquals("热歌", hot.title)
        assertEquals("歌手丙、歌手丁", hot.subtitle)
        assertEquals(listOf("https://img/901.jpg"), hot.covers)
        assertEquals(
            HomeCardAction.Collection(CollectionKind.PLAYLIST, 999L, "热歌"),
            cards[6].action,
        )
    }

    @Test
    fun dailyRibbonAlwaysFirstEvenWhenTracksEmpty() {
        val cards = HomeState(restored = true).fallbackHeroCards()

        assertEquals(
            listOf(
                HeroVisual.Ribbon::class,
                HeroVisual.HeartMode::class,
                HeroVisual.PrivateRoaming::class,
            ),
            cards.map { it.visual::class },
        )
        val daily = cards[0].visual as HeroVisual.Ribbon
        assertTrue(daily.artistNames.isEmpty())
        assertTrue(daily.artworkUrl == null)
    }

    @Test
    fun formatArtistCreditsJoinsAndOverflowsWith以及其它() {
        assertEquals("A、B、C", formatArtistCredits(listOf("A", "B", "C")))
        assertEquals("", formatArtistCredits(listOf(" ", "")))
        assertEquals(
            "A以及其它",
            formatArtistCredits(listOf("A", "B", "C", "D")) { it.length <= 5 },
        )
        assertEquals(
            "A以及其它",
            formatArtistCredits(listOf("A", "B"), prefix = "摇滚 · ") { it.length <= 6 },
        )
    }

    @Test
    fun currentSongTakesPriorityForSimilarSongHeroSeed() {
        val playing = NowPlaying(
            id = 888L,
            title = "West Coast",
            artist = "Lana Del Rey",
            cover = "https://img/west-coast.jpg",
        )
        val cards = HomeState(restored = true).fallbackHeroCards(currentSong = playing)
        val similar = cards.firstOrNull { it.key == "hero-fallback:similar:888" }
        val visual = similar?.visual as? HeroVisual.FeaturedCover
        assertEquals("从「West Coast」听起", visual?.eyebrow)
        assertEquals("相似歌曲推荐", visual?.title)
        assertEquals("Lana Del Rey 与相似曲风", visual?.subtitle)
        assertEquals(listOf("https://img/west-coast.jpg"), visual?.covers)
    }
}
