import CryptoKit
import Foundation
import OSLog
@preconcurrency import NeoMusicCore
import Observation
import Security

enum KMPBridge {
    static func data(from bytes: KotlinByteArray) -> Data {
        let count = Int(bytes.size)
        guard count > 0 else { return Data() }
        var result = Data(count: count)
        result.withUnsafeMutableBytes { raw in
            guard let base = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            for index in 0..<count {
                base[index] = UInt8(bitPattern: bytes.get(index: Int32(index)))
            }
        }
        return result
    }

    static func byteArray(from data: Data) -> KotlinByteArray {
        let count = data.count
        let array = KotlinByteArray(size: Int32(count))
        guard count > 0 else { return array }
        data.withUnsafeBytes { raw in
            guard let base = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            for index in 0..<count {
                array.set(index: Int32(index), value: Int8(bitPattern: base[index]))
            }
        }
        return array
    }

    static func date(epochMillis: Int64) -> Date {
        Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
    }

    static func epochMillis(from date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000.0).rounded())
    }

    static func optionalDate(epochMillis: KotlinLong?) -> Date? {
        guard let epochMillis else { return nil }
        return date(epochMillis: epochMillis.int64Value)
    }

    static func optionalEpochMillis(from date: Date?) -> KotlinLong? {
        guard let date else { return nil }
        return KotlinLong(longLong: epochMillis(from: date))
    }

    static func url(from string: String?) -> URL? {
        guard let raw = string?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty,
              let url = URL(string: raw) else {
            return nil
        }
        return url
    }

    static func uuid(fromRevision revision: Int64) -> UUID {
        let value = UInt64(bitPattern: revision)
        return UUID(uuid: (
            0x4E, 0x4D, 0x52, 0x45,
            0x56, 0x00, 0x40, 0x00,
            UInt8((value >> 56) & 0xFF),
            UInt8((value >> 48) & 0xFF),
            UInt8((value >> 40) & 0xFF),
            UInt8((value >> 32) & 0xFF),
            UInt8((value >> 24) & 0xFF),
            UInt8((value >> 16) & 0xFF),
            UInt8((value >> 8) & 0xFF),
            UInt8(value & 0xFF)
        ))
    }

    static func uuid(fromString string: String) -> UUID {
        if let parsed = UUID(uuidString: string) {
            return parsed
        }
        let digest = Array(SHA256.hash(data: Data(string.utf8)))
        return UUID(uuid: (
            digest[0], digest[1], digest[2], digest[3],
            digest[4], digest[5], (digest[6] & 0x0F) | 0x50, digest[7],
            (digest[8] & 0x3F) | 0x80, digest[9], digest[10], digest[11],
            digest[12], digest[13], digest[14], digest[15]
        ))
    }

    static func kotlinThrowable(from error: Error) -> KotlinThrowable? {
        if let throwable = error as? KotlinThrowable {
            return throwable
        }
        let nsError = error as NSError
        if let direct = nsError.kotlinException as? KotlinThrowable {
            return direct
        }
        return nsError.userInfo["KotlinException"] as? KotlinThrowable
    }

    static func mapAccountError(_ error: Error) -> NeteaseAccountError {
        if let accountError = error as? NeteaseAccountError {
            return accountError
        }
        if let urlError = error as? URLError {
            return .network(urlError.code)
        }
        guard let throwable = kotlinThrowable(from: error) else {
            return .invalidResponse
        }
        let info = AppleBridgeHelpers.shared.classifyDomainError(error: throwable)
        switch info.kind {
        case "authentication_required":
            return .authenticationRequired
        case "request_encoding":
            return .requestEncoding
        case "invalid_response":
            return .invalidResponse
        case "empty_response":
            return .emptyResponse(info.httpStatus?.intValue ?? 0)
        case "network":
            let code = info.apiCode.map { URLError.Code(rawValue: $0.intValue) } ?? .unknown
            return .network(code)
        case "http":
            return .http(info.httpStatus?.intValue ?? 0)
        case "server":
            return .server(info.apiCode?.intValue ?? 0)
        case "credential_store_failure":
            return .keychain(info.platformStatus?.int32Value ?? errSecIO)
        case "invalid_saved_session":
            return .invalidSavedSession
        default:
            return .invalidResponse
        }
    }

    static func mapMusicError(_ error: Error) -> Error {
        if error is CancellationError
            || error is NeteaseAccountError
            || error is NeteaseMusicError
            || error is NeteaseHomeActionError
            || error is NeteaseDownloadError
            || error is PlaylistWriteFailure
            || error is NeteasePartialTrackWrite
            || error is NeteaseWebResponseError {
            return error
        }
        guard let throwable = kotlinThrowable(from: error) else {
            return error
        }
        if let homeError = mapHomeActionError(throwable) {
            return homeError
        }
        if let partial = throwable as? DomainError.PartialTrackWrite {
            let causeError: Error
            if let causeThrowable = partial.cause {
                causeError = mapMusicError(causeThrowable.asError())
            } else {
                causeError = NeteaseAccountError.invalidResponse
            }
            return NeteasePartialTrackWrite(
                original: partial.originalTrackIds.map(\.int64Value),
                intermediate: partial.intermediateTrackIds.map(\.int64Value),
                target: partial.targetTrackIds.map(\.int64Value),
                cause: causeError
            )
        }
        let info = AppleBridgeHelpers.shared.classifyDomainError(error: throwable)
        switch info.kind {
        case "cancelled":
            return CancellationError()
        case "playlist_write_message":
            return PlaylistWriteFailure.message(info.message ?? "歌单操作失败，请重试。")
        case "playlist_creation_unconfirmed":
            return PlaylistWriteFailure.creationUnconfirmed
        case "authentication_required":
            return NeteaseAccountError.authenticationRequired
        case "request_encoding":
            return NeteaseAccountError.requestEncoding
        case "invalid_response":
            return NeteaseAccountError.invalidResponse
        case "empty_response":
            return NeteaseAccountError.emptyResponse(info.httpStatus?.intValue ?? 0)
        case "network":
            let code = info.apiCode.map { URLError.Code(rawValue: $0.intValue) } ?? .unknown
            return NeteaseAccountError.network(code)
        case "http":
            return NeteaseAccountError.http(info.httpStatus?.intValue ?? 0)
        case "server":
            let code = info.apiCode?.intValue ?? 0
            if let message = info.message?.trimmingCharacters(in: .whitespacesAndNewlines),
               !message.isEmpty {
                return NeteaseWebResponseError(code: code, message: message)
            }
            return NeteaseAccountError.server(code)
        case "unavailable":
            return NeteaseMusicError.unavailable
        case "credential_store_failure":
            return NeteaseAccountError.keychain(info.platformStatus?.int32Value ?? errSecIO)
        case "invalid_saved_session":
            return NeteaseAccountError.invalidSavedSession
        case "download_unavailable":
            return NeteaseDownloadError.unavailable
        case "download_invalid_file", "download_damaged_container", "download_unsupported_audio":
            return NeteaseDownloadError.invalidFile
        case "download_account_changed":
            return NeteaseDownloadError.accountChanged
        case "download_missing_metadata":
            return NeteaseDownloadError.missingMetadata
        default:
            return error
        }
    }

    static func mapDownloadError(_ error: Error) -> NeteaseDownloadError {
        if let downloadError = error as? NeteaseDownloadError {
            return downloadError
        }
        guard let throwable = kotlinThrowable(from: error) else {
            return .invalidFile
        }
        let info = AppleBridgeHelpers.shared.classifyDomainError(error: throwable)
        switch info.kind {
        case "download_unavailable", "unavailable":
            return .unavailable
        case "download_account_changed", "authentication_required":
            return .accountChanged
        case "download_missing_metadata":
            return .missingMetadata
        default:
            return .invalidFile
        }
    }

    private static func mapHomeActionError(_ throwable: KotlinThrowable) -> NeteaseHomeActionError? {
        if throwable is HomeActionError.LoginRequired { return .loginRequired }
        if throwable is HomeActionError.NoLikedSongs { return .noLikedSongs }
        if throwable is HomeActionError.NoFavoritePlaylist { return .noFavoritePlaylist }
        if throwable is HomeActionError.NoCurrentOnlineSong { return .noCurrentOnlineSong }
        if throwable is HomeActionError.NoRadar { return .noRadar }
        if throwable is HomeActionError.NoHotChart { return .noHotChart }
        if throwable is HomeActionError.EmptySongs { return .emptySongs }
        if let requestFailed = throwable as? HomeActionError.RequestFailed {
            return .requestFailed(requestFailed.message ?? "请求失败，请稍后重试。")
        }
        return nil
    }
}

