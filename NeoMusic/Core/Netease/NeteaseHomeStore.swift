import Foundation
@preconcurrency import NeoMusicCore
import Observation

@MainActor @Observable
final class NeteaseHomeStore {
    enum RetrySource: String, CaseIterable, Hashable, Sendable {
        case feed, recommendations, charts, followedReleases, newSongs

        internal init(kmp: HomeRetrySource) {
            switch kmp {
            case .feed: self = .feed
            case .recommendations: self = .recommendations
            case .charts: self = .charts
            case .followedReleases: self = .followedReleases
            case .newSongs: self = .newSongs
            }
        }

        internal func toKmp() -> HomeRetrySource {
            switch self {
            case .feed: .feed
            case .recommendations: .recommendations
            case .charts: .charts
            case .followedReleases: .followedReleases
            case .newSongs: .newSongs
            }
        }
    }

    struct HeroReleaseCandidate: Equatable, Sendable {
        let resource: NeteaseHomeFeed.Resource
        let isFollowedArtist: Bool

        internal init(kmp: NeoMusicCore.HeroReleaseCandidate) {
            self.resource = NeteaseHomeFeed.Resource(kmp: kmp.resource)
            self.isFollowedArtist = kmp.isFollowedArtist
        }
    }

    var userID: Int64?
    var recommendations: [NeteaseMusicPlaylist] = []
    var feed: NeteaseHomeFeed?
    var feedError: String?
    var charts: NeteaseHomeFeed.Block?
    var followedReleases: NeteaseHomeFeed.Block?
    var chartsError: String?
    var followedReleasesError: String?
    private(set) var newSongs: NeteaseHomeFeed.Block?
    private(set) var newSongsError: String?
    private(set) var refreshingSources: Set<RetrySource> = []
    var quickActionStates: [NeteaseHomeQuickAction: NeteaseHomeQuickActionState] = [:]
    var similarArtistStates: [String: NeteaseHomeQuickActionState] = [:]
    var daily: NeteaseDailySnapshot?
    var styleDaily: NeteaseStyleDailySnapshot?
    var styleCategories: [NeteaseStyleCategory] = []
    var isSwitchingStyleTag = false
    var recommendationsError: String?
    var dailyError: String?
    var styleDailyError: String?
    var likedPlaylistID: Int64?
    private(set) var detailsRevision: UInt64 = 0
    private(set) var cachedDetails: [Int64: NeteasePlaylistDetail] = [:]
    var restored = false
    private(set) var songCatalogRevision: UInt64 = 0
    private(set) var sessionRevision = UUID()

    @ObservationIgnored var onChange: (() -> Void)?
    @ObservationIgnored var onDetailChange: ((Int64) -> Void)?
    @ObservationIgnored var onArtworkChange: ((Set<URL>) -> Void)?
    @ObservationIgnored let sessionScope = NeteaseSessionScope()
    @ObservationIgnored let artworkCache: NeteaseArtworkCache
    @ObservationIgnored let kmpStoreBox: SendableBox<NeoMusicCore.NeteaseHomeStore>
    @ObservationIgnored private let ownedRuntimeBox: SendableBox<NeoMusicAppleRuntime>?
    @ObservationIgnored private let ownedTempRoot: URL?
    @ObservationIgnored var currentKmpState: HomeState
    @ObservationIgnored var roamingBatchIDs: [UUID: String] = [:]
    @ObservationIgnored private var stateTask: Task<Void, Never>?
    @ObservationIgnored private var effectsTask: Task<Void, Never>?
    @ObservationIgnored private var isClosed = false
    let now: @MainActor () -> Date

    var kmpStore: NeoMusicCore.NeteaseHomeStore { kmpStoreBox.value }
    var isReady: Bool { restored }
    var generation: UUID { sessionScope.revision }
    var scope: String { kmpStore.currentScope() }
    var heroCards: [NeteaseHomeFeed.HeroCard] {
        _ = feed
        return currentKmpState.heroCards.map(NeteaseHomeFeed.HeroCard.init(kmp:))
    }

    internal init(
        kmpRuntime: NeoMusicAppleRuntime,
        artworkCache: NeteaseArtworkCache,
        now: @escaping @MainActor () -> Date = { Date() }
    ) {
        self.kmpStoreBox = SendableBox(kmpRuntime.homeStore)
        self.ownedRuntimeBox = nil
        self.ownedTempRoot = nil
        self.artworkCache = artworkCache
        self.now = now
        self.currentKmpState = kmpRuntime.homeStore.state.value
        applyState(self.currentKmpState)
        startObserving()
    }

