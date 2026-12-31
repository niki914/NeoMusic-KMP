import Foundation
@preconcurrency import NeoMusicCore
import Observation

struct OnlineStreamCachePlan: Sendable {
    let makePartialFileURL: (@Sendable () -> URL)?
    private let fixedPartialFileURL: URL?
    let prefetchFullTrack: Bool
    let expectedByteCount: Int64?
    let onComplete: (@Sendable (URL, Int64) -> Void)?

    var partialFileURL: URL? {
        makePartialFileURL?() ?? fixedPartialFileURL
    }

    init(
        partialFileURL: URL? = nil,
        makePartialFileURL: (@Sendable () -> URL)? = nil,
        prefetchFullTrack: Bool = false,
        expectedByteCount: Int64? = nil,
        onComplete: (@Sendable (URL, Int64) -> Void)? = nil
    ) {
        self.fixedPartialFileURL = partialFileURL
        self.makePartialFileURL = makePartialFileURL
        self.prefetchFullTrack = prefetchFullTrack
        self.expectedByteCount = expectedByteCount
        self.onComplete = onComplete
    }
}

enum OnlineAudioCacheLimit: Int, CaseIterable, Codable, Sendable, Hashable {
    case disabled = 0
    case mb256 = 256
    case mb512 = 512
    case gb1 = 1024
    case gb2 = 2048

    var title: String {
        switch self {
        case .disabled: "关闭缓存"
        case .mb256: "256 MB"
        case .mb512: "512 MB"
        case .gb1: "1 GB"
        case .gb2: "2 GB"
        }
    }

    var byteLimit: Int64 {
        switch self {
        case .disabled: 0
        case .mb256: 256_000_000
        case .mb512: 512_000_000
        case .gb1: 1_000_000_000
        case .gb2: 2_000_000_000
        }
    }

    var isEnabled: Bool {
        self != .disabled
    }

    init(kmp: NeoMusicCore.OnlineAudioCacheLimit) {
        switch kmp {
        case .disabled: self = .disabled
        case .mb256: self = .mb256
        case .mb512: self = .mb512
        case .gb1: self = .gb1
        case .gb2: self = .gb2
        }
    }

    func toKmp() -> NeoMusicCore.OnlineAudioCacheLimit {
        switch self {
        case .disabled: .disabled
        case .mb256: .mb256
        case .mb512: .mb512
        case .gb1: .gb1
        case .gb2: .gb2
        }
    }
}

@MainActor
@Observable
final class OnlineAudioCacheStore {
    private static let limitDefaultsKey = "playback.onlineCache.limitMB"
    private static let cellularDefaultsKey = "playback.onlineCache.cellular"

    var limit: OnlineAudioCacheLimit {
        didSet {
            guard !isApplyingKmpState, limit != oldValue else { return }
            defaults.set(String(limit.rawValue), forKey: Self.limitDefaultsKey)
            let target = limit.toKmp()
            let store = kmpStoreBox.value
            Task { [weak self] in
                guard self != nil else { return }
                try? await store.setLimit(limit: target)
            }
        }
    }

    var allowsCellular: Bool {
        didSet {
            guard !isApplyingKmpState, allowsCellular != oldValue else { return }
            defaults.set(allowsCellular ? "true" : "false", forKey: Self.cellularDefaultsKey)
            let target = allowsCellular
            let store = kmpStoreBox.value
            Task { [weak self] in
                guard self != nil else { return }
                try? await store.setAllowsCellular(allowsCellular: target)
            }
        }
    }

    private(set) var cachedBytes: Int64 = 0
    private(set) var isClearing = false

    @ObservationIgnored private let kmpStoreBox: SendableBox<NeoMusicCore.OnlineAudioCacheStore>
    @ObservationIgnored private let ownedHandleBox: SendableBox<AppleOnlineAudioCacheHandle>?
    @ObservationIgnored private let root: URL
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private var isApplyingKmpState = false
    @ObservationIgnored private var stateTask: Task<Void, Never>?
    @ObservationIgnored private var effectsTask: Task<Void, Never>?

    internal init(
        kmpStore: NeoMusicCore.OnlineAudioCacheStore,
        root: URL,
        defaults: UserDefaults = .standard
    ) {
        self.kmpStoreBox = SendableBox(kmpStore)
        self.ownedHandleBox = nil
        self.root = Self.canonicalFileURL(root)
        self.defaults = defaults
        let initial = kmpStore.state.value
        let seeded = Self.readSeededPreferences(from: defaults, fallback: initial)
        self.limit = seeded.limit
        self.allowsCellular = seeded.allowsCellular
        self.cachedBytes = initial.cachedBytes
        self.isClearing = initial.isClearing
        startObserving()
        let storeBox = kmpStoreBox
        Task { [weak self] in
            guard self != nil else { return }
            try? await storeBox.value.loadPreferences()
        }
    }

