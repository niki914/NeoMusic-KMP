package com.niki914.neomusic.domain.model

enum class SearchKind(val rawValue: Int) {
    COMBINED(1018), SONG(1), ARTIST(100), ALBUM(10), PLAYLIST(1000),
}

data class SearchResource(
    val kind: SearchKind,
    val resourceId: Long,
    val title: String,
    val subtitle: String,
    val artworkUrl: String? = null,
    val track: Track? = null,
) {
    val id: String get() = "${kind.rawValue}:$resourceId"
}

data class SearchGroup(val kind: SearchKind, val items: List<SearchResource>, val hasMore: Boolean)
data class SearchPage(val groups: List<SearchGroup>, val nextOffset: Int, val hasMore: Boolean)
data class SearchCategory(val name: String, val group: Int, val isHot: Boolean) {
    val id: String get() = name
}
data class SearchSuggestions(val keywords: List<String>, val resources: List<SearchResource>)
