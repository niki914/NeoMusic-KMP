import Foundation
@preconcurrency import NeoMusicCore
import Observation

@MainActor @Observable
final class NeteaseDownloadStore {
    typealias IndexWriter = @Sendable (Data, URL) async throws -> Void
    typealias Processor = @Sendable (URL, String, DownloadedAudioTags.Metadata, URL) async throws -> URL

    struct DownloadedStorageSummary: Equatable, Sendable {
        var songCount: Int = 0
        var totalBytes: Int64 = 0
    }

    private(set) var states: [Int64: NeteaseDownloadState] = [:]
    private(set) var records: [Int64: NeteaseDownloadRecord] = [:]
    private(set) var availableFileIDs: Set<Int64> = []
    private(set) var downloadedStorage = DownloadedStorageSummary()
    private(set) var collections: [String: NeteaseDownloadCollection] = [:]
    private(set) var isRestored = false
    private(set) var storageRestoreError: String?
    var error: String?
    private(set) var userID: Int64?
    private(set) var sessionRevision: UUID = KMPBridge.uuid(fromRevision: 0)

    var quality: NeteaseMusicQuality {
        didSet {
            guard !isApplyingKmpState, quality != oldValue else { return }
            let target = quality.toKmp()
            let store = kmpStoreBox.value
            Task { [weak self] in
                guard self != nil else { return }
                try? await store.setQuality(newQuality: target)
            }
        }
    }

    var allowsCellular: Bool {
        didSet {
            guard !isApplyingKmpState, allowsCellular != oldValue else { return }
            let allowed = allowsCellular
            let store = kmpStoreBox.value
            Task { [weak self] in
                guard self != nil else { return }
                try? await store.setAllowsCellular(allowed: allowed)
            }
        }
    }

    var changingNetwork: Bool {
        get { kmpStoreBox.value.changingNetwork }
        set { kmpStoreBox.value.changingNetwork = newValue }
    }

    @ObservationIgnored var onChange: (() -> Void)?
    @ObservationIgnored var onProgressChanged: ((Int64) -> Void)?
    @ObservationIgnored var onFileCommitted: ((String) -> Void)?
    @ObservationIgnored var onRecordsChanged: (() -> Void)?
    @ObservationIgnored var onFilesRemoved: (([URL]) -> Void)?
    @ObservationIgnored var onRecordsRemoved: (([NeteaseDownloadRecord]) -> Void)?
    @ObservationIgnored var resumeBackgroundSession: (() async -> Void)? {
        didSet { syncResumeBackgroundSession() }
    }

    let musicDirectory: URL
    @ObservationIgnored let directory: URL
    @ObservationIgnored let transport: NeteaseDownloadTransport
    @ObservationIgnored let defaults: UserDefaults
    @ObservationIgnored let kmpStoreBox: SendableBox<NeoMusicCore.NeteaseDownloadStore>
    @ObservationIgnored private let ownedRuntimeBox: SendableBox<NeoMusicAppleRuntime>?
    @ObservationIgnored private var isApplyingKmpState = false
    @ObservationIgnored private var stateTask: Task<Void, Never>?
    @ObservationIgnored private var effectsTask: Task<Void, Never>?

    internal init(
        kmpRuntime: NeoMusicAppleRuntime,
        transport: NeteaseDownloadTransport,
        defaults: UserDefaults = .standard,
        musicDirectory: URL
    ) {
        self.kmpStoreBox = SendableBox(kmpRuntime.downloadStore)
        self.ownedRuntimeBox = nil
        self.transport = transport
        self.defaults = defaults
        self.directory = URL(fileURLWithPath: kmpRuntime.paths.downloadsDir, isDirectory: true)
        self.musicDirectory = musicDirectory
        let initial = kmpRuntime.downloadStore.state.value
        self.quality = NeteaseMusicQuality(kmp: initial.quality)
        self.allowsCellular = initial.allowsCellular
        self.transport.onFinishedEvents = { [weak self] ids in
            await self?.finishBackgroundDelivery(ids)
        }
        startObserving()
    }

