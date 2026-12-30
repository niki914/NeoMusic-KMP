package com.niki914.neomusic.feature.search

import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.SearchCategory
import com.niki914.neomusic.domain.model.SearchGroup
import com.niki914.neomusic.domain.model.SearchKind
import com.niki914.neomusic.domain.model.SearchPage
import com.niki914.neomusic.domain.model.SearchResource
import com.niki914.neomusic.domain.model.SearchSuggestions
import com.niki914.neomusic.domain.model.SimilarRoamingSourceType
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.UserProfile
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.ArtworkDemand
import com.niki914.neomusic.feature.infra.ArtworkEvictionEvent
import com.niki914.neomusic.feature.infra.ArtworkPrefetchLimits
import com.niki914.neomusic.feature.persistence.InMemoryKeyValueStore
import com.niki914.neomusic.feature.persistence.RoomKeyValueStore
import com.niki914.neomusic.feature.persistence.withFileBackedDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeSearchCatalogGateway : CatalogGateway {
    var searchHandler: suspend (String, SearchKind, Int, AuthCredential?) -> SearchPage = { query, kind, offset, _ ->
        SearchPage(
            groups = listOf(
                SearchGroup(
                    kind = kind,
                    items = listOf(SearchResource(kind, offset.toLong() + 1L, "$query-$offset", "sub")),
                    hasMore = false,
                ),
            ),
            nextOffset = offset + 1,
            hasMore = false,
        )
    }
    var suggestionsHandler: suspend (String, AuthCredential?) -> SearchSuggestions = { query, _ ->
        SearchSuggestions(keywords = listOf("$query-1"), resources = emptyList())
    }
    var categoriesHandler: suspend (AuthCredential?) -> List<SearchCategory> = {
        listOf(SearchCategory("Pop", 0, isHot = true))
    }
    var playlistsByCategoryHandler: suspend (String, Int, Int, AuthCredential?) -> SearchPage = { category, offset, _, _ ->
        SearchPage(
            groups = listOf(
                SearchGroup(
                    kind = SearchKind.PLAYLIST,
                    items = listOf(SearchResource(SearchKind.PLAYLIST, offset.toLong() + 10L, "$category-$offset", "sub")),
                    hasMore = false,
                ),
            ),
            nextOffset = offset + 1,
            hasMore = false,
        )
    }

    val searchCalls = mutableListOf<Triple<String, SearchKind, Int>>()
    val suggestionCalls = mutableListOf<String>()
    var categoriesCalls = 0
    val categoryCalls = mutableListOf<Pair<String, Int>>()

    override suspend fun playlists(userId: Long, credential: AuthCredential): List<Playlist> = emptyList()
    override suspend fun playlistDetail(id: Long, credential: AuthCredential?, trackLimit: Int?, prefetched: List<Track>): PlaylistDetail = error("unused")
    override suspend fun loadMorePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?, limit: Int): PlaylistDetail = error("unused")
    override suspend fun completePlaylistTracks(detail: PlaylistDetail, credential: AuthCredential?): PlaylistDetail = error("unused")
    override suspend fun tracks(ids: List<Long>, credential: AuthCredential?): List<Track> = emptyList()
    override suspend fun trackDetail(id: Long, credential: AuthCredential?): Track = error("unused")
    override suspend fun likedIds(userId: Long, credential: AuthCredential): Set<Long> = emptySet()
    override suspend fun homeRecommendations(credential: AuthCredential?): List<Playlist> = emptyList()
    override suspend fun dailyRecommendations(credential: AuthCredential): List<Track> = emptyList()
    override suspend fun styleDailyRecommendations(credential: AuthCredential): Pair<List<StyleTag>, List<Track>> = emptyList<StyleTag>() to emptyList()
    override suspend fun styleDailyConfigs(credential: AuthCredential): List<StyleCategory> = emptyList()
    override suspend fun saveStyleDailyTag(categoryId: Long, tagIds: List<Long>, credential: AuthCredential) {}
    override suspend fun homeFeed(credential: AuthCredential?, refresh: Boolean, cursor: String?): HomeFeed = error("unused")
    override suspend fun homeRecommendFeed(credential: AuthCredential?, refresh: Boolean): HomeFeed = error("unused")
    override suspend fun homeCharts(credential: AuthCredential?): HomeBlock = error("unused")
    override suspend fun newTracks(credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun followedArtistReleases(credential: AuthCredential, cached: HomeBlock?): HomeBlock = error("unused")
    override suspend fun similarTracks(id: Long, credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun similarArtistStationTracks(artistIds: List<Long>, credential: AuthCredential?, limit: Int): List<Track> = emptyList()
    override suspend fun intelligenceModeTracks(playlistId: Long, seedTrackId: Long, credential: AuthCredential): List<Track> = emptyList()
    override suspend fun personalFm(credential: AuthCredential, mode: String, limit: Int): List<Track> = emptyList()
    override suspend fun similarRoamingFm(sourceType: SimilarRoamingSourceType, sourceIds: List<Long>, credential: AuthCredential, limit: Int): List<Track> = emptyList()
    override suspend fun artistDetail(id: Long, credential: AuthCredential?): ArtistDetail = error("unused")
    override suspend fun artistPortraitUrl(id: Long, credential: AuthCredential?): String? = null
    override suspend fun artistBiography(id: Long, credential: AuthCredential?): String = ""
    override suspend fun artistAlbums(id: Long, credential: AuthCredential?): List<Album> = emptyList()
    override suspend fun similarArtists(id: Long, credential: AuthCredential?): List<ArtistRef> = emptyList()
    override suspend fun albumDetail(id: Long, credential: AuthCredential?): AlbumDetail = error("unused")
    override suspend fun subscribedArtists(credential: AuthCredential): List<ArtistRef> = emptyList()
    override suspend fun subscribedAlbums(credential: AuthCredential): List<Album> = emptyList()

    override suspend fun searchCategories(credential: AuthCredential?): List<SearchCategory> {
        categoriesCalls += 1
        return categoriesHandler(credential)
    }

    override suspend fun playlistsByCategory(category: String, offset: Int, limit: Int, credential: AuthCredential?): SearchPage {
        categoryCalls.add(category to offset)
        return playlistsByCategoryHandler(category, offset, limit, credential)
    }

    override suspend fun search(query: String, kind: SearchKind, offset: Int, credential: AuthCredential?): SearchPage {
        searchCalls.add(Triple(query, kind, offset))
        return searchHandler(query, kind, offset, credential)
    }

    override suspend fun searchSuggestions(query: String, credential: AuthCredential?): SearchSuggestions {
        suggestionCalls.add(query)
        return suggestionsHandler(query, credential)
    }
}

private class RecordingArtworkCache : ArtworkCachePort {
    private val _evictions = MutableSharedFlow<ArtworkEvictionEvent>()
    override val evictions: Flow<ArtworkEvictionEvent> = _evictions
    val fetched = mutableListOf<Pair<String, String>>()

    override fun cachedUrl(url: String, scope: String): String? = null
    override fun cachedFilePath(url: String, scope: String): String? = null
    override suspend fun fetch(url: String, scope: String, demand: ArtworkDemand, maxPixelSize: Int): String {
        fetched.add(scope to url)
        return "/cache/$scope/${url.substringAfterLast('/')}"
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NeteaseSearchStoreTest {

    private val sessionA = SavedSession(
        profile = UserProfile(userId = 10L, nickname = "Alice"),
        credential = AuthCredential("token-a"),
    )

    @Test
    fun historyCap20OwnerIsolationAndColdRestartViaRoom() = runTest {
        withFileBackedDatabase { _, openDatabase ->
            val firstDb = openDatabase()
            try {
                val kv = RoomKeyValueStore(firstDb.keyValueDao())
                val store = NeteaseSearchStore(FakeSearchCatalogGateway(), kv, backgroundScope)
                store.activate(null)
                for (i in 1..25) {
                    store.recordHistory("guest-$i")
                }
                store.recordHistory("  guest-22  ")
                assertEquals(20, store.currentState.history.size)
                assertEquals("guest-22", store.currentState.history.first())

                store.activate(sessionA)
                assertTrue(store.currentState.history.isEmpty())
                store.recordHistory("alice-song")
                assertEquals(listOf("alice-song"), store.currentState.history)
                store.removeHistory("alice-song")
                assertTrue(store.currentState.history.isEmpty())
                store.recordHistory("alice-keep")
                store.close()
            } finally {
                firstDb.close()
            }

            val secondDb = openDatabase()
            try {
                val kv = RoomKeyValueStore(secondDb.keyValueDao())
                val reloaded = NeteaseSearchStore(FakeSearchCatalogGateway(), kv, backgroundScope)
                reloaded.activate(null)
                assertEquals(20, reloaded.currentState.history.size)
                assertEquals("guest-22", reloaded.currentState.history.first())
                reloaded.activate(sessionA)
                assertEquals(listOf("alice-keep"), reloaded.currentState.history)
                reloaded.close()
            } finally {
                secondDb.close()
            }
        }
    }

    @Test
    fun suggestionDebounceAndCancellationBySearch() = runTest {
        val gateway = FakeSearchCatalogGateway()
        val store = NeteaseSearchStore(gateway, InMemoryKeyValueStore(), backgroundScope, suggestionDebounceMs = 300L)
        store.activate(null)

        val firstSuggest = async { store.suggest("ka") }
        advanceTimeBy(100L)
        runCurrent()
        assertTrue(gateway.suggestionCalls.isEmpty())

        val secondSuggest = async { store.suggest("kaf") }
        advanceTimeBy(299L)
        runCurrent()
        assertTrue(gateway.suggestionCalls.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        firstSuggest.await()
        secondSuggest.await()
        assertEquals(listOf("kaf"), gateway.suggestionCalls)
        assertEquals(listOf("kaf-1"), store.currentState.suggestions.keywords)

        store.suggest("   ")
        assertTrue(store.currentState.suggestions.keywords.isEmpty())
        assertEquals(listOf("kaf"), gateway.suggestionCalls)

        val canceledBySearch = async { store.suggest("hello") }
        advanceTimeBy(150L)
        runCurrent()
        store.search("hello", SearchKind.SONG)
        canceledBySearch.await()
        assertEquals(listOf("kaf"), gateway.suggestionCalls)
        store.close()
    }

    @Test
    fun tabSwitchUsesCacheWhileQueryChangeInvalidatesCache() = runTest {
        val gateway = FakeSearchCatalogGateway()
        val store = NeteaseSearchStore(gateway, InMemoryKeyValueStore(), backgroundScope)
        store.activate(null)

        store.search("rock", SearchKind.SONG)
        store.search("rock", SearchKind.ALBUM)
        store.search("rock", SearchKind.SONG)
        assertEquals(2, gateway.searchCalls.size)

        store.search("jazz", SearchKind.SONG)
        store.search("rock", SearchKind.SONG)
        assertEquals(4, gateway.searchCalls.size)
        store.close()
    }

    @Test
    fun stagnantOffsetGuardStopsPaginationAndBlocksCombinedLoadMore() = runTest {
        val page1 = SearchPage(
            groups = listOf(SearchGroup(SearchKind.SONG, listOf(SearchResource(SearchKind.SONG, 1L, "One", "")), hasMore = true)),
            nextOffset = 20,
            hasMore = true,
        )
        val stagnantOffsetPage = SearchPage(
            groups = listOf(SearchGroup(SearchKind.SONG, listOf(SearchResource(SearchKind.SONG, 2L, "Two", "")), hasMore = true)),
            nextOffset = 20,
            hasMore = true,
        )
        val duplicateItemsPage = SearchPage(
            groups = listOf(SearchGroup(SearchKind.SONG, listOf(SearchResource(SearchKind.SONG, 1L, "One", "")), hasMore = true)),
            nextOffset = 40,
            hasMore = true,
        )
        val mergedStagnant = NeteaseSearchStore.mergePages(page1, stagnantOffsetPage)
        assertFalse(mergedStagnant.hasMore)
        assertEquals(2, mergedStagnant.groups.first().items.size)

        val mergedDuplicate = NeteaseSearchStore.mergePages(page1, duplicateItemsPage)
        assertFalse(mergedDuplicate.hasMore)
        assertEquals(1, mergedDuplicate.groups.first().items.size)

        val gateway = FakeSearchCatalogGateway().apply {
            searchHandler = { _, kind, offset, _ ->
                if (kind == SearchKind.COMBINED) {
                    SearchPage(listOf(SearchGroup(SearchKind.SONG, listOf(SearchResource(SearchKind.SONG, 1L, "One", "")), true)), 20, true)
                } else if (offset == 0) {
                    page1
                } else {
                    stagnantOffsetPage
                }
            }
        }
        val store = NeteaseSearchStore(gateway, InMemoryKeyValueStore(), backgroundScope)
        store.activate(null)

        store.search("mix", SearchKind.COMBINED)
        store.loadMore()
        assertEquals(1, gateway.searchCalls.size)

        store.search("mix", SearchKind.SONG)
        store.loadMore()
        assertTrue(store.currentState.page?.hasMore == false)
        store.loadMore()
        assertEquals(3, gateway.searchCalls.size)
        store.close()
    }

    @Test
    fun prefetchesUpToSearchResultArtworkLimit() = runTest {
        val artwork = RecordingArtworkCache()
        val items = (1..12).map { i ->
            SearchResource(SearchKind.SONG, i.toLong(), "S$i", "", artworkUrl = "https://p1.music.126.net/$i.jpg")
        }
        val gateway = FakeSearchCatalogGateway().apply {
            searchHandler = { _, kind, _, _ ->
                SearchPage(listOf(SearchGroup(kind, items, hasMore = false)), nextOffset = 12, hasMore = false)
            }
        }
        val store = NeteaseSearchStore(gateway, InMemoryKeyValueStore(), backgroundScope, artworkCache = artwork)
        store.activate(null)
        store.search("art", SearchKind.SONG)
        advanceUntilIdle()
        assertEquals(ArtworkPrefetchLimits.SEARCH_RESULTS, artwork.fetched.size)
        assertTrue(artwork.fetched.all { it.first == NeteaseSearchStore.PUBLIC_ARTWORK_SCOPE })
        store.close()
    }

    @Test
    fun sessionSwitchDrainsActiveTasksAndResetsState() = runTest {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val gateway = FakeSearchCatalogGateway().apply {
            searchHandler = { _, kind, _, _ ->
                started.complete(Unit)
                gate.await()
                SearchPage(listOf(SearchGroup(kind, emptyList(), false)), 0, false)
            }
        }
        val kv = InMemoryKeyValueStore()
        val store = NeteaseSearchStore(gateway, kv, backgroundScope)
        store.activate(null)
        val initialRevision = store.currentState.sessionRevision
        store.loadCategories()
        assertEquals(1, store.currentState.categories.size)

        val pendingSearch = async { store.search("slow", SearchKind.SONG) }
        started.await()
        store.activate(sessionA)
        pendingSearch.await()

        assertNotEquals(initialRevision, store.currentState.sessionRevision)
        assertEquals("10", store.currentState.sessionOwnerId)
        assertNull(store.currentState.request)
        assertNull(store.currentState.page)
        assertTrue(store.currentState.categories.isEmpty())
        assertFalse(store.currentState.isChangingSession)
        store.close()
    }
}
