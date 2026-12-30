import Foundation
@preconcurrency import NeoMusicCore

/// Thin Swift actor adapter backed by KMP Room `RoomPageCacheStore`.
actor NeteasePageCache {
    private static let legacyDatabaseFiles = ["content.sqlite", "content.sqlite-wal", "content.sqlite-shm", "content.sqlite-journal"]

    private let facade: ApplePageCacheFacade?
    private let store: any PageCacheStore
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()
    private var didDiscardLegacy = false
    private let legacyDirectoryToDiscard: URL?
    private let currentDirectory: URL?

    init(
        directory: URL,
        capacity: Int = 256,
        maxCapacity: Int = 256,
        legacyDirectoryToDiscard: URL? = nil,
        namespace: String = "default"
    ) {
        let _ = (capacity, maxCapacity)
        let created = NeoMusicAppleRuntime.companion.createPageCache(
            directory: directory.path,
            namespace: namespace
        )
        self.facade = created
        self.store = created.store
        self.currentDirectory = directory
        self.legacyDirectoryToDiscard = legacyDirectoryToDiscard
    }

    internal init(facade: ApplePageCacheFacade) {
        self.facade = facade
        self.store = facade.store
        self.currentDirectory = nil
        self.legacyDirectoryToDiscard = nil
    }

    internal init(store: any PageCacheStore) {
        self.facade = nil
        self.store = store
        self.currentDirectory = nil
        self.legacyDirectoryToDiscard = nil
    }

    deinit {
        facade?.close()
    }

    func close() {
        facade?.close()
    }

    private func discardLegacyIfNeeded() {
        guard !didDiscardLegacy else { return }
        didDiscardLegacy = true
        guard let legacyDirectoryToDiscard,
              let currentDirectory,
              legacyDirectoryToDiscard.resolvingSymlinksInPath().standardizedFileURL
                != currentDirectory.resolvingSymlinksInPath().standardizedFileURL else { return }
        for filename in Self.legacyDatabaseFiles {
            let file = legacyDirectoryToDiscard.appendingPathComponent(filename)
            guard (try? file.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true else { continue }
            try? FileManager.default.removeItem(at: file)
        }
    }

    func load<Value: Decodable & Sendable>(_ type: Value.Type, scope: String, key: String) async throws -> Value? {
        try Task.checkCancellation()
        discardLegacyIfNeeded()
        guard let raw = try await store.loadRaw(scope: scope, key: key) else { return nil }
        try Task.checkCancellation()
        let data = KMPBridge.data(from: raw)
        do {
            let decoded = try decoder.decode(type, from: data)
            try Task.checkCancellation()
            return decoded
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            try? await store.remove(scope: scope, key: key)
            return nil
        }
    }

    func loadRawBatch(scope: String, keys: [String]) async throws -> [String: Data] {
        try Task.checkCancellation()
        discardLegacyIfNeeded()
        guard !keys.isEmpty else { return [:] }
        let rawMap = try await store.loadRawBatch(scope: scope, keys: Set(keys))
        try Task.checkCancellation()
        var results: [String: Data] = Dictionary(minimumCapacity: rawMap.count)
        for (key, payload) in rawMap {
            results[key] = KMPBridge.data(from: payload)
        }
        return results
    }

    func save<Value: Encodable & Sendable>(_ value: Value, scope: String, key: String) async throws {
        try Task.checkCancellation()
        discardLegacyIfNeeded()
        let data = try encoder.encode(value)
        try Task.checkCancellation()
        try await store.saveRaw(scope: scope, key: key, payload: KMPBridge.byteArray(from: data))
    }

    func entries<Value: Decodable & Sendable>(
        _ type: Value.Type,
        scope: String,
        prefix: String
    ) async throws -> [String: Value] {
        try await reduceEntries(type, scope: scope, prefix: prefix, into: [String: Value]()) { values, key, value in
            values[key] = value
            return true
        }
    }

    func reduceEntries<Value: Decodable & Sendable, Result: Sendable>(
        _ type: Value.Type,
        scope: String,
        prefix: String,
        into initial: Result,
        while shouldContinue: @Sendable (inout Result, String, Value) -> Bool
    ) async throws -> Result {
        try Task.checkCancellation()
        discardLegacyIfNeeded()
        let pairs = try await store.scanPrefixRaw(scope: scope, prefix: prefix)
        try Task.checkCancellation()
        var result = initial
        var invalidKeys: [String] = []
        for pair in pairs {
            try Task.checkCancellation()
            guard let key = pair.first as String?,
                  let payload = pair.second else { continue }
            do {
                let value = try decoder.decode(type, from: KMPBridge.data(from: payload))
                if !shouldContinue(&result, key, value) { break }
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                invalidKeys.append(key)
            }
        }
        try Task.checkCancellation()
        for key in invalidKeys {
            try? await store.remove(scope: scope, key: key)
        }
        return result
    }

    func remove(scope: String, key: String) async throws {
        try Task.checkCancellation()
        discardLegacyIfNeeded()
        try await store.remove(scope: scope, key: key)
    }

    func removeAll(scope: String) async throws {
        try Task.checkCancellation()
        discardLegacyIfNeeded()
        try await store.removeAll(scope: scope)
    }
}
