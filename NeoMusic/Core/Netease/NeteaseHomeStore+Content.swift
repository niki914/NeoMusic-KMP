import Foundation
@preconcurrency import NeoMusicCore

extension NeteaseHomeStore {
    var cachedSongs: [NeteaseMusicSong] {
        _ = songCatalogRevision
        return kmpStore.cachedTracks.map(NeteaseMusicSong.init(kmp:))
    }

    func ensureStyleCategoriesLoaded() async {
        try? await kmpStore.ensureStyleCategoriesLoaded()
        applyState(kmpStore.state.value)
    }

    func loadStyleDailySnapshot(force: Bool = false) async throws -> NeteaseStyleDailySnapshot {
        do {
            let snapshot = try await kmpStore.loadStyleDailySnapshot(force: force)
            applyState(kmpStore.state.value)
            return NeteaseStyleDailySnapshot(kmp: snapshot)
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func selectStyleDailyTag(_ tag: NeteaseStyleTag) async throws -> NeteaseStyleDailySnapshot {
        do {
            let snapshot = try await kmpStore.selectStyleDailyTag(
                categoryId: tag.categoryID,
                tagIds: [KotlinLong(longLong: tag.tagID)],
                fallbackTags: [tag.toKmp()]
            )
            applyState(kmpStore.state.value)
            return NeteaseStyleDailySnapshot(kmp: snapshot)
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func restoreCachedSongs(ids: Set<Int64>) async -> [NeteaseMusicSong] {
        guard !ids.isEmpty, !Task.isCancelled else { return [] }
        let kmpIDs = Set(ids.map(KotlinLong.init(longLong:)))
        guard let tracks = try? await kmpStore.restoreCachedTracks(ids: kmpIDs) else { return [] }
        return tracks.map(NeteaseMusicSong.init(kmp:))
    }

    func dailySnapshot(id: String) -> NeteaseDailySnapshot? {
        _ = daily
        return kmpStore.dailySnapshot(key: id).map(NeteaseDailySnapshot.init(kmp:))
    }

    func dailySnapshot(date: String) -> NeteaseDailySnapshot? {
        _ = daily
        return kmpStore.dailySnapshot(key: date).map(NeteaseDailySnapshot.init(kmp:))
    }

    func cachedDetail(id: Int64) -> NeteasePlaylistDetail? {
        _ = detailsRevision
        return kmpStore.cachedDetail(id: id).map(NeteasePlaylistDetail.init(kmp:))
    }

    func loadDailySnapshot(id: String) async throws -> NeteaseDailySnapshot? {
        do {
            let snapshot = try await kmpStore.loadDailySnapshot(id: id)
            applyState(kmpStore.state.value)
            return snapshot.map(NeteaseDailySnapshot.init(kmp:))
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func restoreCachedDetail(id: Int64, publish: Bool = true) async throws -> NeteasePlaylistDetail? {
        do {
            let detail = try await kmpStore.restoreCachedDetail(id: id, publish: publish)
            applyState(kmpStore.state.value)
            return detail.map(NeteasePlaylistDetail.init(kmp:))
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func cachedPlaylistCoverFile(id: Int64, owner: Int64) async -> URL? {
        guard let path = try? await kmpStore.cachedPlaylistCoverFile(id: id, owner: owner) else {
            return nil
        }
        return URL(fileURLWithPath: path)
    }

    func playlistArtworkFile(id: Int64) async throws -> URL? {
        do {
            guard let path = try await kmpStore.playlistArtworkFile(id: id) else { return nil }
            return URL(fileURLWithPath: path)
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    func detail(id: Int64, force: Bool = false) async throws -> NeteasePlaylistDetail {
        do {
            let value = try await kmpStore.detail(id: id, force: force)
            applyState(kmpStore.state.value)
            return NeteasePlaylistDetail(kmp: value)
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func loadMoreDetail(id: Int64) async throws -> NeteasePlaylistDetail {
        do {
            let value = try await kmpStore.loadMoreDetail(id: id)
            applyState(kmpStore.state.value)
            return NeteasePlaylistDetail(kmp: value)
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func completeDetail(id: Int64) async throws -> NeteasePlaylistDetail {
        do {
            let value = try await kmpStore.completeDetail(id: id)
            applyState(kmpStore.state.value)
            return NeteasePlaylistDetail(kmp: value)
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func cachedArtworkURL(remote: URL) -> URL? {
        KMPBridge.url(from: kmpStore.cachedArtworkUrl(remote: remote.absoluteString))
    }

    func cachedArtworkFile(_ remote: URL) async -> URL? {
        guard let path = try? await kmpStore.cachedArtworkFile(remote: remote.absoluteString) else {
            return nil
        }
        return URL(fileURLWithPath: path)
    }

    func resolveArtworkFile(_ remote: URL, cachedOnly: Bool = false) async -> URL? {
        guard let path = try? await kmpStore.resolveArtworkFile(
            remote: remote.absoluteString,
            cachedOnly: cachedOnly
        ) else {
            return nil
        }
        return URL(fileURLWithPath: path)
    }

    func ribbonArtworkFile(_ remote: URL) async -> URL? {
        if let file = cachedArtworkURL(remote: remote) { return file }
        let revision = sessionRevision
        if let file = await resolveArtworkFile(remote) { return file }
        guard sessionRevision == revision else { return nil }
        // Animated cards have no image view to retry a failed cover load.
        do { try await Task.sleep(for: .seconds(1)) } catch { return nil }
        guard sessionRevision == revision else { return nil }
        return await resolveArtworkFile(remote)
    }

    func requestDisplayedArtwork() {
        kmpStore.requestDisplayedArtwork()
    }

    func requestArtwork(
        _ urls: [URL],
        notifyCached: Bool = true,
        demand: NeteaseArtworkCache.Demand = .standard
    ) {
        let kmpDemand: ArtworkDemand = switch demand {
        case .prefetch: .prefetch
        case .standard: .standard
        case .foreground: .foreground
        }
        kmpStore.requestArtwork(
            urls: urls.map(\.absoluteString),
            notifyCached: notifyCached,
            demand: kmpDemand
        )
    }

    var canRequestQueueArtwork: Bool {
        _ = restored
        _ = userID
        return kmpStore.canRequestQueueArtwork
    }

    func requestQueueArtwork(
        _ remote: URL,
        foreground: Bool,
        after pending: Task<Void, Never>? = nil
    ) -> Task<Void, Never>? {
        guard canRequestQueueArtwork, remote.scheme == "https", !Task.isCancelled else {
            pending?.cancel()
            return nil
        }
        if pending == nil, cachedArtworkURL(remote: remote) != nil {
            onArtworkChange?([remote])
            return nil
        }
        let storeBox = kmpStoreBox
        let urlString = remote.absoluteString
        let jobBox = LockedJobBox()
        return Task {
            if let pending {
                await withTaskCancellationHandler {
                    await pending.value
                } onCancel: {
                    pending.cancel()
                }
                guard !Task.isCancelled else { return }
            }
            await withTaskCancellationHandler {
                guard !Task.isCancelled else { return }
                let job = storeBox.value.requestQueueArtwork(
                    remote: urlString,
                    foreground: foreground,
                    after: nil
                )
                guard let job else { return }
                jobBox.set(job)
                if Task.isCancelled {
                    job.cancel(cause: nil)
                    return
                }
                try? await job.join()
            } onCancel: {
                jobBox.cancel()
            }
        }
    }

    func flush() async {
        try? await kmpStore.flush()
    }

    #if DEBUG
    func rawFeedDiagnosticReport() async throws -> String {
        var lines: [String] = [
            "接口：KMP 首页推荐流 (NeoMusicCore.NeteaseHomeStore)",
            "登录状态：\(userID == nil ? "未登录（匿名）" : "已登录（userID=\(userID ?? 0)）")",
            ""
        ]
        if !heroCards.isEmpty {
            lines.append("【首屏大卡】(\(heroCards.count) 张)")
            for (idx, card) in heroCards.enumerated() {
                lines.append("  \(idx + 1). [\(card.kind.rawValue)] \(card.eyebrow) | \(card.title)")
            }
            lines.append("")
        }
        let blocks = feed?.blocks ?? []
        lines.append("【推荐流板块】(\(blocks.count) 栏)")
        for (idx, block) in blocks.enumerated() {
            let kind = block.shelfKind?.rawValue ?? "none"
            let samples = block.resources.prefix(4).map(\.title).joined(separator: " / ")
            lines.append(String(format: "[%02d] %@ | kind=%@ | %@ (%d 项)",
                                idx + 1, block.blockCode, kind, block.title, block.resources.count))
            if !samples.isEmpty {
                lines.append("     样本：\(samples)")
            }
        }
        if let feedError, !feedError.isEmpty {
            lines.append("")
            lines.append("【最近错误】\(feedError)")
        }
        return lines.joined(separator: "\n")
    }
    #endif
}

private final class LockedJobBox: @unchecked Sendable {
    private let lock = NSLock()
    private var job: (any Kotlinx_coroutines_coreJob)?
    private var cancelled = false

    func set(_ newJob: any Kotlinx_coroutines_coreJob) {
        let shouldCancel: Bool
        lock.lock()
        if cancelled {
            shouldCancel = true
        } else {
            job = newJob
            shouldCancel = false
        }
        lock.unlock()
        if shouldCancel {
            newJob.cancel(cause: nil)
        }
    }

    func cancel() {
        let active: (any Kotlinx_coroutines_coreJob)?
        lock.lock()
        cancelled = true
        active = job
        job = nil
        lock.unlock()
        active?.cancel(cause: nil)
    }
}
