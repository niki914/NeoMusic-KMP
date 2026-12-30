package com.niki914.neomusic.feature.search

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchSuggestions
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.infra.ScopedArtworkLoader
import com.niki914.neomusic.feature.infra.SessionScope
import com.niki914.neomusic.feature.infra.SessionTaskBag
import com.niki914.neomusic.feature.mvi.MviStore
import com.niki914.neomusic.feature.persistence.FeaturePreferenceKeys
import com.niki914.neomusic.feature.persistence.KeyValueStore
import com.niki914.neomusic.feature.persistence.getStringList
import com.niki914.neomusic.feature.persistence.putStringList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class NeteaseSearchStore(
    private val catalogGateway: CatalogGateway,
    private val keyValueStore: KeyValueStore,
    scope: CoroutineScope,
    artworkCache: ArtworkCachePort? = null,
    private val suggestionDebounceMs: Long = 300L,
) : MviStore<SearchIntent, SearchState, SearchEffect>(SearchState(), scope) {

    private val supervisorJob = SupervisorJob(scope.coroutineContext[Job])
    private val storeScope = CoroutineScope(scope.coroutineContext + supervisorJob)

    val sessionScope = SessionScope(storeScope)

    private var owner = GUEST_OWNER
    private var credential: AuthCredential? = null
    private var hasLoadedInitialHistory = false
    private var sessionJob: Job? = null

    private var searchIdCounter = 0L
    private var suggestionIdCounter = 0L
    private var activeSearchId = 0L
    private var activeSuggestionId = 0L

    private var searchTask: Job? = null
    private var suggestionTask: Job? = null
    private val searchCache = mutableMapOf<SearchRequest, SearchPage>()

    private val artworkLoader = ScopedArtworkLoader(
        sessionScope = sessionScope,
        scope = storeScope,
        cache = artworkCache,
        scopeProvider = { if (sessionJob != null) null else currentArtworkScope() },
        isReady = { sessionJob == null },
        onChange = { urls -> sendEffect(SearchEffect.ArtworkChanged(urls)) },
    )

    private val categories = SearchCategoryController(
        catalogGateway = catalogGateway,
        sessionScope = sessionScope,
        waitForSession = ::waitForSession,
        credentialProvider = { credential },
        stateProvider = { currentState },
        updateState = ::updateState,
        prefetchArtwork = ::prefetchArtwork,
    )

    fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) {
        sessionScope.onAuthenticationRequired = handler
    }

    override fun close() {
        artworkLoader.close()
        supervisorJob.cancel()
        super.close()
    }

    override suspend fun handleIntent(intent: SearchIntent) {
        when (intent) {
            is SearchIntent.Activate -> activate(intent.session)
            is SearchIntent.SetSession -> setSession(intent.owner, intent.credential)
            SearchIntent.CancelQuery -> cancelQuery()
            SearchIntent.LoadHistory -> loadHistory()
            is SearchIntent.RecordHistory -> recordHistory(intent.query)
            is SearchIntent.RemoveHistory -> removeHistory(intent.query)
            is SearchIntent.LoadCategories -> launchIntent { loadCategories(intent.force) }
            is SearchIntent.OpenCategory -> launchIntent { openCategory(intent.name, intent.force) }
            SearchIntent.LoadMoreCategory -> launchIntent { loadMoreCategory() }
            is SearchIntent.Suggest -> launchIntent { suggest(intent.query) }
            is SearchIntent.Search -> launchIntent { search(intent.query, intent.kind, intent.force) }
            SearchIntent.LoadMore -> launchIntent { loadMore() }
        }
    }

    @Throws(Exception::class)
    suspend fun activate(session: SavedSession?, refresh: Boolean = true) {
        setSession(owner = session?.profile?.userId, credential = session?.credential)
    }

    @Throws(Exception::class)
    suspend fun setSession(owner: Long?, credential: AuthCredential?) {
        if (!currentCoroutineContext().isActive) return
        val nextOwner = owner?.toString() ?: GUEST_OWNER
        if (sessionJob == null && this.owner == nextOwner && this.credential == credential) {
            if (!hasLoadedInitialHistory) {
                val restored = keyValueStore.getStringList(historyKey(nextOwner))
                hasLoadedInitialHistory = true
                if (this.owner == nextOwner && sessionJob == null) {
                    updateState { copy(history = restored) }
                }
            }
            return
        }
        val revision = sessionScope.advance()
        val previousSession = sessionJob
        previousSession?.cancel()
        val pending = SessionTaskBag()
        artworkLoader.takePending(pending)
        activeSearchId = ++searchIdCounter
        activeSuggestionId = ++suggestionIdCounter
        searchTask = null
        suggestionTask = null
        searchCache.clear()
        categories.resetForSessionChange()
        this.owner = nextOwner
        this.credential = credential
        updateState {
            SearchState(
                sessionRevision = revision,
                sessionOwnerId = if (nextOwner == GUEST_OWNER) null else nextOwner,
                isChangingSession = true,
            )
        }
        val job = storeScope.launch {
            try {
                previousSession?.join()
                sessionScope.cancelAndDrain(pending)
                val restoredHistory = keyValueStore.getStringList(historyKey(nextOwner))
                hasLoadedInitialHistory = true
                if (sessionScope.isCurrent(revision)) {
                    updateState { copy(history = restoredHistory, isChangingSession = false) }
                }
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    sessionJob = null
                    updateState {
                        copy(
                            isLoading = false,
                            isLoadingMore = false,
                            isLoadingCategories = false,
                            isLoadingCategory = false,
                            isLoadingMoreCategory = false,
                            isChangingSession = false,
                        )
                    }
                    artworkLoader.flushPending()
                }
            }
        }
        sessionJob = job
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        }
    }

    @Throws(Exception::class)
    suspend fun cancelQuery() {
        activeSearchId = ++searchIdCounter
        activeSuggestionId = ++suggestionIdCounter
        val previous = listOfNotNull(searchTask, suggestionTask)
        searchTask = null
        suggestionTask = null
        previous.forEach { it.cancel() }
        updateState {
            copy(
                isLoading = false,
                isLoadingMore = false,
                suggestions = SearchSuggestions(emptyList(), emptyList()),
                suggestionError = null,
            )
        }
        previous.forEach { it.join() }
    }

    @Throws(Exception::class)
    suspend fun loadHistory(): List<String> {
        if (sessionJob != null) return emptyList()
        val revision = sessionScope.revision
        val targetOwner = owner
        val loaded = keyValueStore.getStringList(historyKey(targetOwner))
        hasLoadedInitialHistory = true
        if (sessionScope.isCurrent(revision) && sessionJob == null && owner == targetOwner) {
            updateState { copy(history = loaded) }
        }
        return loaded
    }

    @Throws(Exception::class)
    suspend fun recordHistory(query: String) {
        if (sessionJob != null) return
        val value = query.trim()
        if (value.isEmpty()) return
        val revision = sessionScope.revision
        val targetOwner = owner
        val key = historyKey(targetOwner)
        val updated = (listOf(value) + keyValueStore.getStringList(key).filter { it != value }).take(MAX_HISTORY_COUNT)
        keyValueStore.putStringList(key, updated)
        hasLoadedInitialHistory = true
        if (sessionScope.isCurrent(revision) && sessionJob == null && owner == targetOwner) {
            updateState { copy(history = updated) }
        }
    }

    @Throws(Exception::class)
    suspend fun removeHistory(query: String?) {
        if (sessionJob != null) return
        val revision = sessionScope.revision
        val targetOwner = owner
        val key = historyKey(targetOwner)
        val updated = if (query != null) keyValueStore.getStringList(key).filter { it != query } else emptyList()
        keyValueStore.putStringList(key, updated)
        hasLoadedInitialHistory = true
        if (sessionScope.isCurrent(revision) && sessionJob == null && owner == targetOwner) {
            updateState { copy(history = updated) }
        }
    }

    @Throws(Exception::class)
    suspend fun loadCategories(force: Boolean = false) = categories.loadCategories(force)

    @Throws(Exception::class)
    suspend fun openCategory(name: String, force: Boolean = false) = categories.openCategory(name, force)

    @Throws(Exception::class)
    suspend fun loadMoreCategory() = categories.loadMoreCategory()

    @Throws(Exception::class)
    suspend fun suggest(query: String) {
        if (!waitForSession()) return
        val id = ++suggestionIdCounter
        activeSuggestionId = id
        val enteredRevision = sessionScope.revision
        val previous = suggestionTask
        previous?.cancel()
        suggestionTask = null
        previous?.join()
        if (activeSuggestionId != id || !sessionScope.isCurrentActive(enteredRevision)) return
        updateState { copy(suggestions = SearchSuggestions(emptyList(), emptyList()), suggestionError = null) }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val revision = sessionScope.revision
        val activeCredential = credential
        val job = sessionScope.launchTracked {
            try {
                if (suggestionDebounceMs > 0L) delay(suggestionDebounceMs)
                if (!sessionScope.isCurrentActive(revision) || activeSuggestionId != id) return@launchTracked
                val result = catalogGateway.searchSuggestions(trimmed, activeCredential)
                if (!sessionScope.isCurrentActive(revision) || activeSuggestionId != id) return@launchTracked
                updateState { copy(suggestions = result) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate suggestionError state
                if (!sessionScope.isCurrentActive(revision) || activeSuggestionId != id) return@launchTracked
                sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                updateState { copy(suggestionError = error.message ?: error::class.simpleName.orEmpty()) }
            }
        }
        suggestionTask = job
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        } finally {
            if (activeSuggestionId == id && suggestionTask === job) suggestionTask = null
        }
    }

    @Throws(Exception::class)
    suspend fun search(query: String, kind: SearchKind, force: Boolean = false) {
        if (!waitForSession()) return
        val next = SearchRequest(query = query.trim(), kind = kind)
        if (!force && currentState.request == next) {
            searchTask?.let {
                it.join()
                return
            }
        }
        val id = ++searchIdCounter
        activeSearchId = id
        val enteredRevision = sessionScope.revision
        val previous = searchTask
        previous?.cancel()
        searchTask = null
        activeSuggestionId = ++suggestionIdCounter
        suggestionTask?.cancel()
        suggestionTask = null
        previous?.join()
        if (activeSearchId != id || !sessionScope.isCurrent(enteredRevision)) return
        if (!currentCoroutineContext().isActive) {
            updateState { copy(isLoading = false, isLoadingMore = false) }
            return
        }
        val previousRequest = currentState.request
        val changed = previousRequest != next
        if (previousRequest?.query != next.query) searchCache.clear()
        updateState { copy(request = next, error = null, moreError = null, isLoadingMore = false) }
        if (next.query.isEmpty()) {
            updateState { copy(page = null, isLoading = false) }
            return
        }
        if (!force) {
            searchCache[next]?.let { cached ->
                updateState { copy(page = cached, isLoading = false) }
                prefetchArtwork(cached)
                return
            }
        }
        if (changed) updateState { copy(page = null) }
        runSearchJob(id, next, offset = 0, oldPage = null)
    }

    @Throws(Exception::class)
    suspend fun loadMore() {
        if (!waitForSession()) return
        val request = currentState.request ?: return
        val old = currentState.page ?: return
        if (searchTask != null || request.kind == SearchKind.COMBINED || !old.hasMore) return
        val id = ++searchIdCounter
        activeSearchId = id
        runSearchJob(id, request, offset = old.nextOffset, oldPage = old)
    }

    private suspend fun runSearchJob(
        id: Long,
        request: SearchRequest,
        offset: Int,
        oldPage: SearchPage?,
    ) {
        val revision = sessionScope.revision
        val activeCredential = credential
        val loadingMore = oldPage != null
        updateState {
            if (loadingMore) copy(isLoadingMore = true, moreError = null) else copy(isLoading = true)
        }
        val job = sessionScope.launchTracked {
            try {
                val incoming = catalogGateway.search(request.query, request.kind, offset, activeCredential)
                if (!sessionScope.isCurrentActive(revision) || activeSearchId != id) return@launchTracked
                val result = if (oldPage != null) mergePages(oldPage, incoming) else incoming
                searchCache[request] = result
                updateState { copy(page = result) }
                prefetchArtwork(incoming)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate search error state
                if (!sessionScope.isCurrentActive(revision) || activeSearchId != id) return@launchTracked
                sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                val message = error.message ?: error::class.simpleName.orEmpty()
                updateState { if (loadingMore) copy(moreError = message) else copy(error = message) }
            } finally {
                if (sessionScope.isCurrent(revision) && activeSearchId == id) {
                    updateState { if (loadingMore) copy(isLoadingMore = false) else copy(isLoading = false) }
                }
            }
        }
        searchTask = job
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        } finally {
            if (activeSearchId == id && searchTask === job) searchTask = null
        }
    }

    fun cachedArtworkUrl(remote: String): String? = artworkLoader.cachedUrl(remote)

    @Throws(Exception::class)
    suspend fun cachedArtworkFilePath(remote: String): String? = artworkLoader.cachedFilePath(remote)

    @Throws(Exception::class)
    suspend fun resolveArtworkFile(remote: String, cachedOnly: Boolean = false): String? =
        artworkLoader.resolveFile(remote, cachedOnly)

    fun requestArtwork(remote: String) {
        artworkLoader.request(listOf(remote), demand = ArtworkDemand.FOREGROUND)
    }

    private fun launchIntent(block: suspend () -> Unit) {
        storeScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch dispatched intent errors route to onError
                onError(error)
            }
        }
    }

    private suspend fun waitForSession(): Boolean {
        if (!currentCoroutineContext().isActive) return false
        val revision = sessionScope.revision
        sessionJob?.join()
        return sessionScope.isCurrentActive(revision) && sessionJob == null
    }

    private fun prefetchArtwork(page: SearchPage) {
        val urls = mutableListOf<String>()
        for (group in page.groups) {
            for (item in group.items) {
                val url = item.artworkUrl ?: continue
                urls.add(url)
                if (urls.size >= ArtworkPrefetchLimits.SEARCH_RESULTS) break
            }
            if (urls.size >= ArtworkPrefetchLimits.SEARCH_RESULTS) break
        }
        if (urls.isNotEmpty()) artworkLoader.request(urls, notifyCached = false, demand = ArtworkDemand.PREFETCH)
    }

    private fun currentArtworkScope(): String =
        if (owner == GUEST_OWNER) PUBLIC_ARTWORK_SCOPE else owner

    private fun historyKey(targetOwner: String = owner): String =
        FeaturePreferenceKeys.searchHistory(targetOwner)

    companion object {
        const val MAX_HISTORY_COUNT = 20
        const val GUEST_OWNER = "guest"
        const val PUBLIC_ARTWORK_SCOPE = "public"

        fun mergePages(old: SearchPage, incoming: SearchPage): SearchPage {
            val groups = old.groups.toMutableList()
            var added = 0
            for (group in incoming.groups) {
                val index = groups.indexOfFirst { it.kind == group.kind }
                if (index >= 0) {
                    val existing = groups[index]
                    val seen = existing.items.mapTo(mutableSetOf()) { it.id }
                    val items = group.items.filter { seen.add(it.id) }
                    groups[index] = existing.copy(items = existing.items + items, hasMore = group.hasMore)
                    added += items.size
                } else {
                    groups.add(group)
                    added += group.items.size
                }
            }
            return SearchPage(
                groups = groups,
                nextOffset = incoming.nextOffset,
                hasMore = incoming.hasMore && incoming.nextOffset > old.nextOffset && added > 0,
            )
        }
    }
}
