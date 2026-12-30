import Foundation
@preconcurrency import NeoMusicCore

struct NeteaseAvatarClient: Sendable {
    private let session: URLSession
    private let usesCustomSession: Bool

    init(session: URLSession? = nil) {
        self.usesCustomSession = session != nil
        self.session = session ?? URLSession(configuration: Self.sessionConfiguration())
    }

    static func sessionConfiguration() -> URLSessionConfiguration {
        let configuration = URLSessionConfiguration.default
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.urlCredentialStorage = nil
        configuration.urlCache = URLCache(
            memoryCapacity: 2 * 1024 * 1024,
            diskCapacity: 20 * 1024 * 1024,
            directory: AppStoragePaths.neteaseAvatarCache
        )
        return configuration
    }

    func clearCache() {
        session.configuration.urlCache?.removeAllCachedResponses()
    }

    nonisolated static func isSupportedImageResponse(_ response: HTTPURLResponse, data: Data) -> Bool {
        AppleBridgeHelpers.shared.isSupportedImageResponse(
            statusCode: Int32(response.statusCode),
            contentType: response.mimeType,
            bytes: KMPBridge.byteArray(from: data)
        )
    }

    @concurrent func cachedData(for url: URL) async -> Data? {
        guard !Task.isCancelled,
              let cached = session.configuration.urlCache?.cachedResponse(for: URLRequest(url: url)),
              let response = cached.response as? HTTPURLResponse,
              Self.isSupportedImageResponse(response, data: cached.data) else { return nil }
        return cached.data
    }

    func data(for url: URL) async throws -> Data {
        guard url.scheme == "https", url.host != nil else { throw URLError(.badURL) }
        try Task.checkCancellation()
        let configuration: URLSessionConfiguration? = usesCustomSession ? session.configuration : nil
        let bytes = try await AppleBridgeHelpers.shared.fetchAvatar(
            url: url.absoluteString,
            sessionConfiguration: configuration
        )
        try Task.checkCancellation()
        let data = KMPBridge.data(from: bytes)
        if let cache = session.configuration.urlCache,
           let response = HTTPURLResponse(
               url: url,
               statusCode: 200,
               httpVersion: "HTTP/1.1",
               headerFields: ["Content-Type": "application/octet-stream"]
           ),
           Self.isSupportedImageResponse(response, data: data) {
            cache.storeCachedResponse(CachedURLResponse(response: response, data: data), for: URLRequest(url: url))
        }
        return data
    }

    func makeKmpAvatarLoader() -> any AvatarLoaderPort {
        NeteaseAvatarLoaderAdapter(client: self)
    }
}

private final class NeteaseAvatarLoaderAdapter: NSObject, AvatarLoaderPort, @unchecked Sendable {
    private let client: NeteaseAvatarClient

    init(client: NeteaseAvatarClient) {
        self.client = client
    }

    func __cachedAvatar(url: String) async throws -> KotlinByteArray? {
        guard let parsed = KMPBridge.url(from: url),
              let data = await client.cachedData(for: parsed) else {
            return nil
        }
        return KMPBridge.byteArray(from: data)
    }

    func __loadAvatar(url: String) async throws -> KotlinByteArray {
        guard let parsed = KMPBridge.url(from: url) else {
            throw URLError(.badURL)
        }
        let data = try await client.data(for: parsed)
        return KMPBridge.byteArray(from: data)
    }

    func __clearAvatarCache() async throws {
        client.clearCache()
    }
}
