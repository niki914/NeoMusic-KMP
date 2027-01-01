import Foundation
@preconcurrency import NeoMusicCore
import Observation

@MainActor @Observable
final class NeteaseAccount {
    let music: NeteaseMusicStore?
    let home: NeteaseHomeStore?
    let artists: NeteaseArtistStore?
    let downloads: NeteaseDownloadStore?
    let search: NeteaseSearchStore?

    enum ValidationState: Equatable {
        case signedOut, validating, valid, unverified, requiresLogin
    }

    enum RestoredPlaybackIdentity: Equatable {
        case pending, signedOut, signedIn(String)
    }

    enum QRLoginPhase: Equatable, Sendable {
        case idle, loading, waiting, scanned, confirming, confirmed, expired, failed
    }

    struct QRLoginState: Equatable, Sendable {
        let phase: QRLoginPhase
        let unikey: String?
        let qrURL: String?
        let remainingSeconds: Int
        let retrying: Bool
        let scannedNickname: String?
        let scannedAvatarURL: URL?
        let error: String?

        static let idle = QRLoginState(
            phase: .idle,
            unikey: nil,
            qrURL: nil,
            remainingSeconds: 0,
            retrying: false,
            scannedNickname: nil,
            scannedAvatarURL: nil,
            error: nil
        )
    }

    enum QRLoginTestStatus: Sendable {
        case waiting
        case scanned(nickname: String?, avatarURL: URL?)
        case expired
        case confirmed(NeteaseCredential)
    }

    private(set) var restoredPlaybackIdentity: RestoredPlaybackIdentity = .pending
    private(set) var profile: NeteaseProfile?
    private(set) var sessionOwnerID: Int64?
    private(set) var avatarData: Data?
    private(set) var avatarToken = UUID()
    private(set) var startupAvatarData: Data?
    private(set) var validationState: ValidationState = .signedOut
    private(set) var qrLogin: QRLoginState = .idle
    private(set) var error: String?
    private(set) var errorTechnicalDetails: String?
    private(set) var isAuthenticating = false
    private(set) var isLoggingOut = false
    private(set) var hasRestored = false

    @ObservationIgnored private let runtimeBox: SendableBox<NeoMusicAppleRuntime>
    @ObservationIgnored private let ownedTempRoot: URL?
    @ObservationIgnored private let kmpStoreBox: SendableBox<NeoMusicCore.NeteaseAccountStore>
    @ObservationIgnored private var kmpStore: NeoMusicCore.NeteaseAccountStore { kmpStoreBox.value }
    @ObservationIgnored private let ownsKmpStore: Bool
    @ObservationIgnored private var lastAvatarTokenString = ""
    @ObservationIgnored private var stateTask: Task<Void, Never>?
    @ObservationIgnored private var effectsTask: Task<Void, Never>?
    @ObservationIgnored private var isClosed = false

    private init(
        runtime: NeoMusicAppleRuntime,
        kmpStore: NeoMusicCore.NeteaseAccountStore,
        ownsKmpStore: Bool,
        ownedTempRoot: URL?,
        music: NeteaseMusicStore?,
        home: NeteaseHomeStore?,
        artists: NeteaseArtistStore?,
        downloads: NeteaseDownloadStore?,
        search: NeteaseSearchStore?
    ) {
        self.runtimeBox = SendableBox(runtime)
        self.ownedTempRoot = ownedTempRoot
        self.kmpStoreBox = SendableBox(kmpStore)
        self.ownsKmpStore = ownsKmpStore
        self.music = music
        self.home = home
        self.artists = artists
        self.downloads = downloads
        self.search = search
        applyState(kmpStore.state.value)
        startObserving()
    }

