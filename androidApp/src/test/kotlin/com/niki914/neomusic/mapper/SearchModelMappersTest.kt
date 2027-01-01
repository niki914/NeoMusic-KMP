package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.appendResults
import com.niki914.neomusic.data.model.SearchCandidate
import com.niki914.neomusic.data.model.SearchResultKind
import com.niki914.neomusic.domain.model.SearchGroup
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchResource
import com.niki914.neomusic.domain.model.SearchSuggestions
import com.niki914.neomusic.domain.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchModelMappersTest {

    private fun track(id: Long, title: String = "Song$id") = Track(
        id = id,
        title = title,
        artist = "周杰伦",
        album = "Album",
        artworkUrl = "https://img/$id.jpg",
        durationSeconds = 180.0,
    )

    private fun resource(
        kind: SearchKind,
        id: Long,
        title: String,
        subtitle: String = "",
        artworkUrl: String? = null,
        track: Track? = null,
    ) = SearchResource(
        kind = kind,
        resourceId = id,
        title = title,
        subtitle = subtitle,
        artworkUrl = artworkUrl,
        track = track,
    )

    @Test
    fun kindMappingsAreBidirectional() {
        for (kind in SearchResultKind.entries) {
            assertEquals(kind, kind.toDomainSearchKind().toUiSearchResultKind())
        }
        for (kind in SearchKind.entries) {
            assertEquals(kind, kind.toUiSearchResultKind().toDomainSearchKind())
        }
        assertEquals(SearchKind.COMBINED, SearchResultKind.BEST.toDomainSearchKind())
        assertEquals(SearchKind.SONG, SearchResultKind.SONGS.toDomainSearchKind())
        assertEquals(SearchResultKind.PLAYLISTS, SearchKind.PLAYLIST.toUiSearchResultKind())
    }

    @Test
    fun suggestionsMapKeywordsSongsAndCollectionsInResourceOrder() {
        val suggestions = SearchSuggestions(
            keywords = listOf("周杰伦"),
            resources = listOf(
                resource(SearchKind.ARTIST, 1L, "周杰伦", subtitle = "歌手", artworkUrl = "https://img/a.jpg"),
                resource(SearchKind.SONG, 2L, "晴天", subtitle = "周杰伦", track = track(2L, "晴天")),
                resource(SearchKind.ALBUM, 3L, "叶惠美", subtitle = "周杰伦", artworkUrl = "https://img/al.jpg"),
                resource(SearchKind.PLAYLIST, 4L, "杰伦精选", subtitle = "NeoMusic", artworkUrl = "https://img/p.jpg"),
                resource(SearchKind.SONG, 2L, "晴天", subtitle = "周杰伦", track = track(2L, "晴天")),
            ),
        )

        val candidates = suggestions.toCirroSearchCandidates()

        assertEquals(listOf("周杰伦"), candidates.keywords)
        assertEquals(listOf(2L), candidates.songs.map { it.id })
        assertEquals("晴天", candidates.songs.single().name)
        assertEquals(
            listOf(CollectionKind.ARTIST, CollectionKind.ALBUM, CollectionKind.PLAYLIST),
            candidates.collections.map { it.kind },
        )
        assertEquals("歌手", candidates.collections[0].author)
        assertEquals(
            listOf("ARTIST:1", "song:2", "ALBUM:3", "PLAYLIST:4"),
            candidates.orderedItems().map { it.key },
        )
        assertFalse(candidates.isEmpty)
    }

    @Test
    fun songResourceWithoutTrackStillMapsToSong() {
        val suggestions = SearchSuggestions(
            keywords = emptyList(),
            resources = listOf(
                resource(SearchKind.SONG, 9L, "无名", subtitle = "某歌手", artworkUrl = "https://img/9.jpg"),
            ),
        )

        val candidates = suggestions.toCirroSearchCandidates()

        val song = candidates.songs.single()
        assertEquals(9L, song.id)
        assertEquals("无名", song.name)
        assertEquals(listOf("某歌手"), song.artists)
        assertEquals("https://img/9.jpg", song.cover)
        assertTrue(candidates.orderedItems().single() is SearchCandidate.Track)
    }

    @Test
    fun searchPageMapsGroupsAndHasMore() {
        val page = SearchPage(
            groups = listOf(
                SearchGroup(
                    kind = SearchKind.SONG,
                    items = listOf(resource(SearchKind.SONG, 2L, "晴天", track = track(2L, "晴天"))),
                    hasMore = false,
                ),
                SearchGroup(
                    kind = SearchKind.ALBUM,
                    items = listOf(resource(SearchKind.ALBUM, 3L, "叶惠美", subtitle = "周杰伦")),
                    hasMore = true,
                ),
            ),
            nextOffset = 20,
            hasMore = true,
        )

        val result = page.toCirroSearchResultsPage()

        assertTrue(result.hasMore)
        assertEquals(listOf(2L), result.candidates.songs.map { it.id })
        assertEquals(listOf(3L), result.candidates.collections.map { it.id })
        assertEquals(CollectionKind.ALBUM, result.candidates.collections.single().kind)

        val exhausted = page.copy(hasMore = false).toCirroSearchResultsPage()
        assertFalse(exhausted.hasMore)
    }

    @Test
    fun artistWithYirenSubtitleMapsToEmptyAuthor() {
        val suggestions = SearchSuggestions(
            keywords = emptyList(),
            resources = listOf(
                resource(SearchKind.ARTIST, 1L, "周杰伦", subtitle = "艺人", artworkUrl = "https://img/a.jpg"),
            ),
        )

        val candidates = suggestions.toCirroSearchCandidates()

        assertEquals("", candidates.collections.single().author)
    }

    @Test
    fun appendResultsDeduplicatesSongsAndCollections() {
        val first = SearchSuggestions(
            keywords = emptyList(),
            resources = listOf(
                resource(SearchKind.SONG, 2L, "晴天", track = track(2L, "晴天")),
                resource(SearchKind.ALBUM, 3L, "叶惠美"),
            ),
        ).toCirroSearchCandidates()
        val next = SearchSuggestions(
            keywords = emptyList(),
            resources = listOf(
                resource(SearchKind.SONG, 2L, "晴天", track = track(2L, "晴天")),
                resource(SearchKind.SONG, 5L, "稻香", track = track(5L, "稻香")),
                resource(SearchKind.ALBUM, 3L, "叶惠美"),
                resource(SearchKind.ARTIST, 1L, "周杰伦"),
            ),
        ).toCirroSearchCandidates()

        val merged = first.appendResults(next)

        assertEquals(listOf(2L, 5L), merged.songs.map { it.id })
        assertEquals(
            listOf(CollectionKind.ALBUM to 3L, CollectionKind.ARTIST to 1L),
            merged.collections.map { it.kind to it.id },
        )
    }
}
