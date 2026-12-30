import Foundation
@preconcurrency import NeoMusicCore
import Observation

/// Thin `@MainActor @Observable` adapter backed by KMP `NeoMusicCore.NeteaseArtistStore`.
@MainActor @Observable
final class NeteaseArtistStore {
    enum Change {
        case reset, artist(Int64), album(Int64), song(Int64)
        case subscribedArtists(Set<Int64>), subscribedAlbums(Set<Int64>), error(String)
    }

    enum ArtistDetailPart: String, CaseIterable {
        case profile = "artist", biography, releases, similar

        func key(for id: Int64) -> String { "\(rawValue):\(id)" }

        internal func toKmp() -> NeoMusicCore.ArtistDetailPart {
            switch self {
            case .profile: .profile
            case .biography: .biography
            case .releases: .releases
            case .similar: .similar
            }
        }
    }

    private(set) var userID: Int64?
    private(set) var isReady = false
    private(set) var sessionRevision = UUID()
    private(set) var rawSessionRevision: Int64 = 0
    private(set) var details: [Int64: NeteaseArtistDetail] = [:]
    private(set) var releases: [Int64: [NeteaseArtistAlbum]] = [:]
    private(set) var similar: [Int64: [NeteaseArtistReference]] = [:]
    private(set) var albums: [Int64: NeteaseArtistAlbumDetail] = [:]
    private(set) var subscribedArtists: [NeteaseArtistReference] = []
    private(set) var subscribedAlbums: [NeteaseArtistAlbum] = []
    private(set) var unhydratedSubscribedArtistIDs: Set<Int64> = []
    private(set) var unhydratedSubscribedAlbumIDs: Set<Int64> = []
    private(set) var errors: [String: String] = [:]

    var subscribedArtistIDs: Set<Int64> {
        Set(subscribedArtists.map(\.id)).union(unhydratedSubscribedArtistIDs)
    }

    var subscribedAlbumIDs: Set<Int64> {
        Set(subscribedAlbums.map(\.id)).union(unhydratedSubscribedAlbumIDs)
    }

    func isArtistSubscribed(_ id: Int64) -> Bool {
        subscribedArtists.contains { $0.id == id } || unhydratedSubscribedArtistIDs.contains(id)
    }

    func isAlbumSubscribed(_ id: Int64) -> Bool {
        subscribedAlbums.contains { $0.id == id } || unhydratedSubscribedAlbumIDs.contains(id)
    }

    @ObservationIgnored var onChange: (() -> Void)?
    @ObservationIgnored var onContentChange: ((Change) -> Void)?
    @ObservationIgnored var onArtworkFailure: ((URL) -> Void)?
    @ObservationIgnored var onArtworkChange: ((Set<URL>) -> Void)?

    @ObservationIgnored let kmpRuntime: NeoMusicAppleRuntime
    @ObservationIgnored let kmpStore: NeoMusicCore.NeteaseArtistStore
    @ObservationIgnored private let ownsRuntime: Bool
    @ObservationIgnored let artworkCache: NeteaseArtworkCache
    @ObservationIgnored private var stateTask: Task<Void, Never>?
    @ObservationIgnored private var effectTask: Task<Void, Never>?

    private var scope: String { userID.map(String.init) ?? "public" }

    internal init(kmpRuntime: NeoMusicAppleRuntime, artworkCache: NeteaseArtworkCache) {
        self.kmpRuntime = kmpRuntime
        self.kmpStore = kmpRuntime.artistStore
        self.ownsRuntime = false
        self.artworkCache = artworkCache
        applyState(kmpStore.state.value, notify: false)
        startObserving()
    }

    init(
        client: NeteaseMusicClient = NeteaseMusicClient(),
        directory: URL? = nil,
        artworkSession: URLSession? = nil,
        artworkCache: NeteaseArtworkCache? = nil
    ) {
        let hasCustomDirectory = directory != nil
        let rootDir = directory ?? AppStoragePaths.neteaseArtistsCache
        let resolvedArtwork = artworkCache ?? (
            (artworkSession != nil || hasCustomDirectory)
                ? NeteaseArtworkCache(directory: rootDir.appendingPathComponent("Artwork"), session: artworkSession)
                : .shared
        )
        let runtime = NeteaseMusicClient.makeIsolatedKmpRuntime(
            rootDirectory: rootDir,
            transport: client.transport,
            artworkCache: resolvedArtwork.makeKmpArtworkCachePort()
        )
        self.kmpRuntime = runtime
        self.kmpStore = runtime.artistStore
        self.ownsRuntime = true
        self.artworkCache = resolvedArtwork
        applyState(kmpStore.state.value, notify: false)
        startObserving()
    }