    convenience init(
        client: NeteaseAccountClient,
        credentialStore: NeteaseCredentialStore,
        avatarClient: NeteaseAvatarClient,
        avatarSnapshotStore: NeteaseAvatarSnapshotStore = NeteaseAvatarSnapshotStore()
    ) {
        let paths = NeoMusicApplePaths.companion.defaultSandbox()
        let artworkCache = NeteaseArtworkCache.shared
        let downloadTransport = NeteaseDownloadTransport.shared
        let defaults = UserDefaults.standard
        let runtime = NeoMusicAppleRuntime.companion.create(
            paths: paths,
            credentialStore: credentialStore.makeKmpCredentialStore(),
            artworkCache: artworkCache.makeKmpArtworkCachePort(),
            networkPathMonitor: nil,
            downloadTransport: downloadTransport.makeKmpDownloadTransport(),
            audioPostProcessor: NeteaseDownloadStore.makeKmpAudioPostProcessor(
                downloadsDirectory: URL(fileURLWithPath: paths.downloadsDir, isDirectory: true)
            ),
            artworkFetcher: NeteaseDownloadStore.makeKmpArtworkFetcher(),
            avatarLoader: avatarClient.makeKmpAvatarLoader(),
            startupAvatar: avatarSnapshotStore.makeKmpStartupAvatarPort(),
            sessionConfiguration: client.sessionConfiguration,
            deviceId: client.deviceID,
            keyValueStore: UserDefaultsKeyValueStoreAdapter(defaults: defaults),
            clock: SystemFeatureClock.shared,
            networkTypeDebounceMs: 3_000,
            featureLogger: AppLoggerFeatureLogger()
        )
        let streamCache = OnlineAudioCacheStore(
            kmpStore: runtime.audioCacheStore,
            root: URL(fileURLWithPath: paths.audioCacheDir, isDirectory: true),
            defaults: defaults
        )
        let music = NeteaseMusicStore(
            kmpRuntime: runtime,
            artworkCache: artworkCache,
            streamCache: streamCache,
            defaults: defaults,
            networkTypeDebounce: .seconds(3)
        )
        let home = NeteaseHomeStore(kmpRuntime: runtime, artworkCache: artworkCache)
        let artists = NeteaseArtistStore(kmpRuntime: runtime, artworkCache: artworkCache)
        let search = NeteaseSearchStore(kmpRuntime: runtime, artworkCache: artworkCache, defaults: defaults)
        let downloads = NeteaseDownloadStore(
            kmpRuntime: runtime,
            transport: downloadTransport,
            defaults: defaults,
            musicDirectory: URL(fileURLWithPath: paths.musicDir, isDirectory: true)
        )
        self.init(
            runtime: runtime,
            kmpStore: runtime.accountStore,
            ownsKmpStore: false,
            ownedTempRoot: nil,
            music: music,
            home: home,
            artists: artists,
            downloads: downloads,
            search: search
        )
        music.observeNonCellularPath { [weak downloads] unavailable in
            downloads?.updateNonCellularPath(unavailable: unavailable)
        }
    }

