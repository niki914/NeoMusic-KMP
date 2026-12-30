import Foundation
@preconcurrency import NeoMusicCore
import Observation

/// Lightweight session revision facade keeping `SearchMusicIntegration` aligned with KMP `SearchState.sessionRevision`.
@MainActor
final class SearchSessionScope {
    var revision = UUID()

    func isCurrent(_ revision: UUID) -> Bool {
        self.revision == revision && !Task.isCancelled
    }
}

/// Thin `@MainActor @Observable` adapter backed by KMP `NeoMusicCore.NeteaseSearchStore`.
@MainActor @Observable
final class NeteaseSearchStore {
    struct Request: Hashable, Sendable {
        let query: String
        let kind: NeteaseSearchKind
    }

    private(set) var request: Request?
    private(set) var page: NeteaseSearchPage?
    private(set) var suggestions = NeteaseSearchSuggestions(keywords: [], resources: [])
    private(set) var isLoading = false
    private(set) var isLoadingMore = false
    private(set) var error: String?
    private(set) var moreError: String?
    private(set) var suggestionError: String?
    private(set) var history: [String] = []
    private(set) var categories: [NeteaseSearchCategory] = []
    private(set) var isLoadingCategories = false
    private(set) var categoriesError: String?
    private(set) var category: String?
    private(set) var categoryPage: NeteaseSearchPage?
    private(set) var isLoadingCategory = false
    private(set) var isLoadingMoreCategory = false
    private(set) var categoryError: String?
    private(set) var categoryMoreError: String?
    private(set) var sessionID = UUID()
    private(set) var sessionOwnerID: String?
    private(set) var isChangingSession = false

    @ObservationIgnored var onArtworkChange: ((Set<URL>) -> Void)?
    @ObservationIgnored let sessionScope = SearchSessionScope()
    @ObservationIgnored let kmpRuntime: NeoMusicAppleRuntime
    @ObservationIgnored let kmpStore: NeoMusicCore.NeteaseSearchStore
    @ObservationIgnored private let ownsRuntime: Bool
    @ObservationIgnored private let ownedRootDirectory: URL?
    @ObservationIgnored let artworkCache: NeteaseArtworkCache
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private var stateTask: Task<Void, Never>?
    @ObservationIgnored private var effectTask: Task<Void, Never>?

    private var artworkScope: String { sessionOwnerID ?? "public" }

    internal init(
        kmpRuntime: NeoMusicAppleRuntime,
        artworkCache: NeteaseArtworkCache,
        defaults: UserDefaults = .standard
    ) {
        self.kmpRuntime = kmpRuntime
        self.kmpStore = kmpRuntime.searchStore
        self.ownsRuntime = false
        self.ownedRootDirectory = nil
        self.artworkCache = artworkCache
        self.defaults = defaults
        applyState(kmpStore.state.value)
        startObserving()
    }

    init(
        client: NeteaseSearchClient = .init(),
        defaults: UserDefaults = .standard,
        artworkCache: NeteaseArtworkCache = .shared
    ) {
        let rootDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("neomusic-search-store-\(UUID().uuidString)", isDirectory: true)
        let runtime = NeteaseMusicClient.makeIsolatedKmpRuntime(
            rootDirectory: rootDir,
            transport: client.transport,
            artworkCache: artworkCache.makeKmpArtworkCachePort(),
            defaults: defaults
        )
        self.kmpRuntime = runtime
        self.kmpStore = runtime.searchStore
        self.ownsRuntime = true
        self.ownedRootDirectory = rootDir
        self.artworkCache = artworkCache
        self.defaults = defaults
        applyState(kmpStore.state.value)
        startObserving()
    }

    isolated deinit {
        stateTask?.cancel()
        effectTask?.cancel()
        if ownsRuntime {
            kmpRuntime.close()
            if let ownedRootDirectory {
                try? FileManager.default.removeItem(at: ownedRootDirectory)
            }
        }
    }

    private func startObserving() {
        let storeBox = SendableBox(kmpStore)
        stateTask = Task { @MainActor [weak self] in
            for await next in storeBox.value.state {
                guard !Task.isCancelled, let self else { break }
                self.applyState(next)
            }
        }
        effectTask = Task { @MainActor [weak self] in
            for await effect in storeBox.value.effects {
                guard !Task.isCancelled, let self else { break }
                self.handleEffect(effect)
            }
        }
    }

