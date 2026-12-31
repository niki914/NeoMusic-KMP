package com.niki914.neomusic.android

import android.content.Context
import com.niki914.neomusic.domain.gateway.AccountGateway
import com.niki914.neomusic.domain.gateway.CatalogGateway
import com.niki914.neomusic.domain.gateway.CredentialStore
import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.gateway.PlaybackGateway
import com.niki914.neomusic.domain.gateway.PlaylistWriteGateway
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.feature.account.AvatarLoaderPort
import com.niki914.neomusic.feature.account.NeteaseAccountStore
import com.niki914.neomusic.feature.account.RefreshableSessionPort
import com.niki914.neomusic.feature.account.SessionStorePort
import com.niki914.neomusic.feature.account.StartupAvatarPort
import com.niki914.neomusic.feature.artist.NeteaseArtistStore
import com.niki914.neomusic.feature.cache.AvatarSnapshotStore
import com.niki914.neomusic.feature.cache.DailyHistoryStore
import com.niki914.neomusic.feature.cache.NeteasePlaybackReportStore
import com.niki914.neomusic.feature.cache.OnlineAudioCacheStore
import com.niki914.neomusic.feature.download.AudioPostProcessor
import com.niki914.neomusic.feature.download.BoundedArtworkFetcher
import com.niki914.neomusic.feature.download.DownloadTransport
import com.niki914.neomusic.feature.download.NeteaseDownloadStore
import com.niki914.neomusic.feature.home.NeteaseHomeStore
import com.niki914.neomusic.feature.infra.ArtworkCachePort
import com.niki914.neomusic.feature.infra.FeatureClock
import com.niki914.neomusic.feature.infra.FeatureLogger
import com.niki914.neomusic.feature.infra.NetworkPathMonitor
import com.niki914.neomusic.feature.infra.NoopFeatureLogger
import com.niki914.neomusic.feature.infra.SystemFeatureClock
import com.niki914.neomusic.feature.music.NeteaseMusicStore
import com.niki914.neomusic.feature.persistence.KeyValueStore
import com.niki914.neomusic.feature.persistence.NeoMusicFeatureDatabase
import com.niki914.neomusic.feature.persistence.PageCacheNamespaces
import com.niki914.neomusic.feature.persistence.PlatformFileSystem
import com.niki914.neomusic.feature.persistence.RoomKeyValueStore
import com.niki914.neomusic.feature.persistence.RoomPageCacheStore
import com.niki914.neomusic.feature.persistence.createFeatureDatabase
import com.niki914.neomusic.feature.persistence.platformFileSystem
import com.niki914.neomusic.feature.search.NeteaseSearchStore
import com.niki914.neomusic.protocol.gateway.NeteaseAccountGateway
import com.niki914.neomusic.protocol.gateway.NeteaseCatalogGateway
import com.niki914.neomusic.protocol.gateway.NeteasePlaybackGateway
import com.niki914.neomusic.protocol.gateway.NeteasePlaylistWriteGateway
import com.niki914.neomusic.protocol.lyrics.AmllLyricsClient
import com.niki914.neomusic.protocol.lyrics.NeteaseLyricsGateway
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import com.niki914.neomusic.protocol.transport.createNeteaseHttpEngine
import com.niki914.neomusic.protocol.transport.createRawHttpEngine
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.atomic.AtomicBoolean