    convenience init(
        readSession: @escaping @MainActor () async throws -> NeteaseSavedSession?,
        saveSession: @escaping @MainActor (NeteaseSavedSession) async throws -> Void,
        deleteSession: @escaping @MainActor () async throws -> Void,
        validateCredential: @escaping @MainActor (NeteaseCredential) async throws -> NeteaseProfile,
        cachedAvatar: @escaping @MainActor (URL) async -> Data?,
        loadAvatar: @escaping @MainActor (URL) async throws -> Data,
        clearAvatarCache: @escaping @MainActor () -> Void,
        clearSessionCookies: @escaping @MainActor (NeteaseCredential) async throws -> Void = { _ in },
        startupAvatar: NeteaseAvatarSnapshot? = nil,
        loadStartupAvatar: @escaping @Sendable () async -> NeteaseAvatarSnapshot? = { nil },
        music: NeteaseMusicStore? = nil,
        home: NeteaseHomeStore? = nil,
        artists: NeteaseArtistStore? = nil,
        downloads: NeteaseDownloadStore? = nil,
        search: NeteaseSearchStore? = nil,
        saveAvatarSnapshot: @escaping @MainActor (Data, NeteaseProfile) async -> Void = { _, _ in },
        createQrKey: (@MainActor () async throws -> String)? = nil,
        checkQrStatus: (@MainActor (String) async throws -> QRLoginTestStatus)? = nil,
        buildQrUrl: @escaping @Sendable (String) -> String = { "qr://login?codekey=\($0)" },
        qrDelayMillis: @escaping @Sendable (Int64) async throws -> Void = { millis in
            if millis > 0 { try await Task.sleep(for: .milliseconds(millis)) }
        }
    ) {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("neomusic-account-bridge-\(UUID().uuidString)", isDirectory: true)
        let paths = NeoMusicApplePaths.companion.under(rootDir: tempRoot.path)
        let credentialAdapter = ClosureCredentialStoreAdapter(
            read: { try await readSession() },
            save: { session in try await saveSession(session) },
            delete: { try await deleteSession() }
        )
        let gatewayAdapter = ClosureAccountGatewayAdapter(
            validateCredential: validateCredential,
            clearSessionCookies: clearSessionCookies
        )
        let avatarAdapter = ClosureAvatarLoaderAdapter(
            cachedAvatar: cachedAvatar,
            loadAvatar: loadAvatar,
            clearAvatarCache: clearAvatarCache
        )
        let startupAvatarAdapter = ClosureStartupAvatarAdapter(
            loadSnapshot: loadStartupAvatar,
            saveSnapshot: saveAvatarSnapshot,
            clearSnapshot: clearAvatarCache
        )
        let runtime = NeoMusicAppleRuntime.companion.create(
            paths: paths,
            credentialStore: credentialAdapter,
            artworkCache: nil,
            networkPathMonitor: nil,
            downloadTransport: NoOpAccountDownloadTransport(),
            audioPostProcessor: NoOpAccountAudioPostProcessor(),
            artworkFetcher: nil,
            avatarLoader: avatarAdapter,
            startupAvatar: startupAvatarAdapter,
            sessionConfiguration: nil,
            deviceId: "test-account-bridge",
            keyValueStore: nil,
            clock: SystemFeatureClock.shared,
            networkTypeDebounceMs: 0,
            featureLogger: AppLoggerFeatureLogger()
        )
        let initialSnapshot = startupAvatar.map { snapshot in
            AccountAvatarSnapshot(
                userId: snapshot.userID,
                avatarUrl: snapshot.avatarURL.absoluteString,
                imageBytes: KMPBridge.byteArray(from: snapshot.data)
            )
        }
        let musicPort = music.map(ClosureMusicSessionPortAdapter.init(store:))
        let homePort = home.map { homeStore in
            ClosureRefreshableSessionPortAdapter(
                activate: { store, session, refresh in await store.activate(session, refresh: refresh) },
                refreshAfterLogin: { store in await store.refresh(force: true) },
                setAuthHandler: { store, handler in store.kmpStoreBox.value.setOnAuthenticationRequired(handler: handler) },
                store: homeStore
            )
        }
        let artistsPort = artists.map { artistStore in
            ClosureRefreshableSessionPortAdapter(
                activate: { store, session, refresh in await store.activate(session, refresh: refresh) },
                refreshAfterLogin: { store in await store.refresh() },
                setAuthHandler: { store, handler in store.kmpStore.setOnAuthenticationRequired(handler: handler) },
                store: artistStore
            )
        }
        let downloadsPort = downloads.map(ClosureDownloadSessionPortAdapter.init(store:))
        let searchPort = search.map { searchStore in
            ClosureSessionStorePortAdapter(
                activate: { store, session, _ in await store.activate(session) },
                setAuthHandler: { store, handler in store.kmpStore.setOnAuthenticationRequired(handler: handler) },
                store: searchStore
            )
        }
        let qrGatewayAdapter: ClosureQrLoginGatewayAdapter?
        if let createQrKey, let checkQrStatus {
            qrGatewayAdapter = ClosureQrLoginGatewayAdapter(
                createQrKey: createQrKey,
                checkQrStatus: checkQrStatus,
                buildQrUrl: buildQrUrl
            )
        } else {
            qrGatewayAdapter = nil
        }
        let qrDelayAdapter = ClosureDelayMillisAdapter(delay: qrDelayMillis)
        let kmpStore = NeoMusicCore.NeteaseAccountStore(
            accountGateway: gatewayAdapter,
            credentialStore: credentialAdapter,
            scope: runtime.accountStore.scope,
            music: musicPort,
            home: homePort,
            artists: artistsPort,
            downloads: downloadsPort,
            search: searchPort,
            avatarLoader: avatarAdapter,
            startupAvatarPort: startupAvatarAdapter,
            initialStartupAvatar: initialSnapshot,
            uuidGenerator: RandomUuidGenerator.shared,
            qrLoginGateway: qrGatewayAdapter,
            qrDelayMillis: qrDelayAdapter
        )
        self.init(
            runtime: runtime,
            kmpStore: kmpStore,
            ownsKmpStore: true,
            ownedTempRoot: tempRoot,
            music: music,
            home: home,
            artists: artists,
            downloads: downloads,
            search: search
        )
    }

