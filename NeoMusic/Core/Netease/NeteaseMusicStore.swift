import Foundation
@preconcurrency import NeoMusicCore
import Network
import Observation

/// Thin `@MainActor @Observable` adapter backed by KMP `NeoMusicCore.NeteaseMusicStore`.
@MainActor @Observable
final class NeteaseMusicStore {
    enum LoadMode { case refresh, more, complete }

    private(set) var userID: Int64?
    var playlists: [NeteaseMusicPlaylist] = []
    private(set) var songs: [Int64: NeteaseMusicSong] = [:]
    var playlistTracks: [Int64: [Int64]] = [:]
    private(set) var likedSongRevision = 0
    private(set) var likedIDs: Set<Int64> = []
    private(set) var likedAt: [Int64: Date] = [:]
    private(set) var hasCompleteLikes = false
    private(set) var error: String?
    private(set) var isLoading = false
    private(set) var loadingPlaylists: Set<Int64> = []
    private(set) var playlistErrors: [Int64: String] = [:]
    var morePlaylistIDs: Set<Int64> = []
    private(set) var sessionRevision = UUID()
    var generation: UUID { sessionRevision }

    var wifiQuality: NeteaseMusicQuality = .lossless {
        didSet {
            guard !isApplyingKmpState else { return }
            defaults.set(wifiQuality.rawValue, forKey: AppDefaultsKey.neteaseWiFiQuality)
            let quality = wifiQuality.toKmp()
            let store = SendableBox(kmpStore)
            if !isCellular, wifiQuality != oldValue {
                invalidateAccompanimentProbes()
                pendingLocalQualityEffects.append(wifiQuality)
                onQualityChange?()
            }
            Task { try? await store.value.setWifiQuality(quality: quality) }
        }
    }

    var cellularQuality: NeteaseMusicQuality = .high {
        didSet {
            guard !isApplyingKmpState else { return }
            defaults.set(cellularQuality.rawValue, forKey: AppDefaultsKey.neteaseCellularQuality)
            let quality = cellularQuality.toKmp()
            let store = SendableBox(kmpStore)
            if isCellular, cellularQuality != oldValue {
                invalidateAccompanimentProbes()
                pendingLocalQualityEffects.append(cellularQuality)
                onQualityChange?()
            }
            Task { try? await store.value.setCellularQuality(quality: quality) }
        }
    }

    private(set) var isOffline = false
    private(set) var isCellular = false
    var isImmediateCellular = false
    var playbackQuality: NeteaseMusicQuality { isCellular ? cellularQuality : wifiQuality }

    @ObservationIgnored var onChange: (() -> Void)?
    @ObservationIgnored var onPlaylistTracksRemoved: ((Int64, Int64, Set<Int64>) -> Void)?
    @ObservationIgnored var onArtworkChange: ((Set<URL>) -> Void)?
    @ObservationIgnored var onSessionInvalidated: (() -> Void)?
    @ObservationIgnored var onQualityChange: (() -> Void)?
    @ObservationIgnored var onNetworkQualityChange: (() -> Void)?

    @ObservationIgnored let kmpRuntime: NeoMusicAppleRuntime
    @ObservationIgnored let kmpStore: NeoMusicCore.NeteaseMusicStore
    @ObservationIgnored private let ownsRuntime: Bool
    @ObservationIgnored let artworkCache: NeteaseArtworkCache
    let streamCache: OnlineAudioCacheStore
    @ObservationIgnored let playbackReports: NeteasePlaybackReportStore
    @ObservationIgnored let autoMixFiles: NeteaseAutoMixFiles
    @ObservationIgnored let pages: NeteasePageCache
    @ObservationIgnored let defaults: UserDefaults
    @ObservationIgnored let networkTypeDebounce: Duration
    @ObservationIgnored private let monitor = NWPathMonitor()
    @ObservationIgnored private var nonCellularMonitor: NWPathMonitor?
    @ObservationIgnored private var stateTask: Task<Void, Never>?
    @ObservationIgnored private var effectTask: Task<Void, Never>?
    @ObservationIgnored private var isApplyingKmpState = false
    struct AccompanimentCacheKey: Hashable, Sendable {
        let songID: Int64
        let quality: NeteaseMusicQuality
    }

    enum AccompanimentProbeResult: Sendable {
        case available(NeteaseMusicStream)
        case unavailable
    }

    @MainActor
    final class AccompanimentProbeInFlight {
        var task: Task<Void, Never>?
        var waiters: [UUID: CheckedContinuation<NeteaseMusicStream?, Error>] = [:]
        private(set) var isCompleted = false

