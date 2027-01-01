package com.niki914.neomusic.search

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.SearchCandidate
import com.niki914.neomusic.data.model.SearchCandidates
import com.niki914.neomusic.ui.normalizeSearchText

internal fun SearchCandidates.suggestionItems(query: String): List<SearchCandidate> {
    val ordered = orderedItems()
    val name = normalizeSearchText(query)
    if (name.isEmpty()) return ordered
    val (exact, remaining) = ordered.partition { candidate ->
        val title = when (candidate) {
            is SearchCandidate.Keyword -> null
            is SearchCandidate.Track -> candidate.song.name
            is SearchCandidate.Collection -> candidate.info.title.takeIf {
                candidate.info.kind == CollectionKind.ARTIST || candidate.info.kind == CollectionKind.ALBUM
            }
        }
        title != null && normalizeSearchText(title) == name
    }
    return exact + remaining
}