    deinit {
        isClosed = true
        stateTask?.cancel()
        effectsTask?.cancel()
        if ownsKmpStore {
            kmpStoreBox.value.close()
        }
        runtimeBox.value.close()
        if let ownedTempRoot {
            try? FileManager.default.removeItem(at: ownedTempRoot)
        }
    }

    func restore() async {
        try? await runtimeBox.value.audioCacheStore.loadPreferences()
        try? await runtimeBox.value.musicStore.loadPreferences()
        try? await kmpStore.restore()
        applyState(kmpStore.state.value)
    }

    func restoreCachedContent() async {
        try? await runtimeBox.value.audioCacheStore.loadPreferences()
        try? await runtimeBox.value.musicStore.loadPreferences()
        try? await kmpStore.restoreCachedContent()
        applyState(kmpStore.state.value)
    }

    func resumeRestoredDownloads() async {
        try? await kmpStore.resumeRestoredDownloads()
        applyState(kmpStore.state.value)
    }

    func restoreHomeCachedContent() async {
        try? await kmpStore.restoreHomeCachedContent()
        applyState(kmpStore.state.value)
    }

    func revalidate(refreshHome: Bool = true) async {
        try? await kmpStore.revalidate(refreshHome: refreshHome)
        applyState(kmpStore.state.value)
    }

    func recheckAuthentication() async {
        try? await kmpStore.recheckAuthentication()
        applyState(kmpStore.state.value)
    }

    func completeLogin(credential: NeteaseCredential) async throws {
        do {
            try await kmpStore.completeLogin(credential: credential.toKmp())
            applyState(kmpStore.state.value)
        } catch is CancellationError {
            applyState(kmpStore.state.value)
            throw CancellationError()
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapAccountError(error)
        }
    }