final class SendableBox<T>: @unchecked Sendable {
    let value: T
    init(_ value: T) { self.value = value }
}

/// Kotlin `FeatureLogger` port backed by Swift `AppLogger` (os_log).
/// Kotlin call sites decide what to log; this adapter only forwards to the
/// unified log under the app subsystem so the diagnostics exporter sees it.
final class AppLoggerFeatureLogger: NSObject, FeatureLogger, @unchecked Sendable {
    func info(category: String, message: String) {
        Self.logger(for: category).notice("\(message, privacy: .public)")
    }

    func error(category: String, message: String) {
        Self.logger(for: category).error("\(message, privacy: .public)")
    }

    private static func logger(for category: String) -> Logger {
        switch category.lowercased() {
        case "download": AppLogger.download
        case "account": AppLogger.account
        case "network": AppLogger.network
        case "playback": AppLogger.playback
        case "library": AppLogger.library
        default: AppLogger.ui
        }
    }
}

final class UserDefaultsKeyValueStoreAdapter: NSObject, KeyValueStore, @unchecked Sendable {
    private let defaults: UserDefaults

    init(defaults: UserDefaults) {
        self.defaults = defaults
    }

    func __getString(key: String) async throws -> String? {
        defaults.string(forKey: key)
    }

    func __putString(key: String, value: String) async throws {
        defaults.set(value, forKey: key)
    }