class NeoMusicAndroidRuntime private constructor(
    val paths: NeoMusicAndroidPaths,
    val database: NeoMusicFeatureDatabase,
    val pageCacheMusic: RoomPageCacheStore,
    val pageCacheHome: RoomPageCacheStore,
    val pageCacheArtistPages: RoomPageCacheStore,
    val pageCacheArtistPortraits: RoomPageCacheStore,
    val keyValueStore: KeyValueStore,
    val audioCacheStore: OnlineAudioCacheStore,
    val playbackReportStore: NeteasePlaybackReportStore,
    val dailyHistoryStore: DailyHistoryStore,
    val avatarSnapshotStore: AvatarSnapshotStore,
    val accountGateway: AccountGateway,
    val catalogGateway: CatalogGateway,
    val playbackGateway: PlaybackGateway,
    val playlistWriteGateway: PlaylistWriteGateway,
    val lyricsGateway: LyricsGateway,
    val amllLyricsCacheStore: AndroidAmllLyricsCacheStore,
    val accountStore: NeteaseAccountStore,
    val homeStore: NeteaseHomeStore,
    val artistStore: NeteaseArtistStore,
    val searchStore: NeteaseSearchStore,
    val musicStore: NeteaseMusicStore,
    val downloadStore: NeteaseDownloadStore,
    val networkPathMonitor: NetworkPathMonitor,
    val networkPathController: AndroidNetworkPathController?,
    private val neteaseLyricsGateway: NeteaseLyricsGateway,
    private val amllLyricsClient: AmllLyricsClient,
    private val httpClient: NeteaseHttpClient,
    private val neteaseEngine: HttpClientEngine,
    private val amllEngine: HttpClientEngine,
    private val scope: CoroutineScope,
) {

    private val closed = AtomicBoolean(false)

    val deviceId: String
        get() = httpClient.deviceId

    @Throws(Exception::class)
    suspend fun resolveLyricsWithFallback(
        trackId: Long,
        baseDocument: LyricDocument,
        neteaseTranslation: String = "",
        enabled: Boolean = true,
        cachedOnly: Boolean = false,
    ): LyricDocument = neteaseLyricsGateway.resolveLyricsWithFallback(
        trackId = trackId,
        baseDocument = baseDocument,
        neteaseTranslation = neteaseTranslation,
        enabled = enabled,
        cachedOnly = cachedOnly,
    )

    @Throws(Exception::class)
    suspend fun resetAmllTransientCooldown() {
        amllLyricsClient.resetTransientCooldown()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        accountStore.close()
        downloadStore.close()
        musicStore.close()
        homeStore.close()
        artistStore.close()
        searchStore.close()
        audioCacheStore.close()
        scope.cancel()
        networkPathController?.close()
        amllLyricsClient.close()
        amllEngine.close()
        httpClient.close()
        neteaseEngine.close()
        database.close()
    }

    companion object {

        fun create(
            context: Context,
            paths: NeoMusicAndroidPaths = NeoMusicAndroidPaths.default(context),
            credentialStore: CredentialStore = AndroidCredentialStore.create(context),
            artworkCache: ArtworkCachePort? = null,
            networkPathMonitor: NetworkPathMonitor? = null,
            downloadTransport: DownloadTransport = NoOpDownloadTransport,
            audioPostProcessor: AudioPostProcessor = NoOpAudioPostProcessor,
            artworkFetcher: BoundedArtworkFetcher? = null,
            avatarLoader: AvatarLoaderPort? = null,
            startupAvatar: StartupAvatarPort? = null,
            deviceId: String? = null,
            keyValueStore: KeyValueStore? = null,
            clock: FeatureClock = SystemFeatureClock,
            networkTypeDebounceMs: Long = NeteaseMusicStore.DEFAULT_NETWORK_TYPE_DEBOUNCE_MS,
            featureLogger: FeatureLogger = NoopFeatureLogger,
        ): NeoMusicAndroidRuntime {
            paths.ensureParentDirectories()
            val appContext = context.applicationContext
            val database = createFeatureDatabase(appContext, paths.databaseName)
            val pathController = if (networkPathMonitor == null) {
                AndroidNetworkPathController(appContext)
            } else {
                null
            }
            return build(
                paths = paths,
                database = database,
                credentialStore = credentialStore,
                neteaseEngine = createNeteaseHttpEngine(),
                amllEngine = createRawHttpEngine(),
                fileSystemFactory = { dir -> platformFileSystem(dir) },
                networkPathMonitor = networkPathMonitor ?: checkNotNull(pathController),
                downloadTransport = downloadTransport,
                audioPostProcessor = audioPostProcessor,
                artworkCache = artworkCache,
                artworkFetcher = artworkFetcher,
                avatarLoader = avatarLoader,
                startupAvatar = startupAvatar,
                deviceId = deviceId,
                keyValueStore = keyValueStore,
                clock = clock,
                networkTypeDebounceMs = networkTypeDebounceMs,
                featureLogger = featureLogger,
            )
        }

        internal fun createForTesting(
            paths: NeoMusicAndroidPaths,
            database: NeoMusicFeatureDatabase,
            credentialStore: CredentialStore,
            neteaseEngine: HttpClientEngine,
            amllEngine: HttpClientEngine,
            fileSystemFactory: (String) -> PlatformFileSystem,
            networkPathMonitor: NetworkPathMonitor = AndroidNetworkPathController.manual(),
            downloadTransport: DownloadTransport = NoOpDownloadTransport,
            audioPostProcessor: AudioPostProcessor = NoOpAudioPostProcessor,
            deviceId: String? = null,
            keyValueStore: KeyValueStore? = null,
            clock: FeatureClock = SystemFeatureClock,
            networkTypeDebounceMs: Long = NeteaseMusicStore.DEFAULT_NETWORK_TYPE_DEBOUNCE_MS,
            featureLogger: FeatureLogger = NoopFeatureLogger,
        ): NeoMusicAndroidRuntime = build(
            paths = paths,
            database = database,
            credentialStore = credentialStore,
            neteaseEngine = neteaseEngine,
            amllEngine = amllEngine,
            fileSystemFactory = fileSystemFactory,
            networkPathMonitor = networkPathMonitor,
            downloadTransport = downloadTransport,
            audioPostProcessor = audioPostProcessor,
            artworkCache = null,
            artworkFetcher = null,
            avatarLoader = null,
            startupAvatar = null,
            deviceId = deviceId,
            keyValueStore = keyValueStore,
            clock = clock,
            networkTypeDebounceMs = networkTypeDebounceMs,
            featureLogger = featureLogger,
        )

        private fun build(
            paths: NeoMusicAndroidPaths,
            database: NeoMusicFeatureDatabase,
            credentialStore: CredentialStore,
            neteaseEngine: HttpClientEngine,
            amllEngine: HttpClientEngine,
            fileSystemFactory: (String) -> PlatformFileSystem,
            networkPathMonitor: NetworkPathMonitor,
            downloadTransport: DownloadTransport,
            audioPostProcessor: AudioPostProcessor,
            artworkCache: ArtworkCachePort?,
            artworkFetcher: BoundedArtworkFetcher?,
            avatarLoader: AvatarLoaderPort?,
            startupAvatar: StartupAvatarPort?,
            deviceId: String?,
            keyValueStore: KeyValueStore?,
            clock: FeatureClock,
            networkTypeDebounceMs: Long,
            featureLogger: FeatureLogger,
        ): NeoMusicAndroidRuntime {
            paths.ensureParentDirectories()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val pageDao = database.pageCacheDao()
            val pageCacheMusic = RoomPageCacheStore(pageDao, PageCacheNamespaces.MUSIC, clockMillis = clock::nowEpochMillis)
            val pageCacheHome = RoomPageCacheStore(pageDao, PageCacheNamespaces.HOME, clockMillis = clock::nowEpochMillis)
            val pageCacheArtistPages = RoomPageCacheStore(pageDao, PageCacheNamespaces.ARTISTS_PAGES, clockMillis = clock::nowEpochMillis)
            val pageCacheArtistPortraits = RoomPageCacheStore(pageDao, PageCacheNamespaces.ARTISTS_PORTRAITS, clockMillis = clock::nowEpochMillis)
            val resolvedKeyValueStore = keyValueStore ?: RoomKeyValueStore(database.keyValueDao(), clockMillis = clock::nowEpochMillis)

            val audioCacheStore = OnlineAudioCacheStore(
                fs = fileSystemFactory(paths.audioCacheDir),
                preferences = resolvedKeyValueStore,
                scope = scope,
                clock = clock,
            )
            val playbackReportStore = NeteasePlaybackReportStore(
                fs = fileSystemFactory(paths.playbackReportsDir),
                clock = clock,
            )
            val dailyHistoryBaseDir = paths.dailyHistoryDir.removeSuffix("/DailyHistory").ifEmpty { paths.rootDir }
            val dailyHistoryStore = DailyHistoryStore(fileSystemFactory(dailyHistoryBaseDir))
            val avatarSnapshotStore = AvatarSnapshotStore(fileSystemFactory(paths.avatarDir))

            val httpClient = NeteaseHttpClient(
                engine = neteaseEngine,
                deviceIdProvider = resolveAndroidDeviceIdProvider(deviceId),
                clockMillis = clock::nowEpochMillis,
            )
            val accountGateway = NeteaseAccountGateway(httpClient)
            val catalogGateway = NeteaseCatalogGateway(httpClient, clockMillis = clock::nowEpochMillis)
            val playbackGateway = NeteasePlaybackGateway(httpClient, clockMillis = clock::nowEpochMillis)
            val playlistWriteGateway = NeteasePlaylistWriteGateway(httpClient, clockMillis = clock::nowEpochMillis)

            val amllCacheStore = AndroidAmllLyricsCacheStore(
                cacheDir = paths.amllLyricsDir,
                fileSystem = fileSystemFactory(paths.amllLyricsDir),
            )
            val amllClient = AmllLyricsClient(
                engine = amllEngine,
                cacheStore = amllCacheStore,
                clockMillis = clock::nowEpochMillis,
            )
            val lyricsGateway = NeteaseLyricsGateway(httpClient, providers = listOf(amllClient))

            val musicStore = NeteaseMusicStore(
                catalogGateway = catalogGateway,
                playlistWriteGateway = playlistWriteGateway,
                playbackGateway = playbackGateway,
                lyricsGateway = lyricsGateway,
                pageCache = pageCacheMusic,
                preferences = resolvedKeyValueStore,
                scope = scope,
                onlineAudioCacheStore = audioCacheStore,
                playbackReportStore = playbackReportStore,
                artworkCache = artworkCache,
                networkPathMonitor = networkPathMonitor,
                clock = clock,
                networkTypeDebounceMs = networkTypeDebounceMs,
            )
            val homeStore = NeteaseHomeStore(
                catalogGateway = catalogGateway,
                pageCache = pageCacheHome,
                scope = scope,
                dailyHistoryStore = dailyHistoryStore,
                artworkCache = artworkCache,
                clock = clock,
            )
            val artistStore = NeteaseArtistStore(
                catalogGateway = catalogGateway,
                playlistWriteGateway = playlistWriteGateway,
                pageCache = pageCacheArtistPages,
                portraitCache = pageCacheArtistPortraits,
                scope = scope,
                artworkCache = artworkCache,
                clock = clock,
            )
            val searchStore = NeteaseSearchStore(
                catalogGateway = catalogGateway,
                keyValueStore = resolvedKeyValueStore,
                scope = scope,
                artworkCache = artworkCache,
            )
            val downloadStore = NeteaseDownloadStore(
                playbackGateway = playbackGateway,
                catalogGateway = catalogGateway,
                lyricsGateway = lyricsGateway,
                downloadFs = fileSystemFactory(paths.downloadsDir),
                musicFs = fileSystemFactory(paths.musicDir),
                preferences = resolvedKeyValueStore,
                transport = downloadTransport,
                postProcessor = audioPostProcessor,
                artworkFetcher = artworkFetcher,
                scope = scope,
                clock = clock,
                featureLogger = featureLogger,
            )
            val artistSessionPort = object : RefreshableSessionPort {
                override suspend fun activate(session: SavedSession?, refresh: Boolean) =
                    artistStore.activate(session, refresh)

                override suspend fun refreshAfterLogin() = artistStore.refreshAfterLogin()

                override fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) =
                    artistStore.setOnAuthenticationRequired(handler)
            }
            val searchSessionPort = object : SessionStorePort {
                override suspend fun activate(session: SavedSession?, refresh: Boolean) =
                    searchStore.activate(session, refresh)

                override fun setOnAuthenticationRequired(handler: (suspend () -> Unit)?) =
                    searchStore.setOnAuthenticationRequired(handler)
            }
            val accountStore = NeteaseAccountStore(
                accountGateway = accountGateway,
                credentialStore = credentialStore,
                scope = scope,
                music = musicStore,
                home = homeStore,
                artists = artistSessionPort,
                downloads = downloadStore,
                search = searchSessionPort,
                avatarLoader = avatarLoader,
                startupAvatarPort = startupAvatar ?: SnapshotBackedStartupAvatarPort(avatarSnapshotStore),
            )

            return NeoMusicAndroidRuntime(
                paths = paths,
                database = database,
                pageCacheMusic = pageCacheMusic,
                pageCacheHome = pageCacheHome,
                pageCacheArtistPages = pageCacheArtistPages,
                pageCacheArtistPortraits = pageCacheArtistPortraits,
                keyValueStore = resolvedKeyValueStore,
                audioCacheStore = audioCacheStore,
                playbackReportStore = playbackReportStore,
                dailyHistoryStore = dailyHistoryStore,
                avatarSnapshotStore = avatarSnapshotStore,
                accountGateway = accountGateway,
                catalogGateway = catalogGateway,
                playbackGateway = playbackGateway,
                playlistWriteGateway = playlistWriteGateway,
                lyricsGateway = lyricsGateway,
                amllLyricsCacheStore = amllCacheStore,
                accountStore = accountStore,
                homeStore = homeStore,
                artistStore = artistStore,
                searchStore = searchStore,
                musicStore = musicStore,
                downloadStore = downloadStore,
                networkPathMonitor = networkPathMonitor,
                networkPathController = networkPathMonitor as? AndroidNetworkPathController,
                neteaseLyricsGateway = lyricsGateway,
                amllLyricsClient = amllClient,
                httpClient = httpClient,
                neteaseEngine = neteaseEngine,
                amllEngine = amllEngine,
                scope = scope,
            )
        }
    }
}
