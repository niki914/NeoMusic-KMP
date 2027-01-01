package com.niki914.neomusic.home

import androidx.lifecycle.ViewModel
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeQuickActionResult
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import com.niki914.neomusic.feature.home.HomeEffect
import com.niki914.neomusic.feature.home.HomeIntent
import com.niki914.neomusic.feature.home.HomeRetrySource
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.feature.home.HomeSelectors
import com.niki914.neomusic.feature.home.NeteaseHomeStore
import com.niki914.neomusic.feature.home.heroCards
import com.niki914.neomusic.mapper.toCirroDisplayBlocks
import com.niki914.neomusic.mapper.toCirroMemoryPlaylists
import com.niki914.neomusic.mapper.toCirroSession
import com.niki914.neomusic.mapper.toCirroSong
import com.niki914.neomusic.playback.PlaybackConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

sealed interface Section<out T> {
    data object Loading : Section<Nothing>
    data class Ready<T>(val data: T) : Section<T>
    data class Failed(val message: String) : Section<Nothing>
}

@Suppress("UNCHECKED_CAST")
val <T> Section<T>.dataOrNull: T?
    get() = (this as? Section.Ready<T>)?.data

data class EntryDetail(
    val covers: List<String> = emptyList(),
    val artists: List<String> = emptyList(),
)

data class ShelfCard(
    val id: Long,
    val title: String,
    val covers: List<String> = emptyList(),
    val subtitle: String? = null,
    val explicit: Boolean = false,
    val kind: CollectionKind = CollectionKind.PLAYLIST,
)

data class StylePicks(
    val title: String,
    val columns: List<List<Song>>,
) {
    val songs: List<Song> get() = columns.flatten()
}

data class HomeUiState(
    val session: Session = Session.Unknown,
    val restored: Boolean = false,
    val isRefreshing: Boolean = false,
    val heroCards: List<HomeCard> = emptyList(),
    val memoryShelf: MemoryShelf? = null,
    val shelves: List<HomeShelfItem> = emptyList(),
    val error: String? = null,
    val isEmpty: Boolean = true,
)