    private init(
        ownedRuntime: NeoMusicAppleRuntime,
        transport: NeteaseDownloadTransport,
        defaults: UserDefaults,
        directory: URL,
        musicDirectory: URL
    ) {
        self.kmpStoreBox = SendableBox(ownedRuntime.downloadStore)
        self.ownedRuntimeBox = SendableBox(ownedRuntime)
        self.transport = transport
        self.defaults = defaults
        self.directory = directory
        self.musicDirectory = musicDirectory
        let initial = ownedRuntime.downloadStore.state.value
        self.quality = NeteaseMusicQuality(kmp: initial.quality)
        self.allowsCellular = initial.allowsCellular
        self.transport.onFinishedEvents = { [weak self] ids in
            await self?.finishBackgroundDelivery(ids)
        }
        startObserving()
    }

    convenience init(
        client: NeteaseMusicClient = NeteaseMusicClient(),
        directory: URL = URL(
            fileURLWithPath: NeoMusicApplePaths.companion.defaultSandbox().downloadsDir,
            isDirectory: true
        ),
        musicDirectory: URL = AppStoragePaths.music,
        defaults: UserDefaults = .standard,
        transport: NeteaseDownloadTransport? = nil,
        process: @escaping Processor = NeteaseDownloadStore.prepare,
        writeIndex: @escaping IndexWriter = NeteaseDownloadStore.writeIndexFile
    ) {
        let resolvedTransport = transport ?? NeteaseDownloadTransport(spool: directory.appending(path: "Transfers"))
        let rootDir = directory.deletingLastPathComponent()
        let paths = NeoMusicApplePaths(
            rootDir: rootDir.path,
            cachesDir: rootDir.appendingPathComponent("caches", isDirectory: true).path,
            musicDir: musicDirectory.path,
            databasePath: rootDir.appendingPathComponent("neomusic-feature.db").path,
            downloadsDir: directory.path,
            playbackReportsDir: rootDir.appendingPathComponent("NeteasePlaybackReports", isDirectory: true).path,
            dailyHistoryDir: rootDir.appendingPathComponent("NeteaseHome/DailyHistory", isDirectory: true).path,
            avatarDir: rootDir.appendingPathComponent("NeteaseAvatar", isDirectory: true).path,
            audioCacheDir: rootDir.appendingPathComponent("caches/OnlineAudioCache", isDirectory: true).path,
            amllLyricsDir: rootDir.appendingPathComponent("caches/AMLLLyrics", isDirectory: true).path
        )
        let runtime = NeoMusicAppleRuntime.companion.create(
            paths: paths,
            credentialStore: NoOpDownloadCredentialStore(),
            artworkCache: nil,
            networkPathMonitor: nil,
            downloadTransport: resolvedTransport.makeKmpDownloadTransport(),
            audioPostProcessor: Self.makeKmpAudioPostProcessor(processor: process, downloadsDirectory: directory),
            artworkFetcher: Self.makeKmpArtworkFetcher(),
            avatarLoader: nil,
            startupAvatar: nil,
            sessionConfiguration: nil,
            deviceId: nil,
            keyValueStore: UserDefaultsKeyValueStoreAdapter(defaults: defaults),
            clock: SystemFeatureClock.shared,
            networkTypeDebounceMs: 3000,
            featureLogger: NoopFeatureLogger.shared
        )
        self.init(
            ownedRuntime: runtime,
            transport: resolvedTransport,
            defaults: defaults,
            directory: directory,
            musicDirectory: musicDirectory
        )
    }

    deinit {
        stateTask?.cancel()
        effectsTask?.cancel()
        ownedRuntimeBox?.value.close()
    }

    private func startObserving() {
        let store = kmpStoreBox.value
        applyState(store.state.value, notifyChange: false)
        stateTask = Task { [weak self] in
            for await state in store.state {
                guard !Task.isCancelled, let self else { break }
                self.applyState(state, notifyChange: true)
            }
        }
        effectsTask = Task { [weak self] in
            for await effect in store.effects {
                guard !Task.isCancelled, let self else { break }
                self.handleEffect(effect)
            }
        }
    }