    func logout() async throws {
        do {
            try await kmpStore.logout()
            applyState(kmpStore.state.value)
        } catch is CancellationError {
            applyState(kmpStore.state.value)
            throw CancellationError()
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func startQrLogin() {
        kmpStore.startQrLogin()
        applyState(kmpStore.state.value)
    }

    func refreshQrLogin() {
        kmpStore.refreshQrLogin()
        applyState(kmpStore.state.value)
    }

    func retryQrLogin() {
        kmpStore.retryQrLogin()
        applyState(kmpStore.state.value)
    }

    func cancelQrLogin() {
        kmpStore.cancelQrLogin()
        applyState(kmpStore.state.value)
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
                case .loginSucceeded:
                    AppLogger.account.notice("action.account.login.success")
                case .loginFailed(let failed):
                    AppLogger.account.error("account.login.failed message=\(failed.message, privacy: .public)")
                case .logoutSucceeded:
                    AppLogger.account.notice("action.account.logout.success")
                case .logoutFailed(let failed):
                    AppLogger.account.error("account.logout.failed message=\(failed.message, privacy: .public)")
                case .requiresLogin:
                    AppLogger.account.notice("account.session.rejected")
                }
            }
        }
    }

    private func applyState(_ state: AccountState) {
        let nextProfile = state.profile.map(NeteaseProfile.init(kmp:))
        if profile != nextProfile { profile = nextProfile }

        let nextOwner = kmpStore.sessionOwnerId?.int64Value
        if sessionOwnerID != nextOwner { sessionOwnerID = nextOwner }

        let nextTokenString = state.avatarToken
        if nextTokenString != lastAvatarTokenString || (state.avatarBytes != nil) != (avatarData != nil) {
            lastAvatarTokenString = nextTokenString
            avatarData = state.avatarBytes.map(KMPBridge.data(from:))
            startupAvatarData = kmpStore.startupAvatarBytes.map(KMPBridge.data(from:))
            avatarToken = nextTokenString.isEmpty ? UUID() : KMPBridge.uuid(fromString: nextTokenString)
        }

        let nextValidation = Self.mapValidationState(state.validationState)
        if validationState != nextValidation { validationState = nextValidation }

        let nextQrLogin = Self.mapQrLoginState(state.qrLogin)
        if qrLogin != nextQrLogin { qrLogin = nextQrLogin }

        if error != state.error { error = state.error }
        if errorTechnicalDetails != state.errorTechnicalDetails {
            errorTechnicalDetails = state.errorTechnicalDetails
        }
        if isAuthenticating != state.isAuthenticating { isAuthenticating = state.isAuthenticating }
        if isLoggingOut != state.isLoggingOut { isLoggingOut = state.isLoggingOut }
        if hasRestored != state.hasRestored { hasRestored = state.hasRestored }

        let nextIdentity: RestoredPlaybackIdentity
        switch onEnum(of: state.restoredPlaybackIdentity) {
        case .pending:
            nextIdentity = .pending
        case .signedOut:
            nextIdentity = .signedOut
        case .signedIn(let signedIn):
            nextIdentity = .signedIn(signedIn.accountKey)
        }
        if restoredPlaybackIdentity != nextIdentity {
            restoredPlaybackIdentity = nextIdentity
        }
    }

    private static func mapValidationState(_ state: AccountValidationState) -> ValidationState {
        switch state {
        case .signedOut: .signedOut
        case .validating: .validating
        case .valid: .valid
        case .unverified: .unverified
        case .requiresLogin: .requiresLogin
        }
    }

    private static func mapQrLoginState(_ state: QrLoginState) -> QRLoginState {
        QRLoginState(
            phase: mapQrLoginPhase(state.phase),
            unikey: state.unikey,
            qrURL: state.qrUrl,
            remainingSeconds: Int(state.remainingSeconds),
            retrying: state.retrying,
            scannedNickname: state.scannedNickname,
            scannedAvatarURL: state.scannedAvatarUrl.flatMap(KMPBridge.url(from:)),
            error: state.error
        )
    }

    private static func mapQrLoginPhase(_ phase: QrLoginPhase) -> QRLoginPhase {
        switch phase {
        case .idle: .idle
        case .loading: .loading
        case .waiting: .waiting
        case .scanned: .scanned
        case .confirming: .confirming
        case .confirmed: .confirmed
        case .expired: .expired
        case .failed: .failed
        }
    }
}

private final class ClosureAccountGatewayAdapter: NSObject, AccountGateway, @unchecked Sendable {
    private let validateCredential: @MainActor (NeteaseCredential) async throws -> NeteaseProfile
    private let clearSessionCookies: @MainActor (NeteaseCredential) async throws -> Void

    init(
        validateCredential: @escaping @MainActor (NeteaseCredential) async throws -> NeteaseProfile,
        clearSessionCookies: @escaping @MainActor (NeteaseCredential) async throws -> Void
    ) {
        self.validateCredential = validateCredential
        self.clearSessionCookies = clearSessionCookies
    }

