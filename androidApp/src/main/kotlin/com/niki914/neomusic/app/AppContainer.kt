package com.niki914.neomusic.app

import android.content.Context
import com.niki914.neomusic.android.AndroidCredentialStore
import com.niki914.neomusic.android.NeoMusicAndroidPaths
import com.niki914.neomusic.android.NeoMusicAndroidRuntime
import com.niki914.neomusic.data.LibrarySortPreferences
import com.niki914.neomusic.data.PlayQueueStore
import com.niki914.neomusic.data.PlaybackPreferencesStore
import com.niki914.neomusic.data.PlaybackStore
import com.niki914.neomusic.data.PlayerUiPreferences
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.detail.ArtistShelfSection
import com.niki914.neomusic.detail.ArtistShelfViewModel
import com.niki914.neomusic.detail.CollectionViewModel
import com.niki914.neomusic.detail.DisplayPageViewModel
import com.niki914.neomusic.home.HomeViewModel
import com.niki914.neomusic.library.LibraryViewModel
import com.niki914.neomusic.login.QrLoginViewModel
import com.niki914.neomusic.lyrics.data.KmpLyricsRepository
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.playback.AudioAnalysisStore
import com.niki914.neomusic.playback.FourChannelSingAudioProcessor
import com.niki914.neomusic.playback.KmpAccompanimentStreamResolver
import com.niki914.neomusic.playback.KmpInfiniteContinuationSource
import com.niki914.neomusic.playback.KmpPlaybackReportBridge
import com.niki914.neomusic.playback.KmpSongStreamResolver
import com.niki914.neomusic.playback.PcmBeatAudioProcessor
import com.niki914.neomusic.playback.PlaybackAudioCache
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerLikeViewModel
import com.niki914.neomusic.playback.SingController
import com.niki914.neomusic.playback.SingTrackKey
import com.niki914.neomusic.playback.PlayerUiController
import com.niki914.neomusic.playback.SleepTimer
import com.niki914.neomusic.search.SearchViewModel
import com.niki914.neomusic.settings.CacheManager
import com.niki914.neomusic.settings.CacheViewModel
import com.niki914.neomusic.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File

class AppContainer private constructor(context: Context) {

    private val appContext = context.applicationContext

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val credentialStore: AndroidCredentialStore = AndroidCredentialStore.create(appContext)

    val runtime: NeoMusicAndroidRuntime = NeoMusicAndroidRuntime.create(
        appContext,
        credentialStore = credentialStore,
    )

    val playbackStore: PlaybackStore = PlaybackStore(appContext, appScope)

    val queueStore: PlayQueueStore = PlayQueueStore(playbackStore::save)

    val preferencesStore: PlaybackPreferencesStore =
        PlaybackPreferencesStore(runtime.musicStore.state, appScope)

    val playerUiPreferences: PlayerUiPreferences = PlayerUiPreferences(appContext)

    val librarySortPreferences: LibrarySortPreferences = LibrarySortPreferences(appContext)

    val playerUiController: PlayerUiController = PlayerUiController()

    val audioAnalysisStore: AudioAnalysisStore = AudioAnalysisStore()

    val pcmBeatAudioProcessor: PcmBeatAudioProcessor = PcmBeatAudioProcessor(audioAnalysisStore)

    val fourChannelSingAudioProcessor: FourChannelSingAudioProcessor = FourChannelSingAudioProcessor()

    val lyricsRepository: KmpLyricsRepository = KmpLyricsRepository(
        lyricsGateway = runtime.lyricsGateway,
        resolveWithFallback = { id, base, translation ->
            runtime.resolveLyricsWithFallback(id, base, translation)
        },
        credentialProvider = { credentialStore.read()?.credential },
        scope = appScope,
    )

    internal val audioCache: PlaybackAudioCache = PlaybackAudioCache(
        appContext,
        appScope,
        ownerProvider = { runtime.accountStore.state.value.profile?.userId ?: 0L },
        preferences = preferencesStore,
        streamResolver = KmpSongStreamResolver(runtime.musicStore),
        accompanimentResolver = KmpAccompanimentStreamResolver(runtime.musicStore),
    )

