package com.niki914.neomusic.search

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.SearchResultKind
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.domain.model.SearchGroup
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchResource
import com.niki914.neomusic.domain.model.SearchSuggestions
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.search.SearchIntent
import com.niki914.neomusic.feature.search.SearchRequest
import com.niki914.neomusic.feature.search.SearchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private class Harness {
        val state = MutableStateFlow(SearchState())
        val dispatched = mutableListOf<SearchIntent>()
        val played = mutableListOf<Triple<List<Song>, Int, QueueSource>>()

        fun viewModel(scope: CoroutineScope) = SearchViewModel(
            searchState = state,
            dispatchSearch = { dispatched += it },
            playSongs = { songs, index, source -> played += Triple(songs, index, source) },
            scope = scope,
        )
    }

    private fun track(id: Long, title: String) = Track(
        id = id,
        title = title,
        artist = "Artist",
        album = "Album",
        durationSeconds = 180.0,
    )

    @Test
    fun onQueryChangeDispatchesSuggest() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        viewModel.onQueryChange("周杰伦")
        assertEquals(listOf(SearchIntent.Suggest("周杰伦")), harness.dispatched)
    }

    @Test
    fun submitRecordsHistoryAndSearchesWithMappedKind() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        viewModel.submit("周杰伦", SearchResultKind.SONGS)
        assertEquals(
            listOf(
                SearchIntent.RecordHistory("周杰伦"),
                SearchIntent.Search("周杰伦", SearchKind.SONG, false),
            ),
            harness.dispatched,
        )
    }

    @Test
    fun submitForcePropagatesToSearchIntent() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        viewModel.submit("周杰伦", SearchResultKind.BEST, force = true)
        assertEquals(SearchIntent.Search("周杰伦", SearchKind.COMBINED, true), harness.dispatched.last())
    }

    @Test
    fun selectCategorySearchesCurrentQueryWithNewKind() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        harness.state.value = SearchState(
            request = SearchRequest("周杰伦", SearchKind.COMBINED),
        )
        assertEquals("周杰伦", viewModel.uiState.value.query)
        viewModel.selectCategory(SearchResultKind.ALBUMS)
        assertEquals(
            listOf(SearchIntent.Search("周杰伦", SearchKind.ALBUM, false)),
            harness.dispatched,
        )
    }

    @Test
    fun loadMoreCancelAndHistoryActionsDispatch() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        viewModel.loadMore()
        viewModel.cancelQuery()
        viewModel.loadHistory()
        viewModel.removeHistory("旧词")
        viewModel.clearHistory()
        assertEquals(
            listOf(
                SearchIntent.LoadMore,
                SearchIntent.CancelQuery,
                SearchIntent.LoadHistory,
                SearchIntent.RemoveHistory("旧词"),
                SearchIntent.RemoveHistory(null),
            ),
            harness.dispatched,
        )
    }

    @Test
    fun playSongForwardsQueueSource() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val song = Song(id = 1L, name = "稻香")
        viewModel.playSong(listOf(song), 0, "搜索：稻香")
        assertEquals(1, harness.played.size)
        val (songs, index, source) = harness.played.single()
        assertEquals(listOf(song), songs)
        assertEquals(0, index)
        assertEquals(CollectionKind.PLAYLIST, source.kind)
        assertEquals("搜索：稻香", source.title)
    }

    @Test
    fun errorAndEmptyProjectionFromInitialState() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val initial = viewModel.uiState.value
        assertEquals("", initial.query)
        assertEquals(SearchResultKind.BEST, initial.selectedCategory)
        assertTrue(initial.history.isEmpty())
        assertTrue(initial.suggestions.isEmpty)
        assertTrue(initial.results.isEmpty)
        assertFalse(initial.isLoading)
        assertFalse(initial.hasMore)
        assertNull(initial.error)

        harness.state.value = SearchState(
            error = "搜索失败",
            moreError = "加载更多失败",
            suggestionError = "建议加载失败",
            isLoading = true,
            isLoadingMore = true,
            history = listOf("周杰伦", "林俊杰"),
        )
        val projected = viewModel.uiState.value
        assertEquals("搜索失败", projected.error)
        assertEquals("加载更多失败", projected.moreError)
        assertEquals("建议加载失败", projected.suggestionError)
        assertTrue(projected.isLoading)
        assertTrue(projected.isLoadingMore)
        assertEquals(listOf("周杰伦", "林俊杰"), projected.history)
    }

    @Test
    fun suggestionsAndResultsProjectionFromDomainState() = runTest {
        val harness = Harness()
        val viewModel = harness.viewModel(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val songTrack = track(42L, "稻香")
        harness.state.value = SearchState(
            request = SearchRequest("稻香", SearchKind.SONG),
            suggestions = SearchSuggestions(
                keywords = listOf("稻香"),
                resources = listOf(
                    SearchResource(SearchKind.SONG, 42L, "稻香", "周杰伦", track = songTrack),
                ),
            ),
            page = SearchPage(
                groups = listOf(
                    SearchGroup(
                        kind = SearchKind.SONG,
                        items = listOf(
                            SearchResource(SearchKind.SONG, 42L, "稻香", "周杰伦", track = songTrack),
                        ),
                        hasMore = true,
                    ),
                ),
                nextOffset = 20,
                hasMore = true,
            ),
        )
        val projected = viewModel.uiState.value
        assertEquals(SearchResultKind.SONGS, projected.selectedCategory)
        assertEquals(listOf("稻香"), projected.suggestions.keywords)
        assertEquals(listOf(42L), projected.suggestions.songs.map { it.id })
        assertEquals(listOf(42L), projected.results.songs.map { it.id })
        assertTrue(projected.hasMore)
    }
}