    func __remove(key: String) async throws {
        defaults.removeObject(forKey: key)
    }
}

@MainActor
struct SessionTaskBag {
    private struct Entry {
        let cancel: () -> Void
        let wait: () async -> Void
    }

    private var entries: [UUID: Entry] = [:]

    mutating func insert<Value: Sendable, Failure: Error>(_ task: Task<Value, Failure>, id: UUID = UUID()) {
        entries[id] = Entry(cancel: { task.cancel() }, wait: { _ = await task.result })
    }

    mutating func insert<Value: Sendable, Failure: Error>(contentsOf tasks: some Sequence<Task<Value, Failure>>) {
        for task in tasks { insert(task) }
    }

    mutating func remove(_ id: UUID) { entries.removeValue(forKey: id) }

    func cancelAll() {
        for entry in entries.values { entry.cancel() }
    }

    func waitForAll() async {
        for entry in entries.values { await entry.wait() }
    }
}

@MainActor @Observable
final class NeteaseSessionScope {
    private(set) var revision = UUID()
    @ObservationIgnored var onAuthenticationRequired: (() -> Void)?
    @ObservationIgnored private var draining: (id: UUID, task: Task<Void, Never>)?
    @ObservationIgnored private var registered = SessionTaskBag()

    func advance() -> UUID {
        revision = UUID()
        return revision
    }

    func isCurrent(_ revision: UUID) -> Bool {
        self.revision == revision && !Task.isCancelled
    }

