package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable

@Serializable
data class SearchResultsPage(
    val candidates: SearchCandidates = SearchCandidates(),
    val hasMore: Boolean = false,
)

fun SearchCandidates.appendResults(page: SearchCandidates): SearchCandidates = copy(
    songs = (songs + page.songs).distinctBy { it.id },
    collections = (collections + page.collections).distinctBy { it.kind to it.id },
    order = (order + page.order).distinct(),
    itemOrder = (itemOrder + page.itemOrder).distinct(),
)