    convenience init(
        client: NeteaseMusicClient = NeteaseMusicClient(),
        directory: URL? = nil,
        cacheDirectory: URL? = nil,
        artworkSession: URLSession? = nil,
        artworkCache: NeteaseArtworkCache? = nil,
        now: @escaping @MainActor () -> Date = { Date() }
    ) {
        let baseDir = cacheDirectory ?? directory ?? AppStoragePaths.neteaseHomeCache
        let tempRoot = (directory == nil && cacheDirectory == nil)
            ? FileManager.default.temporaryDirectory.appendingPathComponent("neomusic-home-\(UUID().uuidString)", isDirectory: true)
            : nil
        let runtimeDir = tempRoot ?? baseDir
        let paths = NeoMusicApplePaths.companion.under(rootDir: runtimeDir.path)
        let resolvedArtwork = artworkCache ?? (
            (artworkSession != nil || directory != nil || cacheDirectory != nil)
                ? NeteaseArtworkCache(directory: baseDir.appendingPathComponent("Artwork"), session: artworkSession)
                : .shared
        )
        let runtime = NeoMusicAppleRuntime.companion.create(
            paths: paths,
            credentialStore: NoOpHomeCredentialStore(),
            artworkCache: resolvedArtwork.makeKmpArtworkCachePort(),
            networkPathMonitor: nil,
            downloadTransport: NoOpHomeDownloadTransport(),
            audioPostProcessor: NoOpHomeAudioPostProcessor(),
            artworkFetcher: nil,
            avatarLoader: nil,
            startupAvatar: nil,
            sessionConfiguration: client.transport.sessionConfiguration,
            deviceId: client.transport.deviceID,
            keyValueStore: nil,
            clock: SystemFeatureClock.shared,
            networkTypeDebounceMs: 0,
            featureLogger: AppLoggerFeatureLogger()
        )
        self.init(
            ownedRuntime: runtime,
            ownedTempRoot: tempRoot,
            artworkCache: resolvedArtwork,
            now: now
        )
    }

    private init(
        ownedRuntime: NeoMusicAppleRuntime,
        ownedTempRoot: URL?,
        artworkCache: NeteaseArtworkCache,
        now: @escaping @MainActor () -> Date
    ) {
        self.kmpStoreBox = SendableBox(ownedRuntime.homeStore)
        self.ownedRuntimeBox = SendableBox(ownedRuntime)
        self.ownedTempRoot = ownedTempRoot
        self.artworkCache = artworkCache
        self.now = now
        self.currentKmpState = ownedRuntime.homeStore.state.value
        applyState(self.currentKmpState)
        startObserving()
    }

    deinit {
        stateTask?.cancel()
        effectsTask?.cancel()
        ownedRuntimeBox?.value.close()
        if let ownedTempRoot {
            try? FileManager.default.removeItem(at: ownedTempRoot)
        }
    }