        func finish(_ result: Result<NeteaseMusicStream?, Error>) {
            guard !isCompleted else { return }
            isCompleted = true
            let pending = waiters.values
            waiters.removeAll()
            for continuation in pending {
                continuation.resume(with: result)
            }
        }

        @discardableResult
        func cancelWaiter(_ id: UUID) -> Bool {
            guard let continuation = waiters.removeValue(forKey: id) else { return false }
            continuation.resume(throwing: CancellationError())
            if waiters.isEmpty, !isCompleted {
                isCompleted = true
                task?.cancel()
                return true
            }
            return false
        }

        func cancelAll(with error: Error = CancellationError()) {
            guard !isCompleted else { return }
            isCompleted = true
            task?.cancel()
            let pending = waiters.values
            waiters.removeAll()
            for continuation in pending {
                continuation.resume(throwing: error)
            }
        }
    }

    enum AccompanimentProbeInvalidationError: Error {
        case qualityChanged
    }

    @ObservationIgnored var accompanimentCache: [Int64: AccompanimentProbeResult] = [:]
    @ObservationIgnored var accompanimentProbeTasks: [AccompanimentCacheKey: AccompanimentProbeInFlight] = [:]
    @ObservationIgnored private var lastOpenedAutoMixOwner: Int64?
    @ObservationIgnored private var lastOpenedAutoMixRevision: Int64?
    @ObservationIgnored private var pendingLocalQualityEffects: [NeteaseMusicQuality] = []

    internal init(
        kmpRuntime: NeoMusicAppleRuntime,
        artworkCache: NeteaseArtworkCache,
        streamCache: OnlineAudioCacheStore,
        defaults: UserDefaults = .standard,
        networkTypeDebounce: Duration = .seconds(3)
    ) {
        self.kmpRuntime = kmpRuntime
        self.kmpStore = kmpRuntime.musicStore
        self.ownsRuntime = false
        self.artworkCache = artworkCache
        self.streamCache = streamCache
        self.playbackReports = NeteasePlaybackReportStore(kmpStore: kmpRuntime.playbackReportStore)
        self.pages = NeteasePageCache(store: kmpRuntime.pageCacheMusic)
        let autoMixDir = URL(fileURLWithPath: kmpRuntime.paths.rootDir, isDirectory: true)
            .appendingPathComponent("AutoMix", isDirectory: true)
        self.autoMixFiles = NeteaseAutoMixFiles(directory: autoMixDir)
        self.defaults = defaults
        self.networkTypeDebounce = networkTypeDebounce
        configureObserversAndMonitor()
    }

    init(
        client: NeteaseMusicClient = NeteaseMusicClient(),
        directory: URL? = nil,
        defaults: UserDefaults = .standard,
        artworkSession: URLSession? = nil,
        artworkCache: NeteaseArtworkCache? = nil,
        networkTypeDebounce: Duration = .seconds(3)
    ) {
        let hasCustomDirectory = directory != nil
        let rootDir = directory ?? AppStoragePaths.neteaseMusicCache
        let resolvedArtwork = artworkCache ?? (
            (artworkSession != nil || hasCustomDirectory)
                ? NeteaseArtworkCache(directory: rootDir.appendingPathComponent("Artwork"), session: artworkSession)
                : .shared
        )
        let runtime = NeteaseMusicClient.makeIsolatedKmpRuntime(
            rootDirectory: rootDir,
            transport: client.transport,
            artworkCache: resolvedArtwork.makeKmpArtworkCachePort(),
            defaults: defaults,
            networkTypeDebounce: networkTypeDebounce
        )
        self.kmpRuntime = runtime
        self.kmpStore = runtime.musicStore
        self.ownsRuntime = true
        self.artworkCache = resolvedArtwork
        self.streamCache = OnlineAudioCacheStore(
            kmpStore: runtime.audioCacheStore,
            root: URL(fileURLWithPath: runtime.paths.audioCacheDir, isDirectory: true),
            defaults: defaults
        )
        self.playbackReports = NeteasePlaybackReportStore(kmpStore: runtime.playbackReportStore)
        self.pages = NeteasePageCache(store: runtime.pageCacheMusic)
        self.autoMixFiles = NeteaseAutoMixFiles(directory: rootDir.appendingPathComponent("AutoMix", isDirectory: true))
        self.defaults = defaults
        self.networkTypeDebounce = networkTypeDebounce
        configureObserversAndMonitor()
    }

