import Foundation
@preconcurrency import NeoMusicCore
import Testing

private final class InMemoryCredentialStore: CredentialStore, @unchecked Sendable {
    private var saved: SavedSession?

    func __read() async throws -> SavedSession? { saved }

    func __save(session: SavedSession) async throws {
        saved = session
    }

    func __delete() async throws {
        saved = nil
    }
}

private final class NoOpDownloadTransport: DownloadTransport, @unchecked Sendable {
    var events: SkieSwiftFlow<any DownloadTransportEvent> {
        AppleBridgeHelpers.shared.emptyDownloadEvents()
    }

    func __activeTransferPolicies() async throws -> [String: Any] { [:] }

    func __startDownload(jobId: String, url: String, allowsCellular: Bool) async throws {}

    func __cancel(jobIds: Set<String>) async throws {}

    func invalidate() {}
}

private final class NoOpAudioPostProcessor: AudioPostProcessor, @unchecked Sendable {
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

@Suite("NeoMusicCore SKIE smoke tests")
struct NeoMusicCoreSwiftTests {
    @Test func pathsRuntimeAndNetworkFlowWork() async throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("neomusic-swift-smoke-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        let paths = NeoMusicApplePaths.companion.under(rootDir: root.path)
        let runtime = NeoMusicAppleRuntime.companion.create(
            paths: paths,
            credentialStore: InMemoryCredentialStore(),
            artworkCache: nil,
            networkPathMonitor: nil,
            downloadTransport: NoOpDownloadTransport(),
            audioPostProcessor: NoOpAudioPostProcessor(),
            artworkFetcher: nil,
            avatarLoader: nil,
            startupAvatar: nil,
            sessionConfiguration: nil,
            deviceId: "SWIFT-SMOKE-1",
            keyValueStore: nil,
            clock: SystemFeatureClock.shared,
            networkTypeDebounceMs: 0,
            featureLogger: NoopFeatureLogger.shared
        )
        defer { runtime.close() }

        #expect(runtime.deviceId == "SWIFT-SMOKE-1")
        let initial = runtime.networkPathMonitor.state.value
        #expect(!initial.isOffline)

        let controller = try #require(runtime.networkPathController)
        let observation = Task { () -> Bool in
            for await state in runtime.networkPathMonitor.state {
                if state.isOffline && state.isCellular {
                    return true
                }
            }
            return false
        }
        controller.updateNetworkPath(isOffline: true, isCellular: true, isNonCellularUnavailable: true)
        let observed = await observation.value
        #expect(observed)
    }

    @Test func bridgeHelpersAndOnEnumWork() {
        let doc = AppleBridgeHelpers.shared.parseLyrics(
            text: "[00:01.00]Hello\n[00:03.00]World",
            source: "test"
        )
        #expect(doc.lines.count == 2)
        #expect(doc.lines[0].text == "Hello")

        let ttml = AppleBridgeHelpers.shared.parseTtmlLyricsResult(
            text: "<tt><body><div><p begin=\"00:00.000\" end=\"00:02.000\"><span begin=\"00:00.000\" end=\"00:01.000\">Hi</span></p></div></body></tt>",
            source: "AMLL"
        )
        #expect(ttml.isValidTtml)
        #expect(ttml.document.hasWordTimings)

        let identity: RestoredPlaybackIdentity = RestoredPlaybackIdentitySignedIn(accountKey: "42")
        var matchedKey: String?
        switch onEnum(of: identity) {
        case .pending:
            matchedKey = nil
        case .signedOut:
            matchedKey = nil
        case .signedIn(let signedIn):
            matchedKey = signedIn.accountKey
        }
        #expect(matchedKey == "42")
    }