class HomeViewModel(
    private val homeStateFlow: StateFlow<HomeState>,
    private val accountStateFlow: StateFlow<AccountState>,
    private val dispatchHome: (HomeIntent) -> Unit,
    private val homeEffects: SharedFlow<HomeEffect>,
    private val performQuickActionRequest: suspend (HomeQuickAction) -> HomeQuickActionResult,
    private val performSimilarArtistStationRequest: suspend (String, List<Long>) -> List<Track>,
    private val performSimilarSongStationRequest: suspend (String, List<Long>) -> List<Track>,
    private val playlistTracksRequest: suspend (Long) -> List<Track>,
    private val playSongsRequest: (List<Song>, Int, QueueSource?) -> Unit,
    private val scope: CoroutineScope,
) : ViewModel() {

    constructor(
        homeStore: NeteaseHomeStore,
        accountStore: NeteaseAccountStore,
        playbackConnection: PlaybackConnection,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ) : this(
        homeStateFlow = homeStore.state,
        accountStateFlow = accountStore.state,
        dispatchHome = { homeStore.dispatch(it) },
        homeEffects = homeStore.effects,
        performQuickActionRequest = { homeStore.performQuickAction(it) },
        performSimilarArtistStationRequest = { cardId, ids ->
            homeStore.performSimilarArtistStation(cardId, ids)
        },
        performSimilarSongStationRequest = { cardId, ids ->
            homeStore.performSimilarSongStation(cardId, ids)
        },
        playlistTracksRequest = { id -> homeStore.detail(id).tracks },
        playSongsRequest = { songs, index, source ->
            playbackConnection.playSongs(songs, index, source)
        },
        scope = scope,
    )

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _authRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val authRequired: SharedFlow<Unit> = _authRequired.asSharedFlow()

    init {
        scope.launch {
            combine(homeStateFlow, accountStateFlow) { home, account ->
                project(home, account)
            }.collect { _uiState.value = it }
        }
        scope.launch {
            homeEffects.collect { effect ->
                if (effect is HomeEffect.ActionFailed) {
                    _messages.tryEmit(effect.message.takeIf { it.isNotBlank() } ?: "操作失败，请重试")
                }
            }
        }
    }

    fun refresh() {
        dispatchHome(HomeIntent.Refresh(force = true))
    }

    fun retry() {
        dispatchHome(HomeIntent.Retry(HomeRetrySource.FEED))
    }

    fun retryBlock(code: String) {
        dispatchHome(HomeIntent.Retry(retrySourceForCode(code)))
    }

    fun playSongs(songs: List<Song>, startIndex: Int, source: QueueSource?) {
        if (songs.isEmpty()) return
        playSongsRequest(songs, startIndex.coerceIn(songs.indices), source)
    }

    fun triggerQuickAction(actionKey: String) {
        scope.launch {
            try {
                val tracks = resolveQuickActionTracks(actionKey)
                if (tracks.isEmpty()) {
                    _messages.tryEmit("暂时没有可播放的歌曲")
                    return@launch
                }
                val title = quickActionTitle(actionKey)
                playSongsRequest(tracks.map { it.toCirroSong() }, 0, QueueSource(title = title))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) { // githooks:ignore bare-catch quick-action failures surface as messages
                if (error is DomainError.AuthenticationRequired ||
                    error.message?.equals("Login required", ignoreCase = true) == true
                ) {
                    _authRequired.tryEmit(Unit)
                } else {
                    _messages.tryEmit(error.message?.takeIf { it.isNotBlank() } ?: "操作失败，请重试")
                }
            }
        }
    }

    private fun quickActionTitle(actionKey: String): String =
        uiState.value.heroCards.firstOrNull {
            (it.action as? HomeCardAction.QuickAction)?.actionKey == actionKey
        }?.let { (it.action as HomeCardAction.QuickAction).title }
            ?: "快捷播放"

    private suspend fun resolveQuickActionTracks(actionKey: String): List<Track> {
        if (actionKey.startsWith(SimilarArtistPrefix)) {
            val (cardId, ids) = parseStationKey(actionKey.removePrefix(SimilarArtistPrefix))
            return performSimilarArtistStationRequest(cardId, ids)
        }
        if (actionKey.startsWith(SimilarSongPrefix)) {
            val (cardId, ids) = parseStationKey(actionKey.removePrefix(SimilarSongPrefix))
            return performSimilarSongStationRequest(cardId, ids)
        }
        val action = HomeQuickAction.entries.firstOrNull {
            it.name == actionKey.removePrefix(QuickPrefix)
        } ?: return emptyList()
        return when (val result = performQuickActionRequest(action)) {
            is HomeQuickActionResult.Daily -> result.snapshot.tracks
            is HomeQuickActionResult.StyleDaily -> result.snapshot.tracks
            is HomeQuickActionResult.Tracks -> result.tracks
            is HomeQuickActionResult.PlaylistItem -> playlistTracksRequest(result.playlist.id)
            is HomeQuickActionResult.Roaming -> {
                dispatchHome(HomeIntent.ConsumeRoamingBatch(result.id))
                result.tracks
            }
        }
    }

    private fun project(home: HomeState, account: AccountState): HomeUiState {
        val heroes = home.heroCards.mapNotNull { home.toUiHomeCard(it) }
        val shelves = buildList<HomeShelfItem> {
            addAll(
                home.toCirroDisplayBlocks().mapNotNull { block ->
                    if (block.columns.isNotEmpty()) {
                        SongShelf(
                            header = HomeSectionHeader(block.title),
                            content = Section.Ready(StylePicks(block.title, block.columns)),
                            code = block.code,
                        )
                    } else {
                        val cards = block.playlists.map { playlist ->
                            ShelfCard(
                                id = playlist.id,
                                title = playlist.name,
                                covers = playlist.cover.takeIf { it.isNotEmpty() }?.let(::listOf).orEmpty(),
                                subtitle = playlist.creator.takeIf { it.isNotEmpty() },
                                kind = CollectionKind.PLAYLIST,
                            )
                        } + block.collections.map { collection ->
                            ShelfCard(
                                id = collection.id,
                                title = collection.title,
                                covers = collection.cover.takeIf { it.isNotEmpty() }?.let(::listOf).orEmpty(),
                                subtitle = collection.author.takeIf { it.isNotEmpty() },
                                explicit = collection.explicit,
                                kind = collection.kind,
                            )
                        }
                        if (cards.isEmpty()) {
                            null
                        } else {
                            CoverShelf(
                                header = HomeSectionHeader(block.title),
                                content = Section.Ready(cards),
                                kind = cards.first().kind,
                                showSubtitle = cards.any { !it.subtitle.isNullOrEmpty() },
                                code = block.code,
                            )
                        }
                    }
                },
            )
            fun addFailedShelfIfMissing(error: String?, title: String, code: String, kind: CollectionKind) {
                if (!error.isNullOrBlank() && none { it.code == code }) {
                    add(
                        CoverShelf(
                            header = HomeSectionHeader(title),
                            content = Section.Failed(error),
                            kind = kind,
                            showSubtitle = false,
                            code = code,
                        ),
                    )
                }
            }
            addFailedShelfIfMissing(home.chartsError, "排行榜", "HOMEPAGE_BLOCK_TOPLIST", CollectionKind.PLAYLIST)
            addFailedShelfIfMissing(home.followedReleasesError, "关注艺人新作", "HOMEPAGE_BLOCK_OLD_SUBSCRIBE_ARTIST_NEW", CollectionKind.ALBUM)
            addFailedShelfIfMissing(home.newSongsError, "新歌速递", "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG_ALBUM", CollectionKind.ALBUM)
        }
        val memory = home.toCirroMemoryPlaylists()
        val memoryCards = memory.playlists.mapNotNull { it.toHomeCard() }
        val memoryShelf = if (memoryCards.isEmpty()) {
            null
        } else {
            MemoryShelf(
                header = HomeSectionHeader(memory.title),
                content = Section.Ready(memoryCards),
            )
        }
        val error = listOf(
            home.feedError,
            home.recommendationsError,
            home.chartsError,
            home.followedReleasesError,
            home.newSongsError,
            home.dailyError,
            home.styleDailyError,
        ).firstOrNull { !it.isNullOrEmpty() }
        return HomeUiState(
            session = account.toCirroSession(),
            restored = home.restored,
            isRefreshing = home.refreshingSources.isNotEmpty(),
            heroCards = heroes,
            memoryShelf = memoryShelf,
            shelves = shelves,
            error = error,
            isEmpty = heroes.isEmpty() && shelves.isEmpty() && memoryShelf == null,
        )
    }

    private fun HomeState.toUiHomeCard(card: HomeHeroCard): HomeCard? {
        val badgeCovers = card.artists.orEmpty().mapNotNull { it.artworkUrl?.takeIf { url -> url.isNotEmpty() } }
        val badgeNames = card.artists.orEmpty().map { it.name }.filter { it.isNotBlank() }
        return when (card.kind) {
            HomeHeroCardKind.PLACEHOLDER -> null
            HomeHeroCardKind.DAILY_SONGS -> {
                val tracks = daily?.tracks.orEmpty()
                quickActionCard(
                    key = "hero:${card.id}",
                    actionKey = QuickPrefix + HomeQuickAction.DAILY_SONGS.name,
                    title = card.title,
                    eyebrow = card.eyebrow,
                    subtitle = card.subtitle,
                    covers = coverCandidates(tracks, card.artworkUrl),
                )
            }
            HomeHeroCardKind.STYLE_DAILY_SONGS -> {
                val tracks = styleDaily?.tracks.orEmpty()
                quickActionCard(
                    key = "hero:${card.id}",
                    actionKey = QuickPrefix + HomeQuickAction.STYLE_DAILY_SONGS.name,
                    title = card.title,
                    eyebrow = card.eyebrow,
                    subtitle = card.subtitle,
                    covers = coverCandidates(tracks, card.artworkUrl),
                )
            }
            HomeHeroCardKind.HEART_MODE -> quickActionCard(
                key = "hero:${card.id}",
                actionKey = QuickPrefix + HomeQuickAction.HEART_MODE.name,
                title = card.title,
                eyebrow = card.eyebrow,
                subtitle = card.subtitle,
                covers = listOfNotNull(card.seedTrack?.artworkUrl?.takeIf { it.isNotEmpty() }, card.artworkUrl) + badgeCovers,
            )
            HomeHeroCardKind.PRIVATE_ROAMING -> quickActionCard(
                key = "hero:${card.id}",
                actionKey = QuickPrefix + HomeQuickAction.PRIVATE_ROAMING.name,
                title = card.title,
                eyebrow = card.eyebrow,
                subtitle = card.subtitle,
                covers = listOfNotNull(card.seedTrack?.artworkUrl?.takeIf { it.isNotEmpty() }, card.artworkUrl) + badgeCovers,
            )
            HomeHeroCardKind.PLAYLIST -> {
                val id = card.resourceId.toLongOrNull()?.takeIf { it > 0L } ?: return null
                val tracks = cachedDetails[id]?.tracks.orEmpty()
                val artists = HomeSelectors.uniqueArtistNames(tracks).ifEmpty { badgeNames }
                entryCard(
                    title = card.title,
                    kind = CollectionKind.PLAYLIST,
                    id = id,
                    detail = Section.Ready(
                        EntryDetail(
                            covers = coverCandidates(tracks, card.artworkUrl),
                            artists = artists,
                        )
                    ),
                )
            }
            HomeHeroCardKind.SIMILAR_ARTIST -> {
                val ids = card.parsedResourceIds.ifEmpty {
                    card.artists.orEmpty().map { it.id }.filter { it > 0L }
                }
                quickActionCard(
                    key = "hero:${card.id}",
                    actionKey = SimilarArtistPrefix + card.id + ":" + ids.joinToString(","),
                    title = card.title,
                    eyebrow = card.eyebrow,
                    subtitle = card.subtitle,
                    covers = badgeCovers.ifEmpty { listOfNotNull(card.artworkUrl) },
                )
            }
            HomeHeroCardKind.SIMILAR_SONG -> {
                val ids = card.parsedResourceIds.ifEmpty {
                    listOfNotNull(card.seedTrackId?.takeIf { it > 0L })
                }
                quickActionCard(
                    key = "hero:${card.id}",
                    actionKey = SimilarSongPrefix + card.id + ":" + ids.joinToString(","),
                    title = card.title,
                    eyebrow = card.eyebrow,
                    subtitle = card.subtitle,
                    covers = listOfNotNull(
                        card.seedTrack?.artworkUrl?.takeIf { it.isNotEmpty() },
                        card.artworkUrl,
                    ) + badgeCovers,
                )
            }
        }
    }

    private companion object {
        const val QuickPrefix = "quick:"
        const val SimilarArtistPrefix = "similarArtist:"
        const val SimilarSongPrefix = "similarSong:"
    }
}