    deinit {
        stateTask?.cancel()
        effectTask?.cancel()
        monitor.cancel()
        nonCellularMonitor?.cancel()
        if ownsRuntime {
            kmpRuntime.close()
        }
    }

    private func configureObserversAndMonitor() {
        applyState(kmpStore.state.value, notify: false)
        isApplyingKmpState = true
        if let rawWifi = defaults.string(forKey: AppDefaultsKey.neteaseWiFiQuality),
           let parsedWifi = NeteaseMusicQuality(rawValue: rawWifi) {
            wifiQuality = parsedWifi
        }
        if let rawCellular = defaults.string(forKey: AppDefaultsKey.neteaseCellularQuality),
           let parsedCellular = NeteaseMusicQuality(rawValue: rawCellular) {
            cellularQuality = parsedCellular
        }
        isApplyingKmpState = false
        let storeBox = SendableBox(kmpStore)
        Task { try? await storeBox.value.loadPreferences() }
        startObserving()
        startNetworkMonitor()
    }

    private func startObserving() {
        let storeBox = SendableBox(kmpStore)
        stateTask = Task { @MainActor [weak self] in
            for await next in storeBox.value.state {
                guard !Task.isCancelled, let self else { break }
                self.applyState(next, notify: true)
            }
        }
        effectTask = Task { @MainActor [weak self] in
            for await effect in storeBox.value.effects {
                guard !Task.isCancelled, let self else { break }
                self.handleEffect(effect)
            }
        }
    }

    private func applyState(_ state: MusicState, notify: Bool) {
        isApplyingKmpState = true
        defer { isApplyingKmpState = false }
        let nextRevision = KMPBridge.uuid(fromRevision: state.sessionRevision)
        userID = state.userId?.int64Value
        sessionRevision = nextRevision
        if let owner = userID {
            if lastOpenedAutoMixOwner != owner || lastOpenedAutoMixRevision != state.sessionRevision {
                lastOpenedAutoMixOwner = owner
                lastOpenedAutoMixRevision = state.sessionRevision
                autoMixFiles.open(owner: owner)
            }
        } else if lastOpenedAutoMixOwner != nil || lastOpenedAutoMixRevision != nil {
            lastOpenedAutoMixOwner = nil
            lastOpenedAutoMixRevision = nil
            autoMixFiles.revoke()
        }
        playlists = state.playlists.map(NeteaseMusicPlaylist.init(kmp:))
        var mappedSongs: [Int64: NeteaseMusicSong] = [:]
        mappedSongs.reserveCapacity(state.tracks.count)
        for (id, track) in state.tracks {
            mappedSongs[id.int64Value] = NeteaseMusicSong(kmp: track)
        }
        songs = mappedSongs
        var mappedTracks: [Int64: [Int64]] = [:]
        mappedTracks.reserveCapacity(state.playlistTracks.count)
        for (id, ids) in state.playlistTracks {
            mappedTracks[id.int64Value] = ids.map(\.int64Value)
        }
        playlistTracks = mappedTracks
        likedSongRevision = Int(state.likedTrackRevision)
        likedIDs = Set(state.likedIds.map(\.int64Value))
        var mappedLikedAt: [Int64: Date] = [:]
        mappedLikedAt.reserveCapacity(state.likedAtMs.count)
        for (id, ms) in state.likedAtMs {
            mappedLikedAt[id.int64Value] = KMPBridge.date(epochMillis: ms.int64Value)
        }
        likedAt = mappedLikedAt
        hasCompleteLikes = state.hasCompleteLikes
        error = state.error
        isLoading = state.isLoading
        loadingPlaylists = Set(state.loadingPlaylists.map(\.int64Value))
        var mappedErrors: [Int64: String] = [:]
        mappedErrors.reserveCapacity(state.playlistErrors.count)
        for (id, message) in state.playlistErrors {
            mappedErrors[id.int64Value] = message
        }
        playlistErrors = mappedErrors
        morePlaylistIDs = Set(state.morePlaylistIds.map(\.int64Value))
        wifiQuality = NeteaseMusicQuality(kmp: state.wifiQuality)
        cellularQuality = NeteaseMusicQuality(kmp: state.cellularQuality)
        isOffline = state.isOffline
        isCellular = state.isCellular
        isImmediateCellular = state.isImmediateCellular
        if notify { onChange?() }
    }