    func task<Value: Sendable>(_ operation: @escaping @MainActor () async -> Value) -> Task<Value, Never> {
        let id = UUID()
        let task = Task { [weak self] in
            defer { self?.registered.remove(id) }
            return await operation()
        }
        registered.insert(task, id: id)
        return task
    }

    func throwingTask<Value: Sendable>(_ operation: @escaping @MainActor () async throws -> Value) -> Task<Value, Error> {
        let id = UUID()
        let task = Task { [weak self] in
            defer { self?.registered.remove(id) }
            return try await operation()
        }
        registered.insert(task, id: id)
        return task
    }

    func cancelAndDrain(_ pending: SessionTaskBag = SessionTaskBag(),
        afterCancelling: (() async -> Void)? = nil) -> Task<Void, Never> {
        let active = registered
        registered = SessionTaskBag()
        active.cancelAll()
        pending.cancelAll()
        let previous = draining?.task
        let id = UUID()
        let work = Task { [weak self] in
            defer { if self?.draining?.id == id { self?.draining = nil } }
            await previous?.value
            await afterCancelling?()
            await active.waitForAll()
            await pending.waitForAll()
        }
        draining = (id, work)
        return work
    }

    func report(_ error: any Error, revision: UUID, signedIn: Bool) {
        guard signedIn, isCurrent(revision), error as? NeteaseAccountError == .authenticationRequired else { return }
        onAuthenticationRequired?()
    }

    func authenticationHandler(signedIn: Bool) -> (@MainActor @Sendable () -> Void)? {
        guard signedIn else { return nil }
        let revision = revision
        return { [weak self] in
            self?.report(NeteaseAccountError.authenticationRequired, revision: revision, signedIn: true)
        }
    }
}

@MainActor
final class KeyedPageCacheWriter {
    private struct Key: Hashable {
        let scope: String
        let name: String
    }

    private struct Write {
        let id: UUID
        let task: Task<Void, Never>
    }

    private let cache: NeteasePageCache
    private let session: NeteaseSessionScope
    private var writes: [Key: Write] = [:]

    init(cache: NeteasePageCache, session: NeteaseSessionScope) {
        self.cache = cache
        self.session = session
    }

    func save<Value: Encodable & Sendable>(_ value: Value, scope: String, key: String,
        onFailure: ((any Error) -> Void)? = nil) {
        let entry = Key(scope: scope, name: key)
        let previous = writes[entry]?.task
        let id = UUID()
        let revision = session.revision
        previous?.cancel()
        let task = Task { [weak self, cache, session] in
            defer {
                if self?.writes[entry]?.id == id { self?.writes[entry] = nil }
            }
            await previous?.value
            guard session.isCurrent(revision) else { return }
            do {
                try await cache.save(value, scope: scope, key: key)
            } catch is CancellationError {
            } catch {
                if session.isCurrent(revision) { onFailure?(error) }
            }
        }
        writes[entry] = Write(id: id, task: task)
    }

    func takePending(into bag: inout SessionTaskBag) {
        bag.insert(contentsOf: writes.values.map(\.task))
        writes.removeAll()
    }

    func flush() async {
        let pending = writes.values.map(\.task)
        for task in pending { await task.value }
    }
}

@MainActor
final class ScopedArtworkLoader {
    private struct PendingRequest {
        var demand: NeteaseArtworkCache.Demand
        var notifyCached: Bool
    }

    private struct ActiveTask {
        let id: UUID
        let demand: NeteaseArtworkCache.Demand
        let task: Task<Void, Never>
    }

    let cache: NeteaseArtworkCache
    private let session: NeteaseSessionScope
    private var tasks: [URL: ActiveTask] = [:]
    private var supersededTasks: [UUID: Task<Void, Never>] = [:]
    private var pendingRequests: [URL: PendingRequest] = [:]
    private var pendingRevision: UUID?
    private var readinessWatcher: Task<Void, Never>?
    private var readinessWatcherID: UUID?
    private final class EvictionObservation {
        let token: any NSObjectProtocol
        init(_ token: any NSObjectProtocol) { self.token = token }
        deinit { NotificationCenter.default.removeObserver(token) }
    }
    private var observer: EvictionObservation?
    var scope: (() -> String?)?
    var isReady: (() -> Bool)?
    var onChange: ((Set<URL>) -> Void)?
    var onFailure: ((URL) -> Void)?

