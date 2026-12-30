package com.niki914.neomusic.feature.search

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.SearchCategory
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchSuggestions

data class SearchRequest(
    val query: String,
    val kind: SearchKind,
)

data class SearchState(
    val request: SearchRequest? = null,
    val page: SearchPage? = null,
    val suggestions: SearchSuggestions = SearchSuggestions(emptyList(), emptyList()),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val moreError: String? = null,
    val suggestionError: String? = null,
    val history: List<String> = emptyList(),
    val categories: List<SearchCategory> = emptyList(),
    val isLoadingCategories: Boolean = false,
    val categoriesError: String? = null,
    val category: String? = null,
    val categoryPage: SearchPage? = null,
    val isLoadingCategory: Boolean = false,
    val isLoadingMoreCategory: Boolean = false,
    val categoryError: String? = null,
    val categoryMoreError: String? = null,
    val sessionRevision: Long = 0L,
    val sessionOwnerId: String? = null,
    val isChangingSession: Boolean = false,
)

sealed interface SearchIntent {
    data class Activate(val session: SavedSession?) : SearchIntent
    data class SetSession(val owner: Long?, val credential: AuthCredential?) : SearchIntent
    data object CancelQuery : SearchIntent
    data object LoadHistory : SearchIntent
    data class RecordHistory(val query: String) : SearchIntent
    data class RemoveHistory(val query: String?) : SearchIntent
    data class LoadCategories(val force: Boolean = false) : SearchIntent
    data class OpenCategory(val name: String, val force: Boolean = false) : SearchIntent
    data object LoadMoreCategory : SearchIntent
    data class Suggest(val query: String) : SearchIntent
    data class Search(val query: String, val kind: SearchKind, val force: Boolean = false) : SearchIntent
    data object LoadMore : SearchIntent
}

sealed interface SearchEffect {
    data class ArtworkChanged(val urls: Set<String>) : SearchEffect
}
