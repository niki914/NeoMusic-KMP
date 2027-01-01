package com.niki914.neomusic.search

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.SearchCandidates
import com.niki914.neomusic.data.model.SearchResultKind
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.feature.search.NeteaseSearchStore
import com.niki914.neomusic.feature.search.SearchIntent
import com.niki914.neomusic.feature.search.SearchState
import com.niki914.neomusic.mapper.toCirroSearchCandidates
import com.niki914.neomusic.mapper.toCirroSearchResultsPage
import com.niki914.neomusic.mapper.toDomainSearchKind
import com.niki914.neomusic.mapper.toUiSearchResultKind
import com.niki914.neomusic.playback.PlaybackConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val selectedCategory: SearchResultKind = SearchResultKind.BEST,
    val history: List<String> = emptyList(),
    val suggestions: SearchCandidates = SearchCandidates(),
    val results: SearchCandidates = SearchCandidates(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val moreError: String? = null,
    val suggestionError: String? = null,
)

class SearchViewModel(
    private val searchState: StateFlow<SearchState>,
    private val dispatchSearch: (SearchIntent) -> Unit,
    private val playSongs: (List<Song>, Int, QueueSource) -> Unit,
    private val scope: CoroutineScope,
) : ViewModel() {

    constructor(
        searchStore: NeteaseSearchStore,
        playbackConnection: PlaybackConnection,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        searchState = searchStore.state,
        dispatchSearch = { searchStore.dispatch(it) },
        playSongs = { songs, index, source ->
            playbackConnection.playSongs(songs, index, source, enableInfinite = true)
        },
        scope = scope,
    )

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            searchState.collect { state ->
                _uiState.value = SearchUiState(
                    query = state.request?.query.orEmpty(),
                    selectedCategory = state.request?.kind?.toUiSearchResultKind() ?: SearchResultKind.BEST,
                    history = state.history,
                    suggestions = state.suggestions.toCirroSearchCandidates(),
                    results = state.page?.toCirroSearchResultsPage()?.candidates ?: SearchCandidates(),
                    isLoading = state.isLoading,
                    isLoadingMore = state.isLoadingMore,
                    hasMore = state.page?.hasMore ?: false,
                    error = state.error,
                    moreError = state.moreError,
                    suggestionError = state.suggestionError,
                )
            }
        }
    }

    fun loadHistory() {
        dispatchSearch(SearchIntent.LoadHistory)
    }

    fun onQueryChange(query: String) {
        dispatchSearch(SearchIntent.Suggest(query))
    }

    fun submit(query: String, category: SearchResultKind, force: Boolean = false) {
        dispatchSearch(SearchIntent.RecordHistory(query))
        dispatchSearch(SearchIntent.Search(query, category.toDomainSearchKind(), force))
    }

    fun selectCategory(category: SearchResultKind, query: String = uiState.value.query) {
        val effectiveQuery = query.ifBlank { uiState.value.query }
        if (effectiveQuery.isBlank()) return
        dispatchSearch(
            SearchIntent.Search(effectiveQuery, category.toDomainSearchKind()),
        )
    }

    fun loadMore() {
        dispatchSearch(SearchIntent.LoadMore)
    }

    fun cancelQuery() {
        dispatchSearch(SearchIntent.CancelQuery)
    }

    fun removeHistory(query: String) {
        dispatchSearch(SearchIntent.RemoveHistory(query))
    }

    fun clearHistory() {
        dispatchSearch(SearchIntent.RemoveHistory(null))
    }

    fun playSong(songs: List<Song>, index: Int, query: String) {
        playSongs(
            songs,
            index,
            QueueSource(CollectionKind.PLAYLIST, "0", query),
        )
    }
}