    init(cache: NeteaseArtworkCache, session: NeteaseSessionScope) {
        self.cache = cache
        self.session = session
        observer = EvictionObservation(NotificationCenter.default.addObserver(forName: NeteaseArtworkCache.didEvictArtwork,
            object: cache, queue: .main) { [weak self] notification in
                guard let event = NeteaseArtworkCache.eviction(in: notification), !event.urls.isEmpty else { return }
                MainActor.assumeIsolated {
                    guard let self, self.isReady?() == true, event.scope == self.scope?() else { return }
                    self.onChange?(event.urls)
                }
            })
    }

    deinit {
        readinessWatcher?.cancel()
    }

    func cachedURL(_ remote: URL) -> URL? {
        guard let owner = scope?() else { return nil }
        return cache.cachedURL(for: remote, scope: owner)
    }

    func cachedFile(_ remote: URL) async -> URL? {
        guard isReady?() == true, let owner = scope?(), !Task.isCancelled else { return nil }
        let revision = session.revision
        let file = await cache.cachedFileURL(for: remote, scope: owner)
        guard isReady?() == true, session.isCurrent(revision), owner == scope?() else { return nil }
        return file
    }

    func resolveFile(_ remote: URL, cachedOnly: Bool = false,
                     demand: NeteaseArtworkCache.Demand = .foreground) async -> URL? {
        if let existing = await cachedFile(remote) { return existing }
        guard !cachedOnly, isReady?() == true, let owner = scope?(),
              !Task.isCancelled, remote.scheme == "https" else { return nil }
        let revision = session.revision
        guard let file = try? await cache.imageURL(for: remote, scope: owner, demand: demand) else {
            return nil
        }
        guard isReady?() == true, session.isCurrent(revision), owner == scope?() else { return nil }
        PerformanceDiagnostics.event("ArtworkReady")
        onChange?([remote])
        return file
    }

    func request(_ urls: [URL], notifyCached: Bool = true, demand: NeteaseArtworkCache.Demand = .standard) {
        guard !Task.isCancelled else { return }
        guard isReady?() == true, scope?() != nil else {
            enqueuePending(urls, notifyCached: notifyCached, demand: demand)
            return
        }
        if !pendingRequests.isEmpty { flushPending() }
        startRequests(urls, notifyCached: notifyCached, demand: demand)
    }

    func flushPending() {
        guard isReady?() == true, scope?() != nil, !Task.isCancelled else { return }
        readinessWatcher?.cancel()
        readinessWatcher = nil
        readinessWatcherID = nil
        guard !pendingRequests.isEmpty else { return }
        let revision = session.revision
        guard pendingRevision == nil || pendingRevision == revision else {
            pendingRequests.removeAll()
            pendingRevision = nil
            return
        }
        let queued = pendingRequests
        pendingRequests.removeAll()
        pendingRevision = nil
        var grouped: [(demand: NeteaseArtworkCache.Demand, notifyCached: Bool, urls: [URL])] = []
        for (url, entry) in queued {
            if let index = grouped.firstIndex(where: { $0.demand == entry.demand && $0.notifyCached == entry.notifyCached }) {
                grouped[index].urls.append(url)
            } else {
                grouped.append((entry.demand, entry.notifyCached, [url]))
            }
        }
        grouped.sort { $0.demand.rank > $1.demand.rank }
        for batch in grouped {
            startRequests(batch.urls, notifyCached: batch.notifyCached, demand: batch.demand)
        }
    }

