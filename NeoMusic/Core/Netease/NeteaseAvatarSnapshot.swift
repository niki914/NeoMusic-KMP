import Foundation
@preconcurrency import NeoMusicCore

struct NeteaseAvatarSnapshot: Codable, Equatable, Sendable {
    static let maximumPixelSize = 192

    let userID: Int64
    let avatarURL: URL
    let data: Data

    func belongs(to profile: NeteaseProfile) -> Bool {
        userID == profile.userID
    }
}

struct NeteaseAvatarSnapshotStore: Sendable {
    private static let maximumFileSize = 256 * 1024
    private let fileURL: URL
    private let kmpStore: SendableBox<AvatarSnapshotStore>

    init(
        fileURL: URL = URL(
            fileURLWithPath: NeoMusicApplePaths.companion.defaultSandbox().avatarDir,
            isDirectory: true
        ).appendingPathComponent("avatar-snapshot.json")
    ) {
        let directory: URL
        if fileURL.hasDirectoryPath || fileURL.pathExtension.isEmpty {
            directory = fileURL
            self.fileURL = fileURL.appendingPathComponent("avatar-snapshot.json")
        } else {
            directory = fileURL.deletingLastPathComponent()
            self.fileURL = fileURL
        }
        let fs = AppleFileSystemKt.platformFileSystem(baseDir: directory.path)
        self.kmpStore = SendableBox(AvatarSnapshotStore(fs: fs))
    }

    private struct KmpAvatarSnapshotPayload: Decodable {
        let userId: Int64
        let avatarUrl: String?
        let imageBase64: String
    }

    func load() -> NeteaseAvatarSnapshot? {
        guard let file = try? FileHandle(forReadingFrom: fileURL) else { return nil }
        defer { try? file.close() }
        guard let data = try? file.read(upToCount: Self.maximumFileSize + 1),
              data.count <= Self.maximumFileSize else { return nil }
        if let payload = try? JSONDecoder().decode(KmpAvatarSnapshotPayload.self, from: data),
           let url = KMPBridge.url(from: payload.avatarUrl),
           let imageData = Data(base64Encoded: payload.imageBase64),
           !imageData.isEmpty {
            return NeteaseAvatarSnapshot(userID: payload.userId, avatarURL: url, data: imageData)
        }
        guard let snapshot = try? PropertyListDecoder().decode(NeteaseAvatarSnapshot.self, from: data),
              !snapshot.data.isEmpty else { return nil }
        return snapshot
    }

    @concurrent
    func loadInBackground() async -> NeteaseAvatarSnapshot? {
        guard !Task.isCancelled else { return nil }
        if let loaded = try? await kmpStore.value.load(),
           let url = KMPBridge.url(from: loaded.avatarUrl) {
            let bytes = KMPBridge.data(from: loaded.imageBytes)
            if !bytes.isEmpty {
                return NeteaseAvatarSnapshot(userID: loaded.userId, avatarURL: url, data: bytes)
            }
        }
        guard !Task.isCancelled else { return nil }
        let fallback = load()
        return Task.isCancelled ? nil : fallback
    }

    @concurrent
    func save(_ data: Data, for profile: NeteaseProfile) async {
        guard !Task.isCancelled, let url = profile.avatarURL else { return }
        let png: Data? = autoreleasepool {
            guard let thumbnail = ImageSourceThumbnail.image(data, maxPixels: NeteaseAvatarSnapshot.maximumPixelSize),
                  !Task.isCancelled else { return nil }
            return ImageSourceThumbnail.encodePNG(thumbnail)
        }
        guard let png, !png.isEmpty, !Task.isCancelled else { return }
        let kmpSnapshot = AvatarSnapshot(
            userId: profile.userID,
            avatarUrl: url.absoluteString,
            imageBytes: KMPBridge.byteArray(from: png)
        )
        _ = try? await kmpStore.value.save(snapshot: kmpSnapshot)
    }

    func clear() {
        let store = kmpStore
        Task.detached {
            try? await store.value.clear()
        }
        try? FileManager.default.removeItem(at: fileURL)
    }

    func makeKmpStartupAvatarPort() -> any StartupAvatarPort {
        NeteaseStartupAvatarPortAdapter(store: self)
    }
}

private final class NeteaseStartupAvatarPortAdapter: NSObject, StartupAvatarPort, @unchecked Sendable {
    private let store: NeteaseAvatarSnapshotStore

    init(store: NeteaseAvatarSnapshotStore) {
        self.store = store
    }

    func __loadSnapshot() async throws -> AccountAvatarSnapshot? {
        guard let snapshot = await store.loadInBackground() else { return nil }
        return AccountAvatarSnapshot(
            userId: snapshot.userID,
            avatarUrl: snapshot.avatarURL.absoluteString,
            imageBytes: KMPBridge.byteArray(from: snapshot.data)
        )
    }

    func __saveSnapshot(imageBytes: KotlinByteArray, profile: UserProfile) async throws {
        await store.save(KMPBridge.data(from: imageBytes), for: NeteaseProfile(kmp: profile))
    }

    func __clearSnapshot() async throws {
        store.clear()
    }
}