    private func applyState(_ state: SearchState) {
        request = state.request.map { Request(query: $0.query, kind: NeteaseSearchKind(kmp: $0.kind)) }
        page = state.page.map(NeteaseSearchPage.init(kmp:))
        suggestions = NeteaseSearchSuggestions(kmp: state.suggestions)
        isLoading = state.isLoading
        isLoadingMore = state.isLoadingMore
        error = state.error
        moreError = state.moreError
        suggestionError = state.suggestionError
        history = state.history
        categories = state.categories.map(NeteaseSearchCategory.init(kmp:))
        isLoadingCategories = state.isLoadingCategories
        categoriesError = state.categoriesError
        category = state.category
        categoryPage = state.categoryPage.map(NeteaseSearchPage.init(kmp:))
        isLoadingCategory = state.isLoadingCategory
        isLoadingMoreCategory = state.isLoadingMoreCategory
        categoryError = state.categoryError
        categoryMoreError = state.categoryMoreError
        let nextRevision = KMPBridge.uuid(fromRevision: state.sessionRevision)
        sessionID = nextRevision
        sessionScope.revision = nextRevision
        sessionOwnerID = state.sessionOwnerId
        isChangingSession = state.isChangingSession
    }

    private func handleEffect(_ effect: any SearchEffect) {
        switch onEnum(of: effect) {
        case .artworkChanged(let changed):
            let urls = Set(changed.urls.compactMap(KMPBridge.url(from:)))
            if !urls.isEmpty { onArtworkChange?(urls) }
        }
    }

    func activate(_ session: NeteaseSavedSession?) async {
        guard !Task.isCancelled else { return }
        if let owner = session?.profile.userID {
            await artworkCache.restore(scope: String(owner))
        }
        try? await kmpStore.activate(session: session?.toKmp(), refresh: true)
    }

    func setSession(owner: Int64?, credential: NeteaseCredential?) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.setSession(
            owner: owner.map { KotlinLong(value: $0) },
            credential: credential?.toKmp()
        )
    }

    func cancelQuery() async {
        try? await kmpStore.cancelQuery()
    }

    func recent() async -> [String] {
        guard !isChangingSession else { return [] }
        // WHY: fresh KV read via loadHistory — the cached `history` only updates through the state flow and lags a just-removed entry.
        if let loaded = try? await kmpStore.loadHistory() {
            return loaded
        }
        return history
    }

    func record(_ query: String) {
        guard !isChangingSession else { return }
        let storeBox = SendableBox(kmpStore)
        Task { try? await storeBox.value.recordHistory(query: query) }
    }

    func removeHistory(_ query: String?) async {
        guard !isChangingSession, !Task.isCancelled else { return }
        try? await kmpStore.removeHistory(query: query)
    }

    func loadCategories(force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadCategories(force: force)
    }

    func openCategory(_ name: String, force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.openCategory(name: name, force: force)
    }

    func loadMoreCategory() async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadMoreCategory()
    }

    func suggest(_ query: String) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.suggest(query: query)
    }

    func search(_ query: String, kind: NeteaseSearchKind, force: Bool = false) async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.search(query: query, kind: kind.toKmp(), force: force)
    }

    func loadMore() async {
        guard !Task.isCancelled else { return }
        try? await kmpStore.loadMore()
    }

    func cachedArtwork(_ remote: URL) -> URL? {
        guard !isChangingSession else { return nil }
        return artworkCache.cachedURL(for: remote, scope: artworkScope)
    }

    func cachedArtworkFile(_ remote: URL) async -> URL? {
        guard !isChangingSession, !Task.isCancelled else { return nil }
        let revision = sessionID
        let owner = artworkScope
        let file = await artworkCache.cachedFileURL(for: remote, scope: owner)
        guard !isChangingSession, revision == sessionID, owner == artworkScope else { return nil }
        return file
    }

    func resolveArtworkFile(_ remote: URL, cachedOnly: Bool = false) async -> URL? {
        guard !isChangingSession, !Task.isCancelled else { return nil }
        let revision = sessionID
        let owner = artworkScope
        if let existing = await artworkCache.cachedFileURL(for: remote, scope: owner) {
            guard !isChangingSession, revision == sessionID, owner == artworkScope else { return nil }
            return existing
        }
        guard !cachedOnly, remote.scheme == "https" else { return nil }
        guard let file = try? await artworkCache.imageURL(for: remote, scope: owner, demand: .foreground),
              !isChangingSession, revision == sessionID, owner == artworkScope else { return nil }
        PerformanceDiagnostics.event("ArtworkReady")
        onArtworkChange?([remote])
        return file
    }

    func requestArtwork(_ remote: URL) {
        kmpStore.requestArtwork(remote: remote.absoluteString)
    }

    static func merging(_ old: NeteaseSearchPage, _ incoming: NeteaseSearchPage) -> NeteaseSearchPage {
        NeteaseSearchPage(
            kmp: NeoMusicCore.NeteaseSearchStore.companion.mergePages(
                old: old.toKmp(),
                incoming: incoming.toKmp()
            )
        )
    }
}