private fun coverCandidates(tracks: List<Track>, fallback: String?): List<String> =
    (tracks.take(5).mapNotNull { it.artworkUrl } + listOfNotNull(fallback))
        .filter { it.isNotEmpty() }
        .distinct()

private fun parseStationKey(rest: String): Pair<String, List<Long>> {
    val cardId = rest.substringBeforeLast(":", "")
    val ids = rest.substringAfterLast(":", "")
        .split(',')
        .mapNotNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0L } }
    return cardId to ids
}

private fun retrySourceForCode(code: String): HomeRetrySource {
    val upper = code.uppercase()
    return when {
        upper.contains("TOPLIST") || upper.contains("RANK") || upper.contains("CHART") ->
            HomeRetrySource.CHARTS
        upper.contains("SUBSCRIBE_ARTIST") || upper.contains("FOLLOWED") ->
            HomeRetrySource.FOLLOWED_RELEASES
        upper.contains("NEW_ALBUM_NEW_SONG") || upper.contains("NEW_SONG") || upper.contains("NEW_RELEASE") ->
            HomeRetrySource.NEW_SONGS
        upper.contains("PLAYLIST_RCMD") || upper.contains("MGC_PLAYLIST") || upper.contains("RECOMMEND") ->
            HomeRetrySource.RECOMMENDATIONS
        else -> HomeRetrySource.FEED
    }
}