    isolated deinit {
        stateTask?.cancel()
        effectTask?.cancel()
        if ownsRuntime {
            kmpRuntime.close()
        }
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

    private func applyState(_ state: ArtistState, notify: Bool) {
        userID = state.userId?.int64Value
        isReady = state.isReady
        rawSessionRevision = state.sessionRevision
        sessionRevision = KMPBridge.uuid(fromRevision: state.sessionRevision)

        var mappedDetails: [Int64: NeteaseArtistDetail] = [:]
        mappedDetails.reserveCapacity(state.details.count)
        for (id, detail) in state.details {
            mappedDetails[id.int64Value] = NeteaseArtistDetail(kmp: detail)
        }
        details = mappedDetails

        var mappedReleases: [Int64: [NeteaseArtistAlbum]] = [:]
        mappedReleases.reserveCapacity(state.releases.count)
        for (id, items) in state.releases {
            mappedReleases[id.int64Value] = items.map(NeteaseArtistAlbum.init(kmp:))
        }
        releases = mappedReleases

        var mappedSimilar: [Int64: [NeteaseArtistReference]] = [:]
        mappedSimilar.reserveCapacity(state.similar.count)
        for (id, items) in state.similar {
            mappedSimilar[id.int64Value] = items.map(NeteaseArtistReference.init(kmp:))
        }
        similar = mappedSimilar

        var mappedAlbums: [Int64: NeteaseArtistAlbumDetail] = [:]
        mappedAlbums.reserveCapacity(state.albums.count)
        for (id, detail) in state.albums {
            mappedAlbums[id.int64Value] = NeteaseArtistAlbumDetail(kmp: detail)
        }
        albums = mappedAlbums

        subscribedArtists = state.subscribedArtists.map(NeteaseArtistReference.init(kmp:))
        subscribedAlbums = state.subscribedAlbums.map(NeteaseArtistAlbum.init(kmp:))
        unhydratedSubscribedArtistIDs = Set(state.unhydratedSubscribedArtistIds.map(\.int64Value))
        unhydratedSubscribedAlbumIDs = Set(state.unhydratedSubscribedAlbumIds.map(\.int64Value))
        errors = state.errors
        if notify { onChange?() }
    }

    private func handleEffect(_ effect: any ArtistEffect) {
        switch onEnum(of: effect) {
        case .reset:
            onContentChange?(.reset)
            onChange?()
        case .artistUpdated(let updated):
            onContentChange?(.artist(updated.artistId))
            onChange?()
        case .albumUpdated(let updated):
            onContentChange?(.album(updated.albumId))
            onChange?()
        case .trackUpdated(let updated):
            onContentChange?(.song(updated.trackId))
            onChange?()
        case .subscribedArtistsUpdated(let updated):
            onContentChange?(.subscribedArtists(Set(updated.ids.map(\.int64Value))))
            onChange?()
        case .subscribedAlbumsUpdated(let updated):
            onContentChange?(.subscribedAlbums(Set(updated.ids.map(\.int64Value))))
            onChange?()
        case .errorChanged(let changed):
            onContentChange?(.error(changed.key))
            onChange?()
        case .artworkChanged(let changed):
            let urls = Set(changed.urls.compactMap(KMPBridge.url(from:)))
            if !urls.isEmpty { onArtworkChange?(urls) }
        case .artworkFailed(let failed):
            if let url = KMPBridge.url(from: failed.url) { onArtworkFailure?(url) }
        }
    }

    func activate(_ session: NeteaseSavedSession?, refresh: Bool = true) async {
        guard !Task.isCancelled else { return }
        if let owner = session?.profile.userID {
            await artworkCache.restore(scope: String(owner))
        }
        try? await kmpStore.activate(session: session?.toKmp(), refresh: refresh)
    }

    func invalidate() async {
        try? await kmpStore.invalidate()
    }

    func refresh(force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.refresh(force: force)
    }

    func loadArtist(id: Int64, force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadArtist(id: id, force: force)
    }

    func loadArtistSongs(id: Int64, force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadArtistSongs(id: id, force: force)
    }

    func retryArtistDetail(_ part: ArtistDetailPart, id: Int64) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.retryArtistDetail(part: part.toKmp(), id: id)
    }

    func loadAlbum(id: Int64, force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadAlbum(id: id, force: force)
    }

