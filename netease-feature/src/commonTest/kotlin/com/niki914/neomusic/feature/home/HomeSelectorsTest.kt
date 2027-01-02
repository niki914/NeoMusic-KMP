package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeResource
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeSelectorsTest {

    private fun album(
        id: Long,
        title: String,
        artist: String? = null,
        artworkUrl: String? = null,
    ): HomeResource = testResource("album", id, title, subtitle = artist, imageUrl = artworkUrl)

    private fun block(code: String, title: String, resources: List<HomeResource>) = testBlock(
        code,
        title,
        listOf(HomeCreative("c1", resources = resources)),
    )

    private fun followedState(vararg resources: HomeResource): HomeState = HomeState(
        followedReleases = block("NEOMUSIC_FOLLOWED_RELEASES", "Followed releases", resources.toList()),
    )

    private fun candidateIds(state: HomeState): List<Long?> =
        HomeSelectors.heroReleaseCandidates(state).map { it.resource.numericId }

    @Test
    fun sameAlbumIdTwiceAcrossSourcesYieldsOneCandidate() {
        val state = HomeState(
            followedReleases = block(
                "NEOMUSIC_FOLLOWED_RELEASES",
                "Followed releases",
                listOf(album(101L, "petal - the complete live album", "Ariana Grande")),
            ),
            feed = HomeFeed(
                blocks = listOf(
                    block(
                        "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW",
                        "Subscribed artists",
                        listOf(album(101L, "petal - the complete live album", "Ariana Grande")),
                    ),
                ),
            ),
        )
        assertEquals(listOf(101L), candidateIds(state))
    }

    @Test
    fun differentIdsWithSameTitleAndArtistDeduplicateAndThirdFillsSecondSlot() {
        val state = followedState(
            album(101L, "petal - the complete live album", "Ariana Grande", "https://example.com/a.jpg"),
            album(102L, "petal - the complete live album", "Ariana Grande", "https://example.com/b.jpg"),
            album(103L, "Eternal Sunshine", "Ariana Grande", "https://example.com/c.jpg"),
        )
        assertEquals(listOf(101L, 103L), candidateIds(state))
    }

    @Test
    fun explicitAndCleanVariantsDeduplicate() {
        val state = followedState(
            album(101L, "Album (Explicit)", "Artist", "https://example.com/a.jpg"),
            album(102L, "Album (Clean)", "Artist", "https://example.com/b.jpg"),
        )
        assertEquals(listOf(101L), candidateIds(state))
    }

    @Test
    fun differentAlbumsBySameArtistYieldTwoCandidates() {
        val state = followedState(
            album(101L, "Album A", "Artist"),
            album(102L, "Album B", "Artist"),
        )
        val candidates = HomeSelectors.heroReleaseCandidates(state)
        assertEquals(listOf(101L, 102L), candidates.map { it.resource.numericId })
        assertEquals(listOf(true, true), candidates.map { it.isFollowedArtist })
    }

    @Test
    fun sameTitleByDifferentArtistsWithDifferentCoversYieldsTwoCandidates() {
        val state = followedState(
            album(101L, "Greatest Hits", "Artist A", "https://example.com/a.jpg"),
            album(102L, "Greatest Hits", "Artist B", "https://example.com/b.jpg"),
        )
        assertEquals(listOf(101L, 102L), candidateIds(state))
    }

    @Test
    fun sameTitleAndCoverDeduplicateEvenWhenSubtitleIsBlankOnOne() {
        val state = followedState(
            album(101L, "Album", null, "http://example.com/cover.jpg?param=100"),
            album(102L, "Album", "Ariana Grande", "https://example.com/cover.jpg?param=500"),
            album(103L, "Other Album", "Ariana Grande", "https://example.com/other.jpg"),
        )
        assertEquals(listOf(101L, 103L), candidateIds(state))
    }

    @Test
    fun followedCandidateWinsAndNewAlbumBlockFillsSecondSlotAfterSemanticDedup() {
        val state = HomeState(
            followedReleases = block(
                "NEOMUSIC_FOLLOWED_RELEASES",
                "Followed releases",
                listOf(album(101L, "petal - the complete live album", "Ariana Grande")),
            ),
            feed = HomeFeed(
                blocks = listOf(
                    block(
                        "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG_ALBUM",
                        "新碟上架",
                        listOf(
                            album(102L, "petal - the complete live album (Clean)", "Ariana Grande", "https://example.com/b.jpg"),
                            album(103L, "Other Album", "Other Artist", "https://example.com/c.jpg"),
                        ),
                    ),
                ),
            ),
        )
        val candidates = HomeSelectors.heroReleaseCandidates(state)
        assertEquals(listOf(101L, 103L), candidates.map { it.resource.numericId })
        assertEquals(listOf(true, false), candidates.map { it.isFollowedArtist })
    }

    @Test
    fun normalizeHeroReleaseKeyStripsEditionsAndNormalizesText() {
        assertEquals(
            "petal - the complete live album|ariana grande",
            HomeSelectors.normalizeHeroReleaseKey("  Petal   -  The Complete Live Album (Explicit) ", " Ariana   Grande "),
        )
        assertEquals(
            HomeSelectors.normalizeHeroReleaseKey("Album (Clean)", "Artist"),
            HomeSelectors.normalizeHeroReleaseKey("Album (Explicit)", "Artist"),
        )
        assertEquals("album|artist", HomeSelectors.normalizeHeroReleaseKey("Album（Deluxe Edition）", "Artist"))
        assertEquals("album|artist", HomeSelectors.normalizeHeroReleaseKey("Album［Clean］", "Artist"))
        assertEquals("album|artist", HomeSelectors.normalizeHeroReleaseKey("Album (Deluxe) [Explicit]", "Artist"))
        assertEquals(
            HomeSelectors.normalizeHeroReleaseKey("Album – Live", "Artist"),
            HomeSelectors.normalizeHeroReleaseKey("Album — Live", "Artist"),
        )
        assertEquals("album (live)|artist", HomeSelectors.normalizeHeroReleaseKey("Album (Live)", "Artist"))
        assertEquals("", HomeSelectors.normalizeHeroReleaseKey(" (Explicit) ", "Artist"))
        assertEquals("album|", HomeSelectors.normalizeHeroReleaseKey("Album", null))
    }
}