    private func enqueuePending(_ urls: [URL], notifyCached: Bool, demand: NeteaseArtworkCache.Demand) {
        let revision = session.revision
        if pendingRevision != revision {
            pendingRequests.removeAll()
            pendingRevision = revision
        }
        var added = false
        for remote in urls where remote.scheme == "https" {
            if var existing = pendingRequests[remote] {
                if demand.rank > existing.demand.rank { existing.demand = demand }
                existing.notifyCached = existing.notifyCached || notifyCached
                pendingRequests[remote] = existing
            } else {
                pendingRequests[remote] = PendingRequest(demand: demand, notifyCached: notifyCached)
            }
            added = true
        }
        if added { ensureReadinessWatcher(for: revision) }
    }

    private func ensureReadinessWatcher(for revision: UUID) {
        guard readinessWatcher == nil, !pendingRequests.isEmpty else { return }
        let watcherID = UUID()
        readinessWatcherID = watcherID
        readinessWatcher = Task { @MainActor [weak self] in
            defer {
                if let self, self.readinessWatcherID == watcherID {
                    self.readinessWatcher = nil
                    self.readinessWatcherID = nil
                }
            }
            var intervalMs = 25
            for _ in 0..<240 {
                guard let self, !Task.isCancelled, self.session.revision == revision, !self.pendingRequests.isEmpty else {
                    return
                }
                if self.isReady?() == true, self.scope?() != nil {
                    self.flushPending()
                    return
                }
                try? await Task.sleep(for: .milliseconds(intervalMs))
                intervalMs = min(intervalMs * 2, 200)
            }
        }
    }

    private func startRequests(_ urls: [URL], notifyCached: Bool, demand: NeteaseArtworkCache.Demand) {
        guard isReady?() == true, let owner = scope?(), !Task.isCancelled else {
            enqueuePending(urls, notifyCached: notifyCached, demand: demand)
            return
        }
        let revision = session.revision
        var seen = Set<URL>()
        var cached = Set<URL>()
        for remote in urls where seen.insert(remote).inserted {
            if cachedURL(remote) != nil { cached.insert(remote); continue }
            guard remote.scheme == "https" else { continue }
            if let existing = tasks[remote] {
                guard demand.rank > existing.demand.rank else { continue }
                supersededTasks[existing.id] = existing.task
            }
            let taskID = UUID()
            let task = Task { [weak self] in
                guard let self else { return }
                defer {
                    if self.session.revision == revision {
                        if self.tasks[remote]?.id == taskID { self.tasks[remote] = nil }
                        self.supersededTasks[taskID] = nil
                    }
                }
                await self.load(remote, owner: owner, revision: revision, demand: demand)
            }
            tasks[remote] = ActiveTask(id: taskID, demand: demand, task: task)
        }
        if notifyCached, !cached.isEmpty { onChange?(cached) }
    }

    func load(_ remote: URL, owner: String, revision: UUID, demand: NeteaseArtworkCache.Demand) async {
        guard session.isCurrent(revision), owner == scope?() else { return }
        do {
            _ = try await cache.imageURL(for: remote, scope: owner, demand: demand)
            guard session.isCurrent(revision), owner == scope?() else { return }
            PerformanceDiagnostics.event("ArtworkReady")
            onChange?([remote])
        } catch {
            guard session.isCurrent(revision), owner == scope?(), cachedURL(remote) == nil else { return }
            onFailure?(remote)
        }
    }

    func task(for remote: URL) -> Task<Void, Never>? { tasks[remote]?.task }

    func takePending(into bag: inout SessionTaskBag) {
        readinessWatcher?.cancel()
        readinessWatcher = nil
        readinessWatcherID = nil
        pendingRequests.removeAll()
        pendingRevision = nil
        bag.insert(contentsOf: tasks.values.map(\.task))
        bag.insert(contentsOf: supersededTasks.values)
        tasks.removeAll()
        supersededTasks.removeAll()
    }
}