    private init(
        kmpStore: NeoMusicCore.OnlineAudioCacheStore,
        ownedHandle: AppleOnlineAudioCacheHandle,
        directory: URL,
        defaults: UserDefaults
    ) {
        self.kmpStoreBox = SendableBox(kmpStore)
        self.ownedHandleBox = SendableBox(ownedHandle)
        self.root = Self.canonicalFileURL(directory)
        self.defaults = defaults
        let initial = kmpStore.state.value
        let seeded = Self.readSeededPreferences(from: defaults, fallback: initial)
        self.limit = seeded.limit
        self.allowsCellular = seeded.allowsCellular
        self.cachedBytes = initial.cachedBytes
        self.isClearing = initial.isClearing
        startObserving()
    }

    private static func readSeededPreferences(
        from defaults: UserDefaults,
        fallback: OnlineAudioCacheState
    ) -> (limit: OnlineAudioCacheLimit, allowsCellular: Bool) {
        let seededLimit: OnlineAudioCacheLimit
        if let raw = defaults.string(forKey: Self.limitDefaultsKey),
           let parsed = Int(raw),
           let value = OnlineAudioCacheLimit(rawValue: parsed) {
            seededLimit = value
        } else {
            seededLimit = OnlineAudioCacheLimit(kmp: fallback.limit)
        }
        let seededCellular: Bool
        switch defaults.string(forKey: Self.cellularDefaultsKey)?.lowercased() {
        case "true", "1":
            seededCellular = true
        case "false", "0":
            seededCellular = false
        default:
            seededCellular = fallback.allowsCellular
        }
        return (seededLimit, seededCellular)
    }

    func loadPreferences() async {
        try? await kmpStoreBox.value.loadPreferences()
    }

    convenience init(directory: URL, defaults: UserDefaults = .standard) {
        let canonical = Self.canonicalFileURL(directory)
        let handle = NeoMusicAppleRuntime.companion.createOnlineAudioCache(
            directory: canonical.path,
            keyValueStore: UserDefaultsKeyValueStoreAdapter(defaults: defaults)
        )
        self.init(kmpStore: handle.store, ownedHandle: handle, directory: canonical, defaults: defaults)
        let store = kmpStoreBox.value
        Task { [weak self] in
            guard self != nil else { return }
            try? await store.loadPreferences()
        }
    }

    deinit {
        stateTask?.cancel()
        effectsTask?.cancel()
        ownedHandleBox?.value.close()
    }

    private func startObserving() {
        let store = kmpStoreBox.value
        stateTask = Task { [weak self] in
            for await state in store.state {
                guard !Task.isCancelled, let self else { break }
                self.applyState(state)
            }
        }
        effectsTask = Task { [weak self] in
            for await effect in store.effects {
                guard !Task.isCancelled, self != nil else { break }
                switch onEnum(of: effect) {
                case .filesInvalidated(let event):
                    let urls = event.paths.map { URL(fileURLWithPath: $0) }
                    if !urls.isEmpty {
                        NotificationCenter.default.post(name: .neomusicLocalAudioFilesInvalidated, object: urls)
                    }
                }
            }
        }
    }

    private func applyState(_ state: OnlineAudioCacheState) {
        isApplyingKmpState = true
        defer { isApplyingKmpState = false }
        let nextLimit = OnlineAudioCacheLimit(kmp: state.limit)
        if limit != nextLimit { limit = nextLimit }
        if allowsCellular != state.allowsCellular { allowsCellular = state.allowsCellular }
        if cachedBytes != state.cachedBytes { cachedBytes = state.cachedBytes }
        if isClearing != state.isClearing { isClearing = state.isClearing }
    }

    nonisolated static func canonicalFileURL(_ url: URL) -> URL {
        let standardized = url.standardizedFileURL
        let manager = FileManager.default
        if manager.fileExists(atPath: standardized.path) {
            return standardized.resolvingSymlinksInPath().standardizedFileURL
        }
        var current = standardized
        var trailing: [String] = []
        while current.path != "/" && !current.path.isEmpty && !manager.fileExists(atPath: current.path) {
            trailing.append(current.lastPathComponent)
            let parent = current.deletingLastPathComponent()
            if parent.path == current.path { break }
            current = parent
        }
        var resolved = current.resolvingSymlinksInPath().standardizedFileURL
        for component in trailing.reversed() {
            resolved.appendPathComponent(component)
        }
        return resolved.standardizedFileURL
    }

    func open(owner: Int64) {
        let store = kmpStoreBox.value
        Task { [weak self] in
            guard self != nil else { return }
            try? await store.open(ownerId: owner)
        }
    }

    func revoke() {
        let store = kmpStoreBox.value
        Task { [weak self] in
            guard self != nil else { return }
            try? await store.revoke()
        }
    }

    func remove(owner: Int64) {
        let store = kmpStoreBox.value
        Task { [weak self] in
            guard self != nil else { return }
            try? await store.remove(ownerId: owner)
        }
    }