    val sleepTimer: SleepTimer = SleepTimer(android.os.SystemClock::elapsedRealtime)

    val reportBridge: KmpPlaybackReportBridge = KmpPlaybackReportBridge(runtime.musicStore)

    val infiniteSource: KmpInfiniteContinuationSource =
        KmpInfiniteContinuationSource(runtime, credentialStore)

    val playbackConnection: PlaybackConnection = PlaybackConnection(
        appContext,
        appScope,
        queueStore,
        playbackStore,
        preferencesStore,
        infiniteSource,
        runtime.accountStore,
    )

    val singController: SingController = SingController(
        scope = appScope,
        processor = fourChannelSingAudioProcessor,
        probeAccompaniment = { trackId ->
            try {
                runtime.musicStore.accompanimentStream(trackId) != null
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) { // githooks:ignore bare-catch
                null
            }
        },
        trackKeys = playbackConnection.state.map { state ->
            state.song?.let { SingTrackKey(it.id, it.queueEntryUid) }
        },
        userIds = runtime.accountStore.state.map { it.profile?.userId },
        playback = playbackConnection,
    )

    val playerLikeViewModel: PlayerLikeViewModel = PlayerLikeViewModel(
        musicStore = runtime.musicStore,
        accountStore = runtime.accountStore,
        connection = playbackConnection,
        scope = appScope,
    )

    val coverPalette: CoverPalette = CoverPalette(appContext, appScope)

    val homeViewModel: HomeViewModel = HomeViewModel(
        homeStore = runtime.homeStore,
        accountStore = runtime.accountStore,
        playbackConnection = playbackConnection,
        scope = appScope,
    )

    val searchViewModel: SearchViewModel = SearchViewModel(
        searchStore = runtime.searchStore,
        playbackConnection = playbackConnection,
        scope = appScope,
    )

    val libraryViewModel: LibraryViewModel = LibraryViewModel(
        accountStore = runtime.accountStore,
        musicStore = runtime.musicStore,
        artistStore = runtime.artistStore,
        sortPreferences = librarySortPreferences,
        scope = appScope,
    )

    val cacheManager: CacheManager = CacheManager(
        context = appContext,
        audio = audioCache,
        lyricsDir = File(NeoMusicAndroidPaths.default(appContext).amllLyricsDir),
    )

    val cacheViewModel: CacheViewModel = CacheViewModel(cacheManager)

    val settingsViewModel: SettingsViewModel = SettingsViewModel(
        accountStore = runtime.accountStore,
        musicStore = runtime.musicStore,
        playbackPreferencesStore = preferencesStore,
        uiPreferences = playerUiPreferences,
        scope = appScope,
    )

    val qrLoginViewModel: QrLoginViewModel = QrLoginViewModel(
        accountStore = runtime.accountStore,
        scope = appScope,
    )

    fun createCollectionViewModel(
        kind: CollectionKind,
        id: Long,
        titleHint: String = "",
    ): CollectionViewModel = CollectionViewModel(
        musicStore = runtime.musicStore,
        artistStore = runtime.artistStore,
        accountStore = runtime.accountStore,
        catalogGateway = runtime.catalogGateway,
        credentialProvider = { runBlocking { credentialStore.read()?.credential } },
        kind = kind,
        id = id,
        titleHint = titleHint,
        scope = appScope,
    )

    fun createDisplayPageViewModel(
        pageKey: String,
        titleHint: String = "",
    ): DisplayPageViewModel = DisplayPageViewModel(
        homeStore = runtime.homeStore,
        pageKey = pageKey,
        titleHint = titleHint,
        scope = appScope,
    )

    fun createArtistShelfViewModel(
        artistId: Long,
        section: ArtistShelfSection,
    ): ArtistShelfViewModel = ArtistShelfViewModel(
        artistStore = runtime.artistStore,
        artistId = artistId,
        section = section,
        scope = appScope,
    )

    init {
        appScope.launch {
            try {
                runtime.musicStore.loadPreferences()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) { // githooks:ignore bare-catch
            }
            try {
                runtime.accountStore.restore()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) { // githooks:ignore bare-catch
            }
        }
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) { // githooks:ignore monitor-lock
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
    }
}
