package com.niki914.neomusic.feature.search

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.feature.infra.SessionScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal class SearchCategoryController(
    private val catalogGateway: CatalogGateway,
    private val sessionScope: SessionScope,
    private val waitForSession: suspend () -> Boolean,
    private val credentialProvider: () -> AuthCredential?,
    private val stateProvider: () -> SearchState,
    private val updateState: (SearchState.() -> SearchState) -> Unit,
    private val prefetchArtwork: (SearchPage) -> Unit,
) {
    private var categoryIdCounter = 0L
    private var activeCategoryId = 0L
    private var categoriesTask: Job? = null
    private var categoryTask: Job? = null
    private val categoryCache = mutableMapOf<String, SearchPage>()

    fun resetForSessionChange() {
        activeCategoryId = ++categoryIdCounter
        categoriesTask = null
        categoryTask = null
        categoryCache.clear()
    }

    suspend fun loadCategories(force: Boolean = false) {
        if (!waitForSession()) return
        categoriesTask?.let {
            it.join()
            return
        }
        if (!force && stateProvider().categories.isNotEmpty()) return
        val revision = sessionScope.revision
        val activeCredential = credentialProvider()
        updateState { copy(isLoadingCategories = true, categoriesError = null) }
        val job = sessionScope.launchTracked {
            try {
                val values = catalogGateway.searchCategories(activeCredential)
                if (!sessionScope.isCurrentActive(revision)) return@launchTracked
                updateState { copy(categories = values) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate categoriesError state
                if (!sessionScope.isCurrentActive(revision)) return@launchTracked
                sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                updateState { copy(categoriesError = error.message ?: error::class.simpleName.orEmpty()) }
            } finally {
                if (sessionScope.isCurrent(revision)) {
                    updateState { copy(isLoadingCategories = false) }
                }
            }
        }
        categoriesTask = job
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        } finally {
            if (sessionScope.isCurrent(revision) && categoriesTask === job) {
                categoriesTask = null
            }
        }
    }

    suspend fun openCategory(name: String, force: Boolean = false) {
        if (!waitForSession() || !currentCoroutineContext().isActive) return
        if (!force && stateProvider().category == name) {
            categoryTask?.let {
                it.join()
                return
            }
        }
        val id = ++categoryIdCounter
        activeCategoryId = id
        val enteredRevision = sessionScope.revision
        val previous = categoryTask
        previous?.cancel()
        categoryTask = null
        previous?.join()
        if (activeCategoryId != id || !sessionScope.isCurrent(enteredRevision)) return
        if (!currentCoroutineContext().isActive) {
            updateState { copy(isLoadingCategory = false, isLoadingMoreCategory = false) }
            return
        }
        val changedCategory = stateProvider().category != name
        updateState {
            copy(
                category = name,
                categoryPage = if (changedCategory) null else categoryPage,
                categoryError = null,
                categoryMoreError = null,
                isLoadingMoreCategory = false,
            )
        }
        if (!force) {
            categoryCache[name]?.let { cached ->
                updateState { copy(categoryPage = cached, isLoadingCategory = false) }
                prefetchArtwork(cached)
                return
            }
        }
        val revision = sessionScope.revision
        val activeCredential = credentialProvider()
        updateState { copy(isLoadingCategory = true) }
        val job = sessionScope.launchTracked {
            try {
                val result = catalogGateway.playlistsByCategory(category = name, offset = 0, credential = activeCredential)
                if (!sessionScope.isCurrentActive(revision) || activeCategoryId != id) return@launchTracked
                categoryCache[name] = result
                updateState { copy(categoryPage = result) }
                prefetchArtwork(result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate categoryError state
                if (!sessionScope.isCurrentActive(revision) || activeCategoryId != id) return@launchTracked
                sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                updateState { copy(categoryError = error.message ?: error::class.simpleName.orEmpty()) }
            } finally {
                if (sessionScope.isCurrent(revision) && activeCategoryId == id) {
                    updateState { copy(isLoadingCategory = false) }
                }
            }
        }
        categoryTask = job
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        } finally {
            if (activeCategoryId == id && categoryTask === job) {
                categoryTask = null
            }
        }
    }

    suspend fun loadMoreCategory() {
        if (!waitForSession()) return
        val category = stateProvider().category ?: return
        val old = stateProvider().categoryPage ?: return
        if (categoryTask != null || !old.hasMore) return
        val id = ++categoryIdCounter
        activeCategoryId = id
        val revision = sessionScope.revision
        val activeCredential = credentialProvider()
        updateState { copy(isLoadingMoreCategory = true, categoryMoreError = null) }
        val job = sessionScope.launchTracked {
            try {
                val incoming = catalogGateway.playlistsByCategory(
                    category = category,
                    offset = old.nextOffset,
                    credential = activeCredential,
                )
                if (!sessionScope.isCurrentActive(revision) || activeCategoryId != id) return@launchTracked
                val merged = NeteaseSearchStore.mergePages(old, incoming)
                categoryCache[category] = merged
                updateState { copy(categoryPage = merged) }
                prefetchArtwork(incoming)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) { // githooks:ignore bare-catch gateway errors populate categoryMoreError state
                if (!sessionScope.isCurrentActive(revision) || activeCategoryId != id) return@launchTracked
                sessionScope.reportAuthError(error, revision, signedIn = activeCredential != null)
                updateState { copy(categoryMoreError = error.message ?: error::class.simpleName.orEmpty()) }
            } finally {
                if (sessionScope.isCurrent(revision) && activeCategoryId == id) {
                    updateState { copy(isLoadingMoreCategory = false) }
                }
            }
        }
        categoryTask = job
        try {
            job.join()
        } catch (error: CancellationException) {
            job.cancel()
            throw error
        } finally {
            if (activeCategoryId == id && categoryTask === job) {
                categoryTask = null
            }
        }
    }
}