    func __profile(credential: AuthCredential) async throws -> UserProfile {
        let swiftCredential = NeteaseCredential(kmp: credential)
        let profile = try await validateCredential(swiftCredential)
        return profile.toKmp()
    }

    func __clearSessionCookies(credential: AuthCredential) async throws {
        let swiftCredential = NeteaseCredential(kmp: credential)
        try await Task { @MainActor in
            try await clearSessionCookies(swiftCredential)
        }.value
    }
}

private final class ClosureQrLoginGatewayAdapter: NSObject, QrLoginGateway, @unchecked Sendable {
    private let createQrKeyHandler: @MainActor () async throws -> String
    private let checkQrStatusHandler: @MainActor (String) async throws -> NeteaseAccount.QRLoginTestStatus
    private let buildQrUrlHandler: @Sendable (String) -> String

    init(
        createQrKey: @escaping @MainActor () async throws -> String,
        checkQrStatus: @escaping @MainActor (String) async throws -> NeteaseAccount.QRLoginTestStatus,
        buildQrUrl: @escaping @Sendable (String) -> String
    ) {
        self.createQrKeyHandler = createQrKey
        self.checkQrStatusHandler = checkQrStatus
        self.buildQrUrlHandler = buildQrUrl
    }

    func buildQrUrl(key: String) -> String {
        buildQrUrlHandler(key)
    }

    func __createQrKey() async throws -> String {
        try await createQrKeyHandler()
    }

    func __checkQrStatus(key: String) async throws -> any QrLoginStatus {
        let status = try await checkQrStatusHandler(key)
        switch status {
        case .waiting:
            return QrLoginStatusWaiting.shared
        case .scanned(let nickname, let avatarURL):
            return QrLoginStatusScanned(nickname: nickname, avatarUrl: avatarURL?.absoluteString)
        case .expired:
            return QrLoginStatusExpired.shared
        case .confirmed(let credential):
            return QrLoginStatusConfirmed(credential: credential.toKmp())
        }
    }
}

private final class ClosureDelayMillisAdapter: NSObject, KotlinSuspendFunction1, @unchecked Sendable {
    private let delay: @Sendable (Int64) async throws -> Void

    init(delay: @escaping @Sendable (Int64) async throws -> Void) {
        self.delay = delay
    }

    func __invoke(p1: Any?) async throws -> Any? {
        let millis = (p1 as? NSNumber)?.int64Value ?? 0
        try await delay(millis)
        return KotlinUnit.shared
    }
}

private final class ClosureAvatarLoaderAdapter: NSObject, AvatarLoaderPort, @unchecked Sendable {
    private let cachedAvatar: @MainActor (URL) async -> Data?
    private let loadAvatar: @MainActor (URL) async throws -> Data
    private let clearAvatarCache: @MainActor () -> Void

    init(
        cachedAvatar: @escaping @MainActor (URL) async -> Data?,
        loadAvatar: @escaping @MainActor (URL) async throws -> Data,
        clearAvatarCache: @escaping @MainActor () -> Void
    ) {
        self.cachedAvatar = cachedAvatar
        self.loadAvatar = loadAvatar
        self.clearAvatarCache = clearAvatarCache
    }

    func __cachedAvatar(url: String) async throws -> KotlinByteArray? {
        guard let parsed = KMPBridge.url(from: url),
              let data = await cachedAvatar(parsed) else {
            return nil
        }
        return KMPBridge.byteArray(from: data)
    }

    func __loadAvatar(url: String) async throws -> KotlinByteArray {
        guard let parsed = KMPBridge.url(from: url) else {
            throw URLError(.badURL)
        }
        let data = try await loadAvatar(parsed)
        return KMPBridge.byteArray(from: data)
    }

    func __clearAvatarCache() async throws {
        await MainActor.run {
            clearAvatarCache()
        }
    }
}

private final class ClosureStartupAvatarAdapter: NSObject, StartupAvatarPort, @unchecked Sendable {
    private let loadSnapshot: @Sendable () async -> NeteaseAvatarSnapshot?
    private let saveSnapshot: @MainActor (Data, NeteaseProfile) async -> Void
    private let clearSnapshot: @MainActor () -> Void