    private func applyState(_ state: DownloadStoreState, notifyChange: Bool) {
        isApplyingKmpState = true
        defer { isApplyingKmpState = false }

        var nextStates: [Int64: NeteaseDownloadState] = Dictionary(minimumCapacity: state.states.count)
        for (id, value) in state.states {
            nextStates[id.int64Value] = NeteaseDownloadState(kmp: value)
        }
        var nextRecords: [Int64: NeteaseDownloadRecord] = Dictionary(minimumCapacity: state.records.count)
        for (id, value) in state.records {
            nextRecords[id.int64Value] = NeteaseDownloadRecord(kmp: value)
        }
        var nextCollections: [String: NeteaseDownloadCollection] = Dictionary(minimumCapacity: state.collections.count)
        for (key, value) in state.collections {
            nextCollections[key] = NeteaseDownloadCollection(kmp: value)
        }

        states = nextStates
        records = nextRecords
        availableFileIDs = Set(state.availableFileIds.map(\.int64Value))
        downloadedStorage = DownloadedStorageSummary(
            songCount: Int(state.downloadedStorage.trackCount),
            totalBytes: state.downloadedStorage.totalBytes
        )
        collections = nextCollections
        isRestored = state.isRestored
        storageRestoreError = state.storageRestoreError
        error = state.error
        userID = state.userId?.int64Value
        sessionRevision = KMPBridge.uuid(fromRevision: state.sessionRevision)
        quality = NeteaseMusicQuality(kmp: state.quality)
        allowsCellular = state.allowsCellular

        if notifyChange {
            onChange?()
        }
    }

    private func handleEffect(_ effect: any DownloadEffect) {
        switch onEnum(of: effect) {
        case .recordsRemoved(let event):
            let mapped = event.records.map(NeteaseDownloadRecord.init(kmp:))
            if !mapped.isEmpty {
                onRecordsRemoved?(mapped)
            }
        case .filesRemoved(let event):
            let urls = event.paths.map { URL(fileURLWithPath: $0) }
            if !urls.isEmpty {
                onFilesRemoved?(urls)
                NotificationCenter.default.post(name: .neomusicLocalAudioFilesInvalidated, object: urls)
            }
        case .fileCommitted(let event):
            if let onFileCommitted {
                onFileCommitted(event.relativePath)
            } else {
                onRecordsChanged?()
            }
        case .recordsChanged:
            onRecordsChanged?()
        case .progressChanged(let event):
            if let onProgressChanged {
                onProgressChanged(event.trackId)
            } else {
                onChange?()
            }
        case .errorOccurred(let event):
            error = event.message
        }
    }

    func updateNonCellularPath(unavailable: Bool) {
        kmpStoreBox.value.updateNonCellularPath(unavailable: unavailable)
    }

    func presentationState(_ state: NeteaseDownloadState) -> NeteaseDownloadState {
        NeteaseDownloadState(kmp: kmpStoreBox.value.state.value.presentationState(state: state.toKmp()))
    }

    func restore() async {
        try? await kmpStoreBox.value.restore()
    }

    func activate(_ saved: NeteaseSavedSession?) async {
        try? await kmpStoreBox.value.activate(session: saved?.toKmp(), refresh: false)
    }

    func enqueue(songIDs: [Int64], localPlaylistID: String? = nil) async throws {
        do {
            try await kmpStoreBox.value.enqueueTracks(
                trackIds: songIDs.map { KotlinLong(value: $0) },
                localPlaylistId: localPlaylistID
            )
        } catch {
            throw KMPBridge.mapDownloadError(error)
        }
    }

    func enqueueAlbum(id: Int64) async throws {
        do {
            try await kmpStoreBox.value.enqueueAlbum(albumId: id)
        } catch {
            throw KMPBridge.mapDownloadError(error)
        }
    }

    func enqueuePlaylist(id: Int64) async throws {
        do {
            try await kmpStoreBox.value.enqueuePlaylist(playlistId: id)
        } catch {
            throw KMPBridge.mapDownloadError(error)
        }
    }

    func ownedSources(for songID: Int64) -> Set<String> {
        kmpStoreBox.value.ownedSources(trackId: songID)
    }

