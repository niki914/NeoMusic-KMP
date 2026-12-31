import Foundation
@preconcurrency import NeoMusicCore

/// Thin compatibility wrapper holding transport configuration and delegating direct calls to KMP gateways.
final class NeteaseMusicClient: Sendable {
    let transport: NeteaseAccountClient

    init(transport: NeteaseAccountClient = NeteaseAccountClient()) {
        self.transport = transport
    }

    nonisolated static func url(_ value: String?) -> URL? {
        KMPBridge.url(from: value)
    }

    internal static func makeIsolatedKmpRuntime(
        rootDirectory: URL,
        transport: NeteaseAccountClient,
        artworkCache: (any ArtworkCachePort)?,
        defaults: UserDefaults? = nil,
        networkTypeDebounce: Duration = .seconds(3)
    ) -> NeoMusicAppleRuntime {
        let paths = NeoMusicApplePaths.companion.under(rootDir: rootDirectory.path)
        let debounceMs = Self.milliseconds(from: networkTypeDebounce)
        return NeoMusicAppleRuntime.companion.create(
            paths: paths,
            credentialStore: NoOpStandaloneCredentialStore(),
            artworkCache: artworkCache,
            networkPathMonitor: nil,
            downloadTransport: NoOpStandaloneDownloadTransport(),
            audioPostProcessor: NoOpStandaloneAudioPostProcessor(),
            artworkFetcher: nil,
            avatarLoader: nil,
            startupAvatar: nil,
            sessionConfiguration: transport.sessionConfiguration,
            deviceId: transport.deviceID,
            keyValueStore: defaults.map(UserDefaultsKeyValueStoreAdapter.init(defaults:)),
            clock: SystemFeatureClock.shared,
            networkTypeDebounceMs: debounceMs,
            featureLogger: NoopFeatureLogger.shared
        )
    }

    private static func milliseconds(from duration: Duration) -> Int64 {
        let components = duration.components
        return max(0, components.seconds * 1_000 + components.attoseconds / 1_000_000_000_000_000)
    }

    private func withKmpRuntime<T: Sendable>(
        _ body: (NeoMusicAppleRuntime) async throws -> T
    ) async throws -> T {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("neomusic-music-client-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let runtime = Self.makeIsolatedKmpRuntime(
            rootDirectory: root,
            transport: transport,
            artworkCache: nil,
            networkTypeDebounce: .zero
        )
        defer { runtime.close() }
        return try await body(runtime)
    }

    @concurrent func playlists(userID: Int64, credential: NeteaseCredential) async throws -> [NeteaseMusicPlaylist] {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.catalogGateway.playlists(userId: userID, credential: credential.toKmp())
                return result.map(NeteaseMusicPlaylist.init(kmp:))
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func detail(
        id: Int64,
        credential: NeteaseCredential?,
        trackLimit: Int? = nil,
        prefetched: [NeteaseMusicSong] = []
    ) async throws -> NeteasePlaylistDetail {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.catalogGateway.playlistDetail(
                    id: id,
                    credential: credential?.toKmp(),
                    trackLimit: trackLimit.map { KotlinInt(value: Int32($0)) },
                    prefetched: prefetched.map { $0.toKmp() }
                )
                return NeteasePlaylistDetail(kmp: result)
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func songs(ids: [Int64], credential: NeteaseCredential?) async throws -> [NeteaseMusicSong] {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.catalogGateway.tracks(
                    ids: ids.map { KotlinLong(value: $0) },
                    credential: credential?.toKmp()
                )
                return result.map(NeteaseMusicSong.init(kmp:))
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func songDetail(id: Int64, credential: NeteaseCredential?) async throws -> NeteaseMusicSong {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.catalogGateway.trackDetail(id: id, credential: credential?.toKmp())
                return NeteaseMusicSong(kmp: result)
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func artistDetail(id: Int64, credential: NeteaseCredential?) async throws -> NeteaseArtistDetail {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.catalogGateway.artistDetail(id: id, credential: credential?.toKmp())
                return NeteaseArtistDetail(kmp: result)
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func albumDetail(id: Int64, credential: NeteaseCredential?) async throws -> NeteaseArtistAlbumDetail {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.catalogGateway.albumDetail(id: id, credential: credential?.toKmp())
                return NeteaseArtistAlbumDetail(kmp: result)
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func stream(
        id: Int64,
        quality: NeteaseMusicQuality,
        credential: NeteaseCredential
    ) async throws -> NeteaseMusicStream {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.playbackGateway.stream(
                    id: id,
                    quality: quality.toKmp(),
                    credential: credential.toKmp()
                )
                return NeteaseMusicStream(kmp: result)
            }
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    @concurrent func accompanimentStream(
        id: Int64,
        quality: NeteaseMusicQuality,
        credential: NeteaseCredential
    ) async throws -> NeteaseMusicStream? {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.playbackGateway.accompanimentStream(
                    id: id,
                    quality: quality.toKmp(),
                    credential: credential.toKmp()
                )
                return result.map(NeteaseMusicStream.init(kmp:))
            }
        } catch {
            throw KMPBridge.mapMusicError(error)
        }
    }

    @concurrent func lyrics(id: Int64, credential: NeteaseCredential) async throws -> NeteaseMusicLyrics {
        do {
            return try await withKmpRuntime { runtime in
                let result = try await runtime.lyricsGateway.fetchRawLyrics(trackId: id, credential: credential.toKmp())
                return NeteaseMusicLyrics(kmp: result)
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }
}

private final class NoOpStandaloneCredentialStore: NSObject, CredentialStore, @unchecked Sendable {
    func __read() async throws -> SavedSession? { nil }
    func __save(session: SavedSession) async throws {}
    func __delete() async throws {}
}

private final class NoOpStandaloneDownloadTransport: NSObject, DownloadTransport, @unchecked Sendable {
    var events: SkieSwiftFlow<any DownloadTransportEvent> {
        AppleBridgeHelpers.shared.emptyDownloadEvents()
    }
    func __activeTransferPolicies() async throws -> [String: Any] { [:] }
    func __startDownload(jobId: String, url: String, allowsCellular: Bool) async throws {}
    func __cancel(jobIds: Set<String>) async throws {}
    func invalidate() {}
}

private final class NoOpStandaloneAudioPostProcessor: NSObject, AudioPostProcessor, @unchecked Sendable {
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