    func song(id: Int64) async throws -> NeteaseMusicSong {
        do {
            let track = try await kmpStore.track(id: id)
            return NeteaseMusicSong(kmp: track)
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    func prepareArtistPlayback(id: Int64) async -> Bool {
        guard !Task.isCancelled else { return false }
        return (try? await kmpStore.prepareArtistPlayback(id: id))?.boolValue ?? false
    }

    func prepareAlbumPlayback(id: Int64) async -> Bool {
        guard !Task.isCancelled else { return false }
        return (try? await kmpStore.prepareAlbumPlayback(id: id))?.boolValue ?? false
    }

    func setArtistSubscribed(id: Int64, subscribed: Bool) async throws {
        do {
            try await kmpStore.setArtistSubscribed(id: id, subscribed: subscribed)
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    func setAlbumSubscribed(id: Int64, subscribed: Bool) async throws {
        do {
            try await kmpStore.setAlbumSubscribed(id: id, subscribed: subscribed)
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    func cachedSong(_ id: Int64) -> NeteaseMusicSong? {
        kmpStore.cachedTrack(id: id).map(NeteaseMusicSong.init(kmp:))
    }

    var cachedSongs: [NeteaseMusicSong] {
        kmpStore.cachedTracks().map(NeteaseMusicSong.init(kmp:))
    }

    func restoreCachedSongs(ids: Set<Int64>) async -> [NeteaseMusicSong] {
        guard !Task.isCancelled, !ids.isEmpty else { return [] }
        let kmpIds = Set(ids.map { KotlinLong(value: $0) })
        let tracks = (try? await kmpStore.restoreCachedTracks(ids: kmpIds)) ?? []
        return tracks.map(NeteaseMusicSong.init(kmp:))
    }

    func albumAddedDate(_ id: Int64) -> Date? {
        KMPBridge.optionalDate(epochMillis: kmpStore.albumAddedAtMs(albumId: id))
    }

    func knownPortraitURL(_ id: Int64) -> URL? {
        KMPBridge.url(from: kmpStore.knownPortraitUrl(artistId: id))
    }

    func libraryPortraitFile(_ id: Int64) -> URL? {
        kmpStore.libraryPortraitFile(artistId: id).map { URL(fileURLWithPath: $0) }
    }

    func prepareLibraryPortrait(_ id: Int64) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.prepareLibraryPortrait(artistId: id)
    }

    func restoreCachedLibraryPortrait(_ id: Int64, session token: UUID) async -> URL? {
        guard isReady, sessionRevision == token, !Task.isCancelled else { return nil }
        guard let path = try? await kmpStore.restoreCachedLibraryPortrait(
            artistId: id,
            expectedRevision: rawSessionRevision
        ) else { return nil }
        return URL(fileURLWithPath: path)
    }

    func cachedArtworkURL(_ remote: URL) -> URL? {
        artworkCache.cachedURL(for: remote, scope: scope)
    }

    func cachedArtworkFile(_ remote: URL) async -> URL? {
        guard isReady, !Task.isCancelled else { return nil }
        let revision = sessionRevision
        let owner = scope
        let file = await artworkCache.cachedFileURL(for: remote, scope: owner)
        guard isReady, revision == sessionRevision, owner == scope else { return nil }
        return file
    }

    func resolveArtworkFile(_ remote: URL, cachedOnly: Bool = false) async -> URL? {
        guard isReady, !Task.isCancelled else { return nil }
        let revision = sessionRevision
        let owner = scope
        if let existing = await artworkCache.cachedFileURL(for: remote, scope: owner) {
            guard isReady, revision == sessionRevision, owner == scope else { return nil }
            return existing
        }
        guard !cachedOnly, remote.scheme == "https" else { return nil }
        guard let file = try? await artworkCache.imageURL(for: remote, scope: owner, demand: .foreground),
              isReady, revision == sessionRevision, owner == scope else { return nil }
        PerformanceDiagnostics.event("ArtworkReady")
        onArtworkChange?([remote])
        return file
    }

    func requestArtwork(_ urls: [URL], demand: NeteaseArtworkCache.Demand = .standard) {
        let kmpDemand: ArtworkDemand = switch demand {
        case .prefetch: .prefetch
        case .standard: .standard
        case .foreground: .foreground
        }
        kmpStore.requestArtwork(urls: urls.map(\.absoluteString), demand: kmpDemand)
    }

    func waitForCacheWrites() async {
        try? await kmpStore.waitForCacheWrites()
    }
}