    @Test func kotlinNumberCopyAndCachedDetailsDictionaryBridgingStayTyped() async throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("neomusic-swift-number-copy-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        let paths = NeoMusicApplePaths.companion.under(rootDir: root.path)
        let runtime = NeoMusicAppleRuntime.companion.create(
            paths: paths,
            credentialStore: InMemoryCredentialStore(),
            artworkCache: nil,
            networkPathMonitor: nil,
            downloadTransport: NoOpDownloadTransport(),
            audioPostProcessor: NoOpAudioPostProcessor(),
            artworkFetcher: nil,
            avatarLoader: nil,
            startupAvatar: nil,
            sessionConfiguration: nil,
            deviceId: "SWIFT-COPY-FIX-1",
            keyValueStore: nil,
            clock: SystemFeatureClock.shared,
            networkTypeDebounceMs: 0,
            featureLogger: NoopFeatureLogger.shared
        )
        defer { runtime.close() }

        let copiedLong = KotlinLong(value: 19_723_756).copy()
        #expect(copiedLong is KotlinLong)
        #expect((copiedLong as? KotlinLong)?.int64Value == 19_723_756)

        let copiedInt = KotlinInt(value: 42).copy()
        #expect(copiedInt is KotlinInt)
        #expect((copiedInt as? KotlinInt)?.int32Value == 42)

        let playlist = Playlist(
            id: 19_723_756,
            title: "Regression Playlist",
            creator: "Tester",
            creatorId: 1001,
            artworkUrl: nil,
            trackCount: 2,
            isFavorites: false,
            isSubscribed: nil,
            createTimeMs: nil,
            updateTimeMs: nil,
            description: nil,
            updateFrequency: nil,
            privacy: nil,
            specialType: nil,
            coverId: nil
        )
        let track1 = Track(
            id: 101,
            title: "Track 1",
            artist: "Artist 1",
            album: "Album 1",
            artworkUrl: nil,
            durationSeconds: 180.0,
            unavailable: false,
            artists: nil,
            albumId: nil,
            trackNumber: nil,
            discNumber: nil
        )
        let track2 = Track(
            id: 102,
            title: "Track 2",
            artist: "Artist 2",
            album: "Album 2",
            artworkUrl: nil,
            durationSeconds: 200.0,
            unavailable: false,
            artists: nil,
            albumId: nil,
            trackNumber: nil,
            discNumber: nil
        )
        let detail = PlaylistDetail(
            playlist: playlist,
            tracks: [track1, track2],
            addedTimesMs: [
                KotlinLong(value: 101): KotlinLong(value: 1_700_000_000_000),
                KotlinLong(value: 102): KotlinLong(value: 1_700_000_001_000),
            ],
            trackIds: [KotlinLong(value: 101), KotlinLong(value: 102)],
            loadedTrackCount: 2
        )

        runtime.homeStore.setDetail(id: 19_723_756, detail: detail)

        let cachedDetails = runtime.homeStore.state.value.cachedDetails
        #expect(cachedDetails.count == 1)

        var seenIds: [Int64] = []
        for (key, value) in cachedDetails {
            seenIds.append(key.int64Value)
            #expect(value.trackIds?.map(\.int64Value) == [101, 102])
            var addedTimes: [Int64: Int64] = [:]
            for (trackKey, timeValue) in value.addedTimesMs {
                addedTimes[trackKey.int64Value] = timeValue.int64Value
            }
            #expect(addedTimes[101] == 1_700_000_000_000)
            #expect(addedTimes[102] == 1_700_000_001_000)
        }
        #expect(seenIds == [19_723_756])

        let lookedUp = try #require(cachedDetails[KotlinLong(value: 19_723_756)])
        #expect(lookedUp.addedTimesMs.count == 2)

        for _ in 0..<500 {
            autoreleasepool {
                let snapshot = runtime.homeStore.state.value.cachedDetails
                let copiedDict = (snapshot as NSDictionary).copy() as? [KotlinLong: PlaylistDetail]
                #expect(copiedDict?.count == 1)
                for (key, value) in snapshot {
                    _ = key.int64Value
                    for (trackKey, timeValue) in value.addedTimesMs {
                        _ = trackKey.int64Value
                        _ = timeValue.int64Value
                    }
                }
            }
        }
    }
}
