import Foundation
@preconcurrency import NeoMusicCore

enum NeteasePlaybackReportEndReason: String, Codable, Equatable, Sendable {
    case playend
    case ui
    case interrupt

    internal init(kmp: PlaybackReportEndReason) {
        switch kmp {
        case .playEnd: self = .playend
        case .ui: self = .ui
        case .interrupt: self = .interrupt
        }
    }

    internal func toKmp() -> PlaybackReportEndReason {
        switch self {
        case .playend: .playEnd
        case .ui: .ui
        case .interrupt: .interrupt
        }
    }
}

enum NeteasePlaybackReportSource: String, Codable, Equatable, Sendable {
    case list
    case album

    internal init(kmp: PlaybackReportSource) {
        switch kmp {
        case .list: self = .list
        case .album: self = .album
        }
    }

    internal func toKmp() -> PlaybackReportSource {
        switch self {
        case .list: .list
        case .album: .album
        }
    }
}

struct NeteasePendingPlaybackReport: Codable, Equatable, Sendable {
    let id: UUID
    let ownerID: Int64
    let songID: Int64
    let sourceID: Int64?
    let sourceType: NeteasePlaybackReportSource
    let seconds: Int
    let endReason: NeteasePlaybackReportEndReason
    let downloaded: Bool
    let wifi: Bool
    let recordedAt: Date

    internal init(kmp: PendingPlaybackReport) {
        self.id = KMPBridge.uuid(fromString: kmp.id)
        self.ownerID = kmp.ownerId
        self.songID = kmp.trackId
        self.sourceID = kmp.sourceId?.int64Value
        self.sourceType = NeteasePlaybackReportSource(kmp: kmp.sourceType)
        self.seconds = Int(kmp.seconds)
        self.endReason = NeteasePlaybackReportEndReason(kmp: kmp.endReason)
        self.downloaded = kmp.downloaded
        self.wifi = kmp.wifi
        self.recordedAt = KMPBridge.date(epochMillis: kmp.recordedAtMs)
    }

    internal init(
        id: UUID,
        ownerID: Int64,
        songID: Int64,
        sourceID: Int64?,
        sourceType: NeteasePlaybackReportSource,
        seconds: Int,
        endReason: NeteasePlaybackReportEndReason,
        downloaded: Bool,
        wifi: Bool,
        recordedAt: Date
    ) {
        self.id = id
        self.ownerID = ownerID
        self.songID = songID
        self.sourceID = sourceID
        self.sourceType = sourceType
        self.seconds = seconds
        self.endReason = endReason
        self.downloaded = downloaded
        self.wifi = wifi
        self.recordedAt = recordedAt
    }

    internal func toKmp() -> PendingPlaybackReport {
        PendingPlaybackReport(
            id: id.uuidString,
            ownerId: ownerID,
            trackId: songID,
            sourceId: sourceID.map { KotlinLong(value: $0) },
            sourceType: sourceType.toKmp(),
            seconds: Int32(seconds),
            endReason: endReason.toKmp(),
            downloaded: downloaded,
            wifi: wifi,
            recordedAtMs: KMPBridge.epochMillis(from: recordedAt)
        )
    }
}

/// Thin Swift wrapper backed by KMP `NeoMusicCore.NeteasePlaybackReportStore`.
final class NeteasePlaybackReportStore: @unchecked Sendable {
    static let retentionInterval: TimeInterval = 7 * 24 * 60 * 60
    static let maxQueuedEntries = 500

    private let kmpStore: NeoMusicCore.NeteasePlaybackReportStore

    init(directory: URL, fileManager: FileManager = .default) {
        let _ = fileManager
        self.kmpStore = NeoMusicAppleRuntime.companion.createPlaybackReportStore(directory: directory.path)
    }

    internal init(kmpStore: NeoMusicCore.NeteasePlaybackReportStore) {
        self.kmpStore = kmpStore
    }

    func loadForFlush(
        ownerID: Int64,
        promoteDraft: Bool = false,
        now: Date = Date()
    ) -> [NeteasePendingPlaybackReport] {
        let nowMs = KMPBridge.epochMillis(from: now)
        let box = SendableBox<[NeteasePendingPlaybackReport]>([])
        let resultBox = runBlockingResult { [kmpStore] in
            let entries = try await kmpStore.loadForFlush(
                ownerId: ownerID,
                promoteDraft: promoteDraft,
                nowMs: nowMs
            )
            return entries.map(NeteasePendingPlaybackReport.init(kmp:))
        }
        return resultBox ?? box.value
    }

    func append(_ entry: NeteasePendingPlaybackReport, now: Date = Date()) {
        let nowMs = KMPBridge.epochMillis(from: now)
        let kmpEntry = entry.toKmp()
        _ = runBlockingResult { [kmpStore] in
            try await kmpStore.append(entry: kmpEntry, nowMs: nowMs)
            return true
        }
    }

    func remove(id: UUID, ownerID: Int64, now: Date = Date()) {
        let nowMs = KMPBridge.epochMillis(from: now)
        let idString = id.uuidString
        _ = runBlockingResult { [kmpStore] in
            try await kmpStore.remove(id: idString, ownerId: ownerID, nowMs: nowMs)
            return true
        }
    }

    func saveDraft(_ draft: NeteasePendingPlaybackReport?, ownerID: Int64, now: Date = Date()) {
        let nowMs = KMPBridge.epochMillis(from: now)
        let kmpDraft = draft?.toKmp()
        _ = runBlockingResult { [kmpStore] in
            try await kmpStore.saveDraft(draft: kmpDraft, ownerId: ownerID, nowMs: nowMs)
            return true
        }
    }

    func removeAll(ownerID: Int64) {
        _ = runBlockingResult { [kmpStore] in
            _ = try await kmpStore.removeAll(ownerId: ownerID)
            return true
        }
    }

    private func runBlockingResult<T: Sendable>(
        _ operation: @escaping @Sendable () async throws -> T
    ) -> T? {
        let semaphore = DispatchSemaphore(value: 0)
        let output = PlaybackReportOutputBox<T>()
        Task.detached(priority: .userInitiated) {
            defer { semaphore.signal() }
            do {
                output.value = try await operation()
            } catch {
                AppLogger.failure(AppLogger.playback, "netease.playback.report.persist", error: error)
            }
        }
        semaphore.wait()
        return output.value
    }
}

private final class PlaybackReportOutputBox<T>: @unchecked Sendable {
    var value: T?
}