    func isSongSelection(_ songID: Int64) -> Bool {
        kmpStoreBox.value.isSongSelection(trackId: songID)
    }

    func stopCollection(key: String) async {
        try? await kmpStoreBox.value.stopCollection(key: key)
    }

    func removeCollection(key: String) async throws {
        do {
            try await kmpStoreBox.value.removeCollection(key: key)
        } catch {
            throw KMPBridge.mapDownloadError(error)
        }
    }

    func playlistTracksRemoved(key: String, songIDs: Set<Int64>) {
        kmpStoreBox.value.playlistTracksRemoved(key: key, trackIds: Set(songIDs.map { KotlinLong(value: $0) }))
    }

    func stopSongSelection(songIDs: [Int64], localPlaylistID: String? = nil) async {
        try? await kmpStoreBox.value.stopTrackSelection(
            trackIds: songIDs.map { KotlinLong(value: $0) },
            localPlaylistId: localPlaylistID
        )
    }

    func stop(songIDs: [Int64]) async {
        try? await kmpStoreBox.value.stop(trackIds: songIDs.map { KotlinLong(value: $0) })
    }

    func remove(songIDs: [Int64]) async throws {
        do {
            try await kmpStoreBox.value.remove(trackIds: songIDs.map { KotlinLong(value: $0) })
        } catch {
            throw KMPBridge.mapDownloadError(error)
        }
    }

    func invalidate() {
        stateTask?.cancel()
        effectsTask?.cancel()
        kmpStoreBox.value.setResumeBackgroundSessionHandler(handler: nil)
        kmpStoreBox.value.invalidate()
        ownedRuntimeBox?.value.close()
    }

    private func syncResumeBackgroundSession() {
        if resumeBackgroundSession != nil {
            kmpStoreBox.value.setResumeBackgroundSessionHandler(
                handler: ClosureBackgroundSessionResumer(store: self)
            )
        } else {
            kmpStoreBox.value.setResumeBackgroundSessionHandler(handler: nil)
        }
    }

    func isMissingDownloadFile(at path: String) -> Bool {
        kmpStoreBox.value.isMissingDownloadFile(relativePath: path)
    }

    func recordedSongID(at path: String) -> Int64? {
        kmpStoreBox.value.recordedSongId(relativePath: path)?.int64Value
    }

    func resource(songID: Int64) -> URL? {
        kmpStoreBox.value.resourcePath(trackId: songID).map { URL(fileURLWithPath: $0) }
    }

    func lyricsURL(songID: Int64) -> URL? {
        kmpStoreBox.value.lyricsPath(trackId: songID).map { URL(fileURLWithPath: $0) }
    }

    func waitForProcessing() async {
        try? await kmpStoreBox.value.waitForProcessing()
    }

    func reconcileFiles() async {
        try? await kmpStoreBox.value.reconcileFiles()
    }

    @discardableResult
    func reconcileFileAvailability(_ availableSongIDs: Set<Int64>) -> Bool {
        kmpStoreBox.value.reconcileFileAvailability(
            availableIds: Set(availableSongIDs.map { KotlinLong(value: $0) })
        )
    }

    func refreshDownloadedStorage() async {
        try? await kmpStoreBox.value.refreshDownloadedStorage()
    }

    func finishBackgroundDelivery(_ deliveredIDs: Set<UUID>) async {
        let stringIDs = Set(deliveredIDs.map { $0.uuidString.lowercased() })
        try? await kmpStoreBox.value.finishBackgroundDelivery(deliveredIds: stringIDs)
    }
}

private final class NoOpDownloadCredentialStore: NSObject, CredentialStore, @unchecked Sendable {
    func __read() async throws -> SavedSession? { nil }
    func __save(session: SavedSession) async throws {}
    func __delete() async throws {}
}

private final class ClosureBackgroundSessionResumer: NSObject, BackgroundSessionResumer, @unchecked Sendable {
    private weak var store: NeteaseDownloadStore?

    init(store: NeteaseDownloadStore) {
        self.store = store
    }

    func __resume() async throws {
        await invokeOnMainActor()
    }

    @MainActor
    private func invokeOnMainActor() async {
        await store?.resumeBackgroundSession?()
    }
}