    private func handleEffect(_ effect: any MusicEffect) {
        switch onEnum(of: effect) {
        case .playlistTracksRemoved(let removed):
            onPlaylistTracksRemoved?(
                removed.ownerId,
                removed.playlistId,
                Set(removed.trackIds.map(\.int64Value))
            )
        case .artworkChanged(let changed):
            let urls = Set(changed.urls.compactMap(KMPBridge.url(from:)))
            if !urls.isEmpty { onArtworkChange?(urls) }
        case .sessionInvalidated:
            lastOpenedAutoMixOwner = nil
            lastOpenedAutoMixRevision = nil
            invalidateAccompanimentProbes(reason: CancellationError())
            autoMixFiles.revoke()
            onSessionInvalidated?()
        case .qualityChanged(let changed):
            let quality = NeteaseMusicQuality(kmp: changed.quality)
            if let index = pendingLocalQualityEffects.firstIndex(of: quality) {
                pendingLocalQualityEffects.remove(at: index)
                return
            }
            invalidateAccompanimentProbes()
            onQualityChange?()
        case .networkQualityChanged:
            pendingLocalQualityEffects.removeAll()
            invalidateAccompanimentProbes()
            onNetworkQualityChange?()
        }
    }

    private func startNetworkMonitor() {
        monitor.pathUpdateHandler = { [weak self] path in
            let classification = Self.classifyNetworkPath(
                status: path.status,
                interfaceTypes: path.availableInterfaces.map(\.type),
                usesWiFiOrWiredFallback: path.usesInterfaceType(.wifi) || path.usesInterfaceType(.wiredEthernet),
                usesCellularFallback: path.usesInterfaceType(.cellular)
            )
            Task { @MainActor [weak self] in
                self?.applyMonitoredNetworkPath(
                    isOffline: classification.isOffline,
                    isCellular: classification.isCellular
                )
            }
        }
        monitor.start(queue: DispatchQueue(label: "NeoMusic.NetworkQuality"))
    }

    func activate(
        _ session: NeteaseSavedSession?,
        refresh: Bool = true,
        preservePriorOwnerDiskState: Bool = false
    ) async {
        guard !Task.isCancelled else { return }
        if let owner = session?.profile.userID {
            await artworkCache.restore(scope: String(owner))
        }
        try? await kmpStore.activateMusic(
            session: session?.toKmp(),
            refresh: refresh,
            preservePriorOwnerDiskState: preservePriorOwnerDiskState
        )
    }

    func invalidate(preserveDiskState: Bool = false) async {
        lastOpenedAutoMixOwner = nil
        lastOpenedAutoMixRevision = nil
        invalidateAccompanimentProbes(reason: CancellationError())
        if !preserveDiskState, let priorOwner = userID {
            autoMixFiles.remove(owner: priorOwner)
        } else {
            autoMixFiles.revoke()
        }
        try? await kmpStore.invalidate(preserveDiskState: preserveDiskState)
    }

    func purgeDiskState(owner: Int64) {
        guard userID != owner else { return }
        autoMixFiles.remove(owner: owner)
        let storeBox = SendableBox(kmpStore)
        Task {
            try? await storeBox.value.purgeDiskState(ownerId: owner)
        }
    }

    func knownFavorite(songID: Int64) -> Bool? {
        kmpStore.knownFavorite(trackId: songID)?.boolValue
    }

    func hasReceivedPlaylistPage(id: Int64) -> Bool {
        kmpStore.hasReceivedPlaylistPage(id: id)
    }

    func hasMorePlaylist(id: Int64) -> Bool {
        kmpStore.hasMorePlaylist(id: id)
    }

    func playlistTotalCount(id: Int64) -> Int {
        Int(kmpStore.playlistTotalCount(id: id))
    }

    func fullTrackIDs(_ id: Int64) -> [Int64]? {
        kmpStore.fullTrackIds(id: id)?.map(\.int64Value)
    }

    func loadedPlaylistCover(id: Int64) -> URL? {
        KMPBridge.url(from: kmpStore.loadedPlaylistCover(id: id))
    }

    func refresh(force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.refresh(force: force)
    }

    func loadFavorites(force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadFavorites(force: force)
    }

    @discardableResult
    func loadFavoritesPreview(force: Bool = false) async -> Int64? {
        guard !Task.isCancelled else { return nil }
        return (try? await kmpStore.loadFavoritesPreview(force: force))?.int64Value
    }

    func loadPlaylist(id: Int64, force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadPlaylist(id: id, force: force)
    }

