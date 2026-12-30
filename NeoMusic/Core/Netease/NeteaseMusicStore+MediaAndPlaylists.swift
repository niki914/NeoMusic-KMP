import Foundation
@preconcurrency import NeoMusicCore

extension NeteaseMusicStore {
    func applyMonitoredNetworkPath(isOffline offline: Bool, isCellular cellular: Bool?) {
        if let controller = kmpRuntime.networkPathController {
            let effectiveCellular = cellular ?? isCellular
            controller.updateNetworkPath(
                isOffline: offline,
                isCellular: effectiveCellular,
                isNonCellularUnavailable: offline || effectiveCellular
            )
        }
        kmpStore.applyMonitoredNetworkPath(
            isOffline: offline,
            isCellular: cellular.map { KotlinBoolean(value: $0) }
        )
    }

    func stream(songID: Int64) async throws -> NeteaseMusicStream {
        do {
            let result = try await kmpStore.stream(trackId: songID)
            return NeteaseMusicStream(kmp: result)
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func cachedStreamURL(owner: Int64, songID: Int64, stream: NeteaseMusicStream) -> URL? {
        streamCache.cachedFileURL(owner: owner, songID: songID, stream: stream)
    }

    func streamCacheConfiguration(owner: Int64, songID: Int64, stream: NeteaseMusicStream) -> OnlineStreamCachePlan {
        streamCache.makeStreamCacheConfiguration(
            owner: owner,
            songID: songID,
            stream: stream,
            isCellular: isImmediateCellular
        )
    }

    func autoMixSource(owner: Int64, songID: Int64, stream: NeteaseMusicStream) -> AutoMixRemoteSource? {
        guard NeteaseAutoMixFiles.supports(stream) else { return nil }
        let revision = sessionRevision
        let access = autoMixFiles.sessionAccess
        return AutoMixRemoteSource(version: stream.contentVersion) { [weak self] gate in
            guard let self else { throw CancellationError() }
            return try await self.acquireAutoMixFile(
                owner: owner,
                songID: songID,
                stream: stream,
                revision: revision,
                access: access,
                gate: gate
            )
        }
    }

    private func acquireAutoMixFile(
        owner: Int64,
        songID: Int64,
        stream: NeteaseMusicStream,
        revision: UUID,
        access: AutoMixFileAccess,
        gate: AutoMixTransferGate
    ) async throws -> AutoMixFileLease {
        guard userID == owner, sessionRevision == revision else { throw CancellationError() }
        do {
            return try await autoMixFiles.acquire(
                owner: owner,
                songID: songID,
                stream: stream,
                access: access,
                gate: gate
            )
        } catch let error where Self.isExpiredAutoMixURL(error) {
            guard let version = stream.contentVersion,
                  await gate.isAllowed,
                  sessionRevision == revision,
                  !Task.isCancelled else { throw error }
            let renewed = try await self.stream(songID: songID)
            guard renewed.contentVersion == version, sessionRevision == revision else { throw error }
            return try await autoMixFiles.acquire(
                owner: owner,
                songID: songID,
                stream: renewed,
                access: access,
                gate: gate
            )
        }
    }

    private static func isExpiredAutoMixURL(_ error: any Error) -> Bool {
        guard let failure = error as? NeteaseAutoMixFileError else { return false }
        return failure == .expired
    }

    func lyrics(songID: Int64) async throws -> NeteaseMusicLyrics {
        do {
            let result = try await kmpStore.lyrics(trackId: songID)
            return NeteaseMusicLyrics(kmp: result)
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func requestArtwork(_ urls: [URL]) {
        let strings = urls.filter { $0.scheme == "https" }.map(\.absoluteString)
        guard !strings.isEmpty else { return }
        kmpStore.requestArtwork(urls: strings, notifyCached: true, demand: .standard)
    }

    func cachedArtworkURL(for remote: URL) -> URL? {
        cachedArtworkURL(remote)
    }

    func cachedArtworkURL(_ remote: URL) -> URL? {
        guard let owner = userID else { return nil }
        return artworkCache.cachedURL(for: remote, scope: String(owner))
    }

    func cachedArtworkFile(_ remote: URL) async -> URL? {
        guard let owner = userID, !Task.isCancelled else { return nil }
        let revision = sessionRevision
        let file = await artworkCache.cachedFileURL(for: remote, scope: String(owner))
        guard revision == sessionRevision, userID == owner else { return nil }
        return file
    }

    func resolveArtworkFile(_ remote: URL, cachedOnly: Bool = false) async -> URL? {
        guard let owner = userID, !Task.isCancelled else { return nil }
        let revision = sessionRevision
        let scope = String(owner)
        if let existing = await artworkCache.cachedFileURL(for: remote, scope: scope) {
            guard revision == sessionRevision, userID == owner else { return nil }
            return existing
        }
        guard !cachedOnly, remote.scheme == "https" else { return nil }
        guard let file = try? await artworkCache.imageURL(for: remote, scope: scope, demand: .foreground),
              revision == sessionRevision, userID == owner else { return nil }
        PerformanceDiagnostics.event("ArtworkReady")
        onArtworkChange?([remote])
        return file
    }

    func artwork(_ remote: URL) async throws -> URL {
        if let cached = cachedArtworkURL(remote) { return cached }
        guard remote.scheme == "https", let owner = userID else {
            throw NeteaseAccountError.authenticationRequired
        }
        let revision = sessionRevision
        let file = try await artworkCache.imageURL(for: remote, scope: String(owner))
        try Task.checkCancellation()
        guard revision == sessionRevision else { throw CancellationError() }
        PerformanceDiagnostics.event("ArtworkReady")
        onArtworkChange?([remote])
        return file
    }

    func cachedPlaylistCoverFile(id: Int64) async -> URL? {
        guard let owner = userID, !Task.isCancelled else { return nil }
        let revision = sessionRevision
        let remote: URL?
        if let existing = loadedPlaylistCover(id: id) {
            remote = existing
        } else {
            let detail = try? await pages.load(NeteasePlaylistDetail.self, scope: String(owner), key: "playlist:\(id)")
            remote = detail?.displayArtworkURL(ownerID: owner)
        }
        guard revision == sessionRevision, let remote, !Task.isCancelled else { return nil }
        return await cachedArtworkFile(remote)
    }

    func prepareEditingTracks(_ id: Int64) async throws {
        do {
            _ = try await kmpStore.prepareEditingTracks(playlistId: id)
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func confirmedEditingOrder(_ id: Int64) async throws -> [Int64] {
        do {
            return try await kmpStore.confirmedEditingOrder(playlistId: id).map(\.int64Value)
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func createAccountPlaylist(name: String, isPublic: Bool, creatorName: String) async throws -> Int64 {
        do {
            let id = try await kmpStore.createAccountPlaylist(
                name: name,
                isPublic: isPublic,
                creatorName: creatorName
            )
            return id.int64Value
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func changeAccountPlaylist(_ id: Int64, change: NeteasePlaylistChange) async throws {
        do {
            try await kmpStore.changeAccountPlaylist(playlistId: id, change: change.toKmp())
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func recordPlaybackStart(ownerID: String, songID: Int64, sourceID: Int64?) {
        kmpStore.recordPlaybackStart(
            ownerId: ownerID,
            trackId: songID,
            sourceId: sourceID.map { KotlinLong(value: $0) }
        )
    }

    func recordPlaybackDuration(
        ownerID: String,
        songID: Int64,
        sourceID: Int64?,
        sourceType: NeteasePlaybackReportSource = .list,
        seconds: Int,
        endReason: NeteasePlaybackReportEndReason = .playend,
        downloaded: Bool = false,
        recordedAt: Date = Date()
    ) {
        let storeBox = SendableBox(kmpStore)
        let sourceIdKmp = sourceID.map { KotlinLong(value: $0) }
        let sourceTypeKmp = sourceType.toKmp()
        let endReasonKmp = endReason.toKmp()
        let recordedAtMs = KMPBridge.epochMillis(from: recordedAt)
        Task {
            try? await storeBox.value.recordPlaybackDuration(
                ownerId: ownerID,
                trackId: songID,
                sourceId: sourceIdKmp,
                sourceType: sourceTypeKmp,
                seconds: Int32(seconds),
                endReason: endReasonKmp,
                downloaded: downloaded,
                recordedAtMs: recordedAtMs
            )
        }
    }

    func savePlaybackReportDraft(
        ownerID: String,
        songID: Int64,
        sourceID: Int64?,
        sourceType: NeteasePlaybackReportSource,
        seconds: Int,
        downloaded: Bool,
        recordedAt: Date = Date()
    ) {
        let storeBox = SendableBox(kmpStore)
        let sourceIdKmp = sourceID.map { KotlinLong(value: $0) }
        let sourceTypeKmp = sourceType.toKmp()
        let recordedAtMs = KMPBridge.epochMillis(from: recordedAt)
        Task {
            try? await storeBox.value.savePlaybackReportDraft(
                ownerId: ownerID,
                trackId: songID,
                sourceId: sourceIdKmp,
                sourceType: sourceTypeKmp,
                seconds: Int32(seconds),
                downloaded: downloaded,
                recordedAtMs: recordedAtMs
            )
        }
    }

    func clearPlaybackReportDraft() {
        let storeBox = SendableBox(kmpStore)
        Task {
            try? await storeBox.value.clearPlaybackReportDraft()
        }
    }

    func waitForPlaybackReports() async {
        try? await kmpStore.waitForPlaybackReports()
    }

    func flushPendingPlaybackReports(promoteDraft: Bool = false, now: Date = Date()) {
        kmpStore.flushPendingPlaybackReports(
            promoteDraft: promoteDraft,
            nowMs: KMPBridge.epochMillis(from: now)
        )
    }

    func flushPendingPlaybackReportsBeforeLogout(whileCurrent: @escaping @MainActor () -> Bool) async {
        let storeBox = SendableBox(kmpStore)
        let flag = CurrentSessionFlag(initial: whileCurrent())
        let pollTask = Task { @MainActor in
            while !Task.isCancelled {
                flag.set(whileCurrent())
                try? await Task.sleep(for: .milliseconds(25))
            }
        }
        defer {
            pollTask.cancel()
            flag.set(whileCurrent())
        }
        try? await Self.runFlushBeforeLogout(store: storeBox, flag: flag)
    }

    private nonisolated static func runFlushBeforeLogout(
        store: SendableBox<NeoMusicCore.NeteaseMusicStore>,
        flag: CurrentSessionFlag
    ) async throws {
        try await store.value.flushPendingPlaybackReportsBeforeLogout {
            KotlinBoolean(value: flag.get())
        }
    }
}

private final class CurrentSessionFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Bool

    init(initial: Bool) {
        self.value = initial
    }

    func get() -> Bool {
        lock.withLock { value }
    }

    func set(_ newValue: Bool) {
        lock.withLock { value = newValue }
    }
}