    func cachedFileURL(owner: Int64, songID: Int64, stream: NeteaseMusicStream) -> URL? {
        guard limit.isEnabled, let ext = Self.fileExtension(for: stream) else { return nil }
        let file = destinationFileURL(owner: owner, songID: songID, stream: stream, ext: ext)
        guard Self.isUsableFile(file, expectedBytes: stream.byteCount) else { return nil }
        try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: file.path)
        return file
    }

    func cachedAccompanimentURL(owner: Int64, songID: Int64) -> URL? {
        guard limit.isEnabled else { return nil }
        let dir = root
            .appendingPathComponent(String(owner), isDirectory: true)
            .appendingPathComponent("Audio", isDirectory: true)
        let baseName = Self.accompanimentFileBaseName(songID: songID)
        for ext in ["m4a", "flac", "mp3", "aac", "wav"] {
            let file = dir.appendingPathComponent(baseName).appendingPathExtension(ext)
            if Self.isUsableFile(file, expectedBytes: nil) {
                try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: file.path)
                return file
            }
        }
        return nil
    }

    private func destinationFileURL(owner: Int64, songID: Int64, stream: NeteaseMusicStream, ext: String) -> URL {
        let audioDir = root
            .appendingPathComponent(String(owner), isDirectory: true)
            .appendingPathComponent("Audio", isDirectory: true)
        if stream.isAccompaniment {
            return audioDir.appendingPathComponent(Self.accompanimentFileBaseName(songID: songID)).appendingPathExtension(ext)
        }
        let key = Self.cacheKey(songID: songID, quality: stream.quality, version: stream.contentVersion)
        return audioDir.appendingPathComponent(key).appendingPathExtension(ext)
    }

    private nonisolated static func accompanimentFileBaseName(songID: Int64) -> String {
        "\(songID)_accompany"
    }

    private nonisolated static func isUsableFile(_ file: URL, expectedBytes: Int64?) -> Bool {
        guard let values = try? file.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey]),
              values.isRegularFile == true,
              let size = values.fileSize, size > 0 else { return false }
        if let expected = expectedBytes, expected > 0, Int64(size) != expected {
            return false
        }
        return true
    }

    func makeStreamCacheConfiguration(
        owner: Int64,
        songID: Int64,
        stream: NeteaseMusicStream,
        isCellular: Bool
    ) -> OnlineStreamCachePlan {
        let plan = kmpStoreBox.value.makeStreamCacheConfiguration(
            ownerId: owner,
            trackId: songID,
            stream: stream.toKmp(),
            isCellular: isCellular
        )
        guard plan.enabled, let partialRelative = plan.partialRelativePath else {
            return OnlineStreamCachePlan(
                partialFileURL: nil,
                prefetchFullTrack: false,
                expectedByteCount: plan.expectedByteCount?.int64Value,
                onComplete: nil
            )
        }
        let canonicalRoot = root
        let fixedPartialURL = canonicalRoot.appendingPathComponent(partialRelative)
        let completionBox = plan.onComplete.map(SendableBox.init)
        return OnlineStreamCachePlan(
            partialFileURL: fixedPartialURL,
            prefetchFullTrack: plan.prefetchFullTrack,
            expectedByteCount: plan.expectedByteCount?.int64Value,
            onComplete: completionBox.map { box in
                let handler: @Sendable (URL, Int64) -> Void = { completedURL, reportedSize in
                    let completedPath = Self.canonicalFileURL(completedURL).path
                    let rootPrefix = canonicalRoot.path.hasSuffix("/") ? canonicalRoot.path : canonicalRoot.path + "/"
                    let relative = completedPath.hasPrefix(rootPrefix)
                        ? String(completedPath.dropFirst(rootPrefix.count))
                        : partialRelative
                    Task {
                        _ = try? await box.value.invoke(
                            p1: relative as NSString,
                            p2: KotlinLong(value: reportedSize)
                        )
                    }
                }
                return handler
            }
        )
    }

    func needsDisableConfirmation() async -> Bool {
        (try? await kmpStoreBox.value.needsDisableConfirmation().boolValue) ?? false
    }

    func refreshUsage() async {
        try? await kmpStoreBox.value.refreshUsage()
    }

    func clearCache() async {
        try? await kmpStoreBox.value.clearCache()
    }

    nonisolated static func cacheKey(
        songID: Int64,
        quality: NeteaseMusicQuality,
        version: String?,
        isAccompaniment: Bool = false
    ) -> String {
        NeoMusicCore.OnlineAudioCacheStore.companion.cacheKey(
            trackId: songID,
            quality: quality.toKmp(),
            contentVersion: version,
            isAccompaniment: isAccompaniment
        )
    }

    nonisolated static func fileExtension(for stream: NeteaseMusicStream) -> String? {
        NeoMusicCore.OnlineAudioCacheStore.companion.fileExtension(stream: stream.toKmp())
    }
}