    func loadMorePlaylist(id: Int64) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadMorePlaylist(id: id)
    }

    @discardableResult
    func completePlaylist(id: Int64) async -> Bool {
        guard !Task.isCancelled else { return false }
        return (try? await kmpStore.completePlaylist(id: id))?.boolValue ?? false
    }

    func resolveReferencedSongs(ids: Set<Int64>) async -> [NeteaseMusicSong] {
        guard !Task.isCancelled, !ids.isEmpty else { return [] }
        let kmpIds = Set(ids.map { KotlinLong(value: $0) })
        let tracks = (try? await kmpStore.resolveReferencedTracks(ids: kmpIds)) ?? []
        return tracks.map(NeteaseMusicSong.init(kmp:))
    }

    func restoreCachedSongs(ids: Set<Int64>) async -> [NeteaseMusicSong] {
        guard !Task.isCancelled, !ids.isEmpty else { return [] }
        let kmpIds = Set(ids.map { KotlinLong(value: $0) })
        let tracks = (try? await kmpStore.restoreCachedTracks(ids: kmpIds)) ?? []
        return tracks.map(NeteaseMusicSong.init(kmp:))
    }

    func adoptCachedPlaylist(_ detail: NeteasePlaylistDetail, ownerID: Int64, revision: UUID) {
        guard ownerID == userID, revision == sessionRevision, !Task.isCancelled else { return }
        kmpStore.adoptCachedPlaylist(detail: detail.toKmp(), ownerId: ownerID)
        applyState(kmpStore.state.value, notify: true)
    }

    func cacheKnownSong(_ song: NeteaseMusicSong) {
        guard song.id > 0 else { return }
        kmpStore.cacheKnownTrack(track: song.toKmp())
        if let updated = kmpStore.state.value.tracks[KotlinLong(value: song.id)] {
            songs[song.id] = NeteaseMusicSong(kmp: updated)
        }
    }

    func setLiked(songID: Int64, liked: Bool, song: NeteaseMusicSong? = nil) async throws {
        do {
            try await kmpStore.setLiked(trackId: songID, liked: liked, track: song?.toKmp())
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func setPlaylistSubscribed(id: Int64, subscribed: Bool) async throws {
        do {
            try await kmpStore.setPlaylistSubscribed(id: id, subscribed: subscribed)
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func waitForCacheWrites() async {
        try? await kmpStore.waitForCacheWrites()
    }

    func updateOfflineStatus(_ offline: Bool) {
        isOffline = offline
        kmpStore.applyMonitoredNetworkPath(isOffline: offline, isCellular: nil)
        AppLogger.network.notice("network.state offline=\(offline) cellular=\(self.isCellular)")
        onChange?()
    }

    func updateNetworkType(isCellular cellular: Bool) {
        isImmediateCellular = cellular
        let previous = playbackQuality
        isCellular = cellular
        kmpRuntime.networkPathController?.updateNetworkPath(
            isOffline: isOffline,
            isCellular: cellular,
            isNonCellularUnavailable: isOffline || cellular
        )
        kmpStore.applyMonitoredNetworkPath(
            isOffline: isOffline,
            isCellular: KotlinBoolean(value: cellular)
        )
        AppLogger.network.notice("network.state offline=\(self.isOffline) cellular=\(cellular)")
        if playbackQuality != previous {
            invalidateAccompanimentProbes()
            onNetworkQualityChange?()
        }
    }

    nonisolated static func classifyNetworkPath(
        status: NWPath.Status,
        interfaceTypes: [NWInterface.InterfaceType],
        usesWiFiOrWiredFallback: Bool = false,
        usesCellularFallback: Bool = false
    ) -> (isOffline: Bool, isCellular: Bool?) {
        let offline = status == .unsatisfied
        guard status == .satisfied else { return (offline, nil) }
        if let primaryPhysical = interfaceTypes.first(where: {
            $0 == .wifi || $0 == .wiredEthernet || $0 == .cellular
        }) {
            return (false, primaryPhysical == .cellular)
        }
        if usesWiFiOrWiredFallback { return (false, false) }
        if usesCellularFallback { return (false, true) }
        return (false, nil)
    }

    func observeNonCellularPath(_ update: @escaping @MainActor @Sendable (Bool) -> Void) {
        nonCellularMonitor?.cancel()
        let monitor = NWPathMonitor(prohibitedInterfaceTypes: [.cellular])
        nonCellularMonitor = monitor
        monitor.pathUpdateHandler = { [weak monitor] _ in
            Task { @MainActor in
                guard let monitor else { return }
                update(monitor.currentPath.status == .unsatisfied)
            }
        }
        monitor.start(queue: DispatchQueue(label: "NeoMusic.DownloadNetwork"))
    }
}
