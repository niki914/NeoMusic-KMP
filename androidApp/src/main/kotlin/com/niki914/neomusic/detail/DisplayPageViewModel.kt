package com.niki914.neomusic.detail

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.HomeBlock as UiHomeBlock
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.feature.home.HomeIntent
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.feature.home.NeteaseHomeStore
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.mapper.toCirroDisplayBlocks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DisplayPage(
    val title: String,
    val lists: List<DisplayList>,
    val showSegmentedControl: Boolean = false,
    val initialListKey: String = lists.firstOrNull()?.key.orEmpty(),
) {
    init {
        require(lists.isNotEmpty()) { "展示页至少需要一个列表" }
        require(lists.all { it.key.isNotBlank() } && lists.map { it.key }.distinct().size == lists.size) {
            "展示页列表 key 必须非空且唯一"
        }
        require(lists.any { it.key == initialListKey }) { "默认列表不存在" }
    }

    fun selectedList(selectedKey: String?): DisplayList =
        lists.firstOrNull { showSegmentedControl && it.key == selectedKey }
            ?: lists.first { it.key == initialListKey }
}

sealed interface DisplayList {
    val key: String
    val title: String
    val nextCursor: String?

    data class Songs(
        override val key: String,
        override val title: String,
        val songs: List<Song> = emptyList(),
        val source: QueueSource = QueueSource(title = title),
        val showPlayAll: Boolean = true,
        val showShuffle: Boolean = true,
        override val nextCursor: String? = null,
    ) : DisplayList

    data class Collections(
        override val key: String,
        override val title: String,
        val collections: List<CollectionInfo> = emptyList(),
        val showSubtitle: Boolean = true,
        override val nextCursor: String? = null,
    ) : DisplayList
}

class DisplayPageViewModel(
    private val homeStateFlow: StateFlow<HomeState>,
    val pageKey: String,
    private val titleHint: String = "",
    private val dispatchHome: (HomeIntent) -> Unit = {},
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel() {

    constructor(
        homeStore: NeteaseHomeStore,
        pageKey: String,
        titleHint: String = "",
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        homeStateFlow = homeStore.state,
        pageKey = pageKey,
        titleHint = titleHint,
        dispatchHome = { homeStore.dispatch(it) },
        scope = scope,
    )

    data class State(
        val page: Section<DisplayPage> = Section.Loading,
        val loadingMore: Set<String> = emptySet(),
        val loadMoreFailed: Set<String> = emptySet(),
    )

    private val vmJob = SupervisorJob(scope.coroutineContext[Job])
    private val vmScope = CoroutineScope(scope.coroutineContext + vmJob)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        vmScope.launch {
            homeStateFlow.collect { home ->
                val page = home.toCirroDisplayPage(pageKey, titleHint)
                _state.value = State(
                    page = when {
                        page != null -> Section.Ready(page)
                        home.restored -> Section.Failed("内容暂不可用")
                        else -> Section.Loading
                    },
                )
            }
        }
    }

    fun close() {
        vmJob.cancel()
    }

    override fun onCleared() {
        close()
    }

    fun load() {
        dispatchHome(HomeIntent.Refresh(force = true))
    }

    fun refresh() = load()

    fun loadMore(listKey: String, retry: Boolean = false) = Unit
}

internal fun HomeState.toCirroDisplayPage(pageKey: String, titleHint: String = ""): DisplayPage? {
    val blocks = toCirroDisplayBlocks()
    if (blocks.isEmpty()) return null
    val key = pageKey.trim()
    val matched = blocks.firstOrNull { it.code.equals(key, ignoreCase = true) }
        ?: blocks.firstOrNull { aliasMatches(it, key) }
        ?: blocks.firstOrNull { it.title.equals(key, ignoreCase = true) }
        ?: blocks.firstOrNull { key.isNotEmpty() && it.code.contains(key, ignoreCase = true) }
        ?: blocks.firstOrNull { key.isNotEmpty() && it.title.contains(key, ignoreCase = true) }
    val lists = if (matched != null) {
        listOf(matched.toDisplayList())
    } else {
        blocks.map { it.toDisplayList() }
    }.distinctBy { it.key }
    if (lists.isEmpty()) return null
    val unique = ensureUniqueKeys(lists)
    return DisplayPage(
        title = titleHint.ifBlank { matched?.title ?: unique.first().title },
        lists = unique,
        showSegmentedControl = unique.size > 1,
    )
}

private fun aliasMatches(block: UiHomeBlock, key: String): Boolean {
    val upperKey = key.uppercase()
    val upperCode = block.code.uppercase()
    return when {
        upperKey == "CHARTS" || "CHART" in upperKey || "TOPLIST" in upperKey || "RANK" in upperKey ->
            "TOPLIST" in upperCode || "RANK" in upperCode || "CHART" in upperCode
        "FOLLOWED" in upperKey || "SUBSCRIBE_ARTIST" in upperKey ->
            "SUBSCRIBE_ARTIST" in upperCode || "FOLLOWED" in upperCode
        "NEW_SONG" in upperKey || "NEW_ALBUM" in upperKey ->
            "NEW_ALBUM_NEW_SONG" in upperCode || "NEW_SONGS" in upperCode
        else -> false
    }
}

private fun UiHomeBlock.toDisplayList(): DisplayList {
    val listKey = code.ifBlank { title }
    return if (columns.isNotEmpty()) {
        DisplayList.Songs(
            key = listKey,
            title = title,
            songs = columns.flatten().distinctBy { it.id },
            source = QueueSource(title = title),
        )
    } else {
        val collections = playlists.map { playlist ->
            CollectionInfo(
                kind = CollectionKind.PLAYLIST,
                id = playlist.id,
                title = playlist.name,
                author = playlist.creator,
                cover = playlist.cover,
                trackCount = playlist.trackCount,
            )
        } + collections
        DisplayList.Collections(
            key = listKey,
            title = title,
            collections = collections.distinctBy { it.kind to it.id },
            showSubtitle = collections.any { it.author.isNotBlank() },
        )
    }
}

private fun ensureUniqueKeys(lists: List<DisplayList>): List<DisplayList> {
    val seen = mutableSetOf<String>()
    return lists.map { list ->
        if (seen.add(list.key)) {
            list
        } else {
            var suffix = 2
            var uniqueKey = "${list.key}#$suffix"
            while (!seen.add(uniqueKey)) {
                suffix++
                uniqueKey = "${list.key}#$suffix"
            }
            when (list) {
                is DisplayList.Songs -> list.copy(key = uniqueKey)
                is DisplayList.Collections -> list.copy(key = uniqueKey)
            }
        }
    }
}