    nonisolated static let shanghaiCalendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .gmt
        return calendar
    }()

    nonisolated static func day(_ date: Date = Date()) -> String {
        AsiaShanghaiCalendar.shared.todayString(epochMillis: KMPBridge.epochMillis(from: date))
    }

    private func startObserving() {
        let store = kmpStore
        stateTask = Task { [weak self] in
            for await state in store.state {
                guard !Task.isCancelled, let self, !self.isClosed else { return }
                self.applyState(state)
            }
        }
        effectsTask = Task { [weak self] in
            for await effect in store.effects {
                guard !Task.isCancelled, let self, !self.isClosed else { return }
                switch onEnum(of: effect) {
                case .changed:
                    self.onChange?()
                case .detailChanged(let detail):
                    self.onDetailChange?(detail.playlistId)
                case .artworkChanged(let artwork):
                    let urls = Set(artwork.urls.compactMap(KMPBridge.url(from:)))
                    if !urls.isEmpty {
                        self.onArtworkChange?(urls)
                    }
                case .actionFailed(let failed):
                    AppLogger.account.error("home.action.failed action=\(failed.action.name, privacy: .public) message=\(failed.message, privacy: .public)")
                }
            }
        }
    }

    func applyState(_ state: HomeState) {
        currentKmpState = state
        let nextUserID = state.userId?.int64Value
        if userID != nextUserID { userID = nextUserID }
        if restored != state.restored { restored = state.restored }

        let nextRevision = KMPBridge.uuid(fromRevision: state.sessionRevision)
        if sessionRevision != nextRevision { sessionRevision = nextRevision }

        let nextRecs = state.recommendations.map(NeteaseMusicPlaylist.init(kmp:))
        if recommendations != nextRecs { recommendations = nextRecs }
        if recommendationsError != state.recommendationsError { recommendationsError = state.recommendationsError }

        let nextFeed = state.feed.map(NeteaseHomeFeed.init(kmp:))
        if feed != nextFeed { feed = nextFeed }
        if feedError != state.feedError { feedError = state.feedError }

        let nextCharts = state.charts.map(NeteaseHomeFeed.Block.init(kmp:))
        if charts != nextCharts { charts = nextCharts }
        if chartsError != state.chartsError { chartsError = state.chartsError }

        let nextFollowed = state.followedReleases.map(NeteaseHomeFeed.Block.init(kmp:))
        if followedReleases != nextFollowed { followedReleases = nextFollowed }
        if followedReleasesError != state.followedReleasesError { followedReleasesError = state.followedReleasesError }

        let nextNewSongs = state.newSongs.map(NeteaseHomeFeed.Block.init(kmp:))
        if newSongs != nextNewSongs { newSongs = nextNewSongs }
        if newSongsError != state.newSongsError { newSongsError = state.newSongsError }

        let nextRefreshing = Set(state.refreshingSources.map(RetrySource.init(kmp:)))
        if refreshingSources != nextRefreshing { refreshingSources = nextRefreshing }

        let nextDaily = state.daily.map(NeteaseDailySnapshot.init(kmp:))
        if daily?.id != nextDaily?.id || daily?.date != nextDaily?.date || daily?.songs != nextDaily?.songs {
            daily = nextDaily
        }
        if dailyError != state.dailyError { dailyError = state.dailyError }

        let nextStyleDaily = state.styleDaily.map(NeteaseStyleDailySnapshot.init(kmp:))
        if styleDaily != nextStyleDaily { styleDaily = nextStyleDaily }
        if styleDailyError != state.styleDailyError { styleDailyError = state.styleDailyError }

        let nextCategories = state.styleCategories.map(NeteaseStyleCategory.init(kmp:))
        if styleCategories != nextCategories { styleCategories = nextCategories }
        if isSwitchingStyleTag != state.isSwitchingStyleTag { isSwitchingStyleTag = state.isSwitchingStyleTag }

        var nextQuickStates: [NeteaseHomeQuickAction: NeteaseHomeQuickActionState] = [:]
        for (key, value) in state.quickActionStates {
            nextQuickStates[NeteaseHomeQuickAction(kmp: key)] = NeteaseHomeQuickActionState(kmp: value)
        }
        if quickActionStates != nextQuickStates { quickActionStates = nextQuickStates }

        var nextSimilarStates: [String: NeteaseHomeQuickActionState] = [:]
        for (key, value) in state.similarArtistStates {
            nextSimilarStates[key] = NeteaseHomeQuickActionState(kmp: value)
        }
        if similarArtistStates != nextSimilarStates { similarArtistStates = nextSimilarStates }

        let nextLikedID = state.likedPlaylistId?.int64Value
        if likedPlaylistID != nextLikedID { likedPlaylistID = nextLikedID }

        let nextDetailsRev = UInt64(bitPattern: state.detailsRevision)
        if detailsRevision != nextDetailsRev {
            var mapped: [Int64: NeteasePlaylistDetail] = [:]
            mapped.reserveCapacity(state.cachedDetails.count)
            for (key, value) in state.cachedDetails {
                mapped[key.int64Value] = NeteasePlaylistDetail(kmp: value)
            }
            cachedDetails = mapped
            detailsRevision = nextDetailsRev
        }

        let nextCatalogRev = UInt64(bitPattern: state.trackCatalogRevision)
        if songCatalogRevision != nextCatalogRev { songCatalogRevision = nextCatalogRev }
    }

    var rankPlaylistIDs: [Int64] {
        _ = feed
        return currentKmpState.rankPlaylistIds.map(\.int64Value)
    }

    func isChartPlaylist(id: Int64, playlist: NeteaseMusicPlaylist? = nil) -> Bool {
        _ = charts
        _ = feed
        _ = detailsRevision
        return currentKmpState.isChartPlaylist(id: id, playlist: playlist?.toKmp())
    }

    func chartFirstSongArtworkURL(
        id: Int64,
        detail: NeteasePlaylistDetail? = nil,
        recommendRankFallback: URL? = nil
    ) -> URL? {
        _ = feed
        _ = detailsRevision
        return KMPBridge.url(
            from: currentKmpState.chartFirstSongArtworkUrl(
                id: id,
                detail: detail?.toKmp(),
                recommendRankFallback: recommendRankFallback?.absoluteString
            )
        )
    }

    func resolvedPlaylistArtworkURL(
        id: Int64,
        detail: NeteasePlaylistDetail? = nil,
        fallback: URL? = nil,
        isRecommendRankFallback: Bool = false
    ) -> URL? {
        _ = charts
        _ = feed
        _ = detailsRevision
        return KMPBridge.url(
            from: currentKmpState.resolvedPlaylistArtworkUrl(
                id: id,
                detail: detail?.toKmp(),
                fallback: fallback?.absoluteString,
                isRecommendRankFallback: isRecommendRankFallback
            )
        )
    }

    var displayFeedBlocks: [NeteaseHomeFeed.Block] {
        _ = feed
        _ = detailsRevision
        return currentKmpState.displayFeedBlocks.map(NeteaseHomeFeed.Block.init(kmp:))
    }

    var heroReleaseCandidates: [HeroReleaseCandidate] {
        _ = followedReleases
        _ = feed
        return currentKmpState.heroReleaseCandidates.map(HeroReleaseCandidate.init(kmp:))
    }

    var heroFeaturedPlaylists: [NeteaseHomeFeed.Resource] {
        _ = feed
        _ = charts
        return currentKmpState.heroFeaturedPlaylists.map(NeteaseHomeFeed.Resource.init(kmp:))
    }

    var fallbackSimilarSeedSong: NeteaseMusicSong? {
        _ = daily
        _ = feed
        return kmpStore.fallbackSimilarSeedTrack.map(NeteaseMusicSong.init(kmp:))
    }

    func activate(_ session: NeteaseSavedSession?, refresh: Bool = true) async {
        try? await kmpStore.activate(session: session?.toKmp(), refresh: refresh)
        applyState(kmpStore.state.value)
    }

    func refreshMissingDailyOnForeground() async {
        try? await kmpStore.refreshMissingDailyOnForeground()
        applyState(kmpStore.state.value)
    }

    func refresh(force: Bool = true) async {
        let interval = PerformanceDiagnostics.begin("HomeRefresh")
        defer { PerformanceDiagnostics.end("HomeRefresh", interval) }
        try? await kmpStore.refresh(force: force)
        applyState(kmpStore.state.value)
    }

    func retry(_ source: RetrySource) async {
        try? await kmpStore.retry(source: source.toKmp())
        applyState(kmpStore.state.value)
    }

    func updateLikedSongs(
        playlistID: Int64?,
        songs: [NeteaseMusicSong],
        likedAt: [Int64: Date],
        likedIDs: Set<Int64>,
        orderedLikedIDs: [Int64] = []
    ) {
        let kmpLikedAt = Dictionary(
            uniqueKeysWithValues: likedAt.map { (KotlinLong(longLong: $0.key), KotlinLong(longLong: KMPBridge.epochMillis(from: $0.value))) }
        )
        let kmpLikedIDs = Set(likedIDs.map(KotlinLong.init(longLong:)))
        let kmpOrdered = orderedLikedIDs.map(KotlinLong.init(longLong:))
        kmpStore.updateLikedTracks(
            playlistId: playlistID.map(KotlinLong.init(longLong:)),
            tracks: songs.map { $0.toKmp() },
            likedAtMs: kmpLikedAt,
            likedIds: kmpLikedIDs,
            orderedLikedIds: kmpOrdered
        )
        applyState(kmpStore.state.value)
    }

    func setDetail(_ detail: NeteasePlaylistDetail, id: Int64) {
        kmpStore.setDetail(id: id, detail: detail.toKmp())
        applyState(kmpStore.state.value)
    }
}

private final class NoOpHomeCredentialStore: NSObject, CredentialStore, @unchecked Sendable {
    func __read() async throws -> SavedSession? { nil }
    func __save(session: SavedSession) async throws {}
    func __delete() async throws {}
}

private final class NoOpHomeDownloadTransport: NSObject, DownloadTransport, @unchecked Sendable {
    var events: SkieSwiftFlow<any DownloadTransportEvent> {
        AppleBridgeHelpers.shared.emptyDownloadEvents()
    }
    func __activeTransferPolicies() async throws -> [String: Any] { [:] }
    func __startDownload(jobId: String, url: String, allowsCellular: Bool) async throws {}
    func __cancel(jobIds: Set<String>) async throws {}
    func invalidate() {}
}

private final class NoOpHomeAudioPostProcessor: NSObject, AudioPostProcessor, @unchecked Sendable {
    func __process(
        jobId: String,
        stagedRelativePath: String,
        declaredType: String,
        metadata: DownloadTrack,
        coverBytes: KotlinByteArray?,
        processingDirRelativePath: String
    ) async throws -> ProcessedAudioResult {
        ProcessedAudioResult(relativePath: stagedRelativePath, fileExtension: declaredType)
    }
}