    init(
        loadSnapshot: @escaping @Sendable () async -> NeteaseAvatarSnapshot?,
        saveSnapshot: @escaping @MainActor (Data, NeteaseProfile) async -> Void,
        clearSnapshot: @escaping @MainActor () -> Void
    ) {
        self.loadSnapshot = loadSnapshot
        self.saveSnapshot = saveSnapshot
        self.clearSnapshot = clearSnapshot
    }

    func __loadSnapshot() async throws -> AccountAvatarSnapshot? {
        guard let snapshot = await loadSnapshot() else { return nil }
        return AccountAvatarSnapshot(
            userId: snapshot.userID,
            avatarUrl: snapshot.avatarURL.absoluteString,
            imageBytes: KMPBridge.byteArray(from: snapshot.data)
        )
    }

    func __saveSnapshot(imageBytes: KotlinByteArray, profile: UserProfile) async throws {
        await saveSnapshot(KMPBridge.data(from: imageBytes), NeteaseProfile(kmp: profile))
    }

    func __clearSnapshot() async throws {
        await MainActor.run {
            clearSnapshot()
        }
    }
}

private final class ClosureSessionStorePortAdapter<Store: AnyObject>: NSObject, SessionStorePort, @unchecked Sendable {
    private weak var store: Store?
    private let activateHandler: @MainActor (Store, NeteaseSavedSession?, Bool) async -> Void
    private let setAuthHandler: @MainActor (Store, (any KotlinSuspendFunction0)?) -> Void

    init(
        activate: @escaping @MainActor (Store, NeteaseSavedSession?, Bool) async -> Void,
        setAuthHandler: @escaping @MainActor (Store, (any KotlinSuspendFunction0)?) -> Void,
        store: Store
    ) {
        self.store = store
        self.activateHandler = activate
        self.setAuthHandler = setAuthHandler
    }

    func __activate(session: SavedSession?, refresh: Bool) async throws {
        guard let store else { return }
        await activateHandler(store, session.map(NeteaseSavedSession.init(kmp:)), refresh)
    }

    func setOnAuthenticationRequired(handler: (any KotlinSuspendFunction0)?) {
        let handlerBox = handler.map(SendableBox.init)
        Task { @MainActor [weak self] in
            guard let store = self?.store else { return }
            self?.setAuthHandler(store, handlerBox?.value)
        }
    }
}

private final class ClosureRefreshableSessionPortAdapter<Store: AnyObject>: NSObject, RefreshableSessionPort, @unchecked Sendable {
    private weak var store: Store?
    private let activateHandler: @MainActor (Store, NeteaseSavedSession?, Bool) async -> Void
    private let refreshHandler: @MainActor (Store) async -> Void
    private let setAuthHandler: @MainActor (Store, (any KotlinSuspendFunction0)?) -> Void

    init(
        activate: @escaping @MainActor (Store, NeteaseSavedSession?, Bool) async -> Void,
        refreshAfterLogin: @escaping @MainActor (Store) async -> Void,
        setAuthHandler: @escaping @MainActor (Store, (any KotlinSuspendFunction0)?) -> Void,
        store: Store
    ) {
        self.store = store
        self.activateHandler = activate
        self.refreshHandler = refreshAfterLogin
        self.setAuthHandler = setAuthHandler
    }

    func __activate(session: SavedSession?, refresh: Bool) async throws {
        guard let store else { return }
        await activateHandler(store, session.map(NeteaseSavedSession.init(kmp:)), refresh)
    }

    func __refreshAfterLogin() async throws {
        guard let store else { return }
        await refreshHandler(store)
    }

    func setOnAuthenticationRequired(handler: (any KotlinSuspendFunction0)?) {
        let handlerBox = handler.map(SendableBox.init)
        Task { @MainActor [weak self] in
            guard let store = self?.store else { return }
            self?.setAuthHandler(store, handlerBox?.value)
        }
    }
}

