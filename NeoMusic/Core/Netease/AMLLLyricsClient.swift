import Foundation
@preconcurrency import NeoMusicCore

/// Thin actor adapter over KMP `AmllLyricsClient` (`AppleAmllLyricsHandle`).
actor AMLLLyricsClient {
    static let shared = AMLLLyricsClient()
    static let defaultRequestTimeout: TimeInterval = 2.0
    static let defaultTransientCooldownTTL: TimeInterval = 180

    private let handleBox: SendableBox<AppleAmllLyricsHandle>
    private var lastObservedToggleState: Bool
    nonisolated(unsafe) private var defaultsObserver: (any NSObjectProtocol)?

    init(
        session: URLSession? = nil,
        cacheDirectory: URL = URL(
            fileURLWithPath: NeoMusicApplePaths.companion.defaultSandbox().amllLyricsDir,
            isDirectory: true
        ),
        requestTimeout: TimeInterval = AMLLLyricsClient.defaultRequestTimeout,
        transientCooldownTTL: TimeInterval = AMLLLyricsClient.defaultTransientCooldownTTL
    ) {
        let handle = NeoMusicAppleRuntime.companion.createAmllLyricsClient(
            cacheDir: cacheDirectory.path,
            sessionConfiguration: session?.configuration,
            requestTimeoutMs: Int64((requestTimeout * 1000).rounded()),
            transientCooldownMs: Int64((transientCooldownTTL * 1000).rounded())
        )
        self.handleBox = SendableBox(handle)
        self.lastObservedToggleState = UserDefaults.standard.bool(forKey: AppDefaultsKey.amllLyricsEnabled)
        defaultsObserver = NotificationCenter.default.addObserver(
            forName: UserDefaults.didChangeNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            guard let self else { return }
            let enabled = UserDefaults.standard.bool(forKey: AppDefaultsKey.amllLyricsEnabled)
            Task { await self.handleToggleObservation(enabled: enabled) }
        }
    }

    deinit {
        if let defaultsObserver {
            NotificationCenter.default.removeObserver(defaultsObserver)
        }
        handleBox.value.close()
    }

    func resetTransientCooldown() async {
        try? await handleBox.value.resetTransientCooldown()
    }

    private func handleToggleObservation(enabled: Bool) async {
        guard enabled != lastObservedToggleState else { return }
        lastObservedToggleState = enabled
        try? await handleBox.value.resetTransientCooldown()
    }

    /// Returns a word-timed `LyricsDocument` from AMLL if available, or `nil` when not found / unavailable.
    func wordTimedLyrics(songID: Int64, cachedOnly: Bool = false) async -> LyricsDocument? {
        guard songID > 0, !Task.isCancelled else { return nil }
        guard let document = try? await handleBox.value.fetchWordTimedLyrics(trackId: songID, cachedOnly: cachedOnly) else {
            return nil
        }
        guard !Task.isCancelled else { return nil }
        return LyricsDocument(kmp: document)
    }
}
