package com.niki914.neomusic.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.albumDisplayTitle
import com.niki914.neomusic.ui.normalizeSearchText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class LibraryCollectionSearchIndex private constructor(
    val collections: List<CollectionInfo>,
    private val text: List<String>,
) {
    suspend fun find(query: String): List<CollectionInfo> {
        val terms = searchTerms(query)
        if (terms.isEmpty() && query.isNotBlank()) return emptyList()
        val context = currentCoroutineContext()
        return buildList {
            text.forEachIndexed { index, searchable ->
                if (index % 64 == 0) context.ensureActive()
                if (terms.all(searchable::contains)) add(collections[index])
            }
        }
    }

    companion object {
        suspend fun build(collections: List<CollectionInfo>): LibraryCollectionSearchIndex {
            val context = currentCoroutineContext()
            val text = collections.mapIndexed { index, collection ->
                if (index % 64 == 0) context.ensureActive()
                val title = if (collection.kind == CollectionKind.ALBUM) {
                    albumDisplayTitle(collection.title, collection.albumType)
                } else collection.title
                normalizeSearchText(buildString {
                    append(title)
                    if (collection.kind != CollectionKind.ARTIST) {
                        append('\u0000').append(collection.author)
                        collection.artistNames.forEach { append('\u0000').append(it) }
                    }
                })
            }
            return LibraryCollectionSearchIndex(collections, text)
        }
    }
}

internal class LibraryCollectionSearchResult(
    val collections: List<CollectionInfo>,
    val query: String,
    val matches: List<CollectionInfo>,
)

private fun searchTerms(query: String): List<String> =
    query.trim().split(Regex("\\s+")).map(::normalizeSearchText).filter(String::isNotEmpty)

@Composable
internal fun rememberLibraryCollectionSearchResults(
    collections: List<CollectionInfo>,
    query: String,
): LibraryCollectionSearchResult? {
    val source = remember(collections) { collections }
    val indexState = produceState<LibraryCollectionSearchIndex?>(
        initialValue = null,
        source,
    ) {
        value = withContext(Dispatchers.Default) { LibraryCollectionSearchIndex.build(source) }
    }
    val index = indexState.value
    val resultState = produceState<LibraryCollectionSearchResult?>(
        initialValue = null,
        source,
        index,
        query,
    ) {
        if (query.isBlank()) {
            value = null
            return@produceState
        }
        val current = index?.takeIf { it.collections === source } ?: return@produceState
        delay(60)
        value = withContext(Dispatchers.Default) {
            LibraryCollectionSearchResult(source, query, current.find(query))
        }
    }
    val result = resultState.value
    var previous by remember { mutableStateOf<LibraryCollectionSearchResult?>(null) }
    LaunchedEffect(result) {
        if (result != null) previous = result
    }
    return when {
        result != null -> result.takeIf {
            query.isNotBlank() && source.isNotEmpty() && it.query == query
        }
        else -> previous?.takeIf { query.isNotBlank() && it.query == query }
    }
}