private final class ClosureMusicSessionPortAdapter: NSObject, MusicSessionPort, @unchecked Sendable {
    private weak var store: NeteaseMusicStore?
    private let cachedUserID = LockedInt64Box()

    init(store: NeteaseMusicStore) {
        self.store = store
    }

    var currentUserId: KotlinLong? {
        cachedUserID.get().map(KotlinLong.init(longLong:))
    }

    func __activate(session: SavedSession?, refresh: Bool) async throws {
        guard let store else { return }
        let swiftSession = session.map(NeteaseSavedSession.init(kmp:))
        await store.activate(swiftSession, refresh: refresh)
        cachedUserID.set(await MainActor.run { store.userID })
    }

    func __activateMusic(session: SavedSession?, refresh: Bool, preservePriorOwnerDiskState: Bool) async throws {
        guard let store else { return }
        let swiftSession = session.map(NeteaseSavedSession.init(kmp:))
        await store.activate(swiftSession, refresh: refresh, preservePriorOwnerDiskState: preservePriorOwnerDiskState)
        cachedUserID.set(await MainActor.run { store.userID })
    }

    func __refreshAfterLogin() async throws {
        guard let store else { return }
        await store.refresh()
    }

    func __flushPendingPlaybackReportsBeforeLogout(whileCurrent: @escaping () -> KotlinBoolean) async throws {
        guard let store else { return }
        let predicateBox = SendableBox(whileCurrent)
        await store.flushPendingPlaybackReportsBeforeLogout {
            predicateBox.value().boolValue
        }
    }

    func __purgeDiskState(ownerId: Int64) async throws {
        guard let store else { return }
        await MainActor.run {
            store.purgeDiskState(owner: ownerId)
        }
    }

    func setOnAuthenticationRequired(handler: (any KotlinSuspendFunction0)?) {
        let handlerBox = handler.map(SendableBox.init)
        Task { @MainActor [weak self] in
            guard let store = self?.store else { return }
            store.kmpStore.setOnAuthenticationRequired(handler: handlerBox?.value)
        }
    }
}

private final class ClosureDownloadSessionPortAdapter: NSObject, DownloadSessionPort, @unchecked Sendable {
    private weak var store: NeteaseDownloadStore?

    init(store: NeteaseDownloadStore) {
        self.store = store
    }

    func __activate(session: SavedSession?, refresh: Bool) async throws {
        guard let store else { return }
        await store.activate(session.map(NeteaseSavedSession.init(kmp:)))
    }

    func __restore() async throws {
        guard let store else { return }
        await store.restore()
    }

    func updateNonCellularPath(unavailable: Bool) {
        Task { @MainActor [weak self] in
            self?.store?.updateNonCellularPath(unavailable: unavailable)
        }
    }

    func setOnAuthenticationRequired(handler: (any KotlinSuspendFunction0)?) {
        let handlerBox = handler.map(SendableBox.init)
        Task { @MainActor [weak self] in
            guard let store = self?.store else { return }
            store.kmpStoreBox.value.setOnAuthenticationRequired(handler: handlerBox?.value)
        }
    }
}

private final class LockedInt64Box: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Int64?

    func get() -> Int64? {
        lock.withLock { value }
    }

    func set(_ newValue: Int64?) {
        lock.withLock { value = newValue }
    }
}

private final class NoOpAccountDownloadTransport: NSObject, DownloadTransport, @unchecked Sendable {
    var events: SkieSwiftFlow<any DownloadTransportEvent> {
        AppleBridgeHelpers.shared.emptyDownloadEvents()
    }

    func __activeTransferPolicies() async throws -> [String: Any] { [:] }
    func __startDownload(jobId: String, url: String, allowsCellular: Bool) async throws {}
    func __cancel(jobIds: Set<String>) async throws {}
    func invalidate() {}
}

private final class NoOpAccountAudioPostProcessor: NSObject, AudioPostProcessor, @unchecked Sendable {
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
