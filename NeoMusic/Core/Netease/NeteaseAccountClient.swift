import Foundation
@preconcurrency import NeoMusicCore

final class NeteaseAccountClient: Sendable {
    let sessionConfiguration: URLSessionConfiguration?
    let deviceID: String
    private let gatewayBox: GatewayHandleBox

    init(session: URLSession? = nil, deviceID: String? = nil, defaults: UserDefaults = .standard) {
        let resolvedDeviceID = deviceID ?? Self.persistedDeviceID(defaults: defaults)
        self.deviceID = resolvedDeviceID
        self.sessionConfiguration = session?.configuration
        self.gatewayBox = GatewayHandleBox(
            NeoMusicAppleRuntime.companion.createAccountGateway(
                sessionConfiguration: session?.configuration,
                deviceId: resolvedDeviceID
            )
        )
    }

    static func persistedDeviceID(defaults: UserDefaults = .standard) -> String {
        if let existing = defaults.string(forKey: AppDefaultsKey.neteaseDeviceID),
           existing.count >= 32,
           existing.utf8.allSatisfy({ (48...57).contains($0) || (65...70).contains($0) || (97...102).contains($0) }) {
            return existing
        }
        let generated = randomHex(byteCount: 26).uppercased()
        defaults.set(generated, forKey: AppDefaultsKey.neteaseDeviceID)
        return generated
    }

    static func sessionConfiguration() -> URLSessionConfiguration {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        return configuration
    }

    @concurrent func profile(credential: NeteaseCredential) async throws -> NeteaseProfile {
        try Task.checkCancellation()
        do {
            let profile = try await gatewayBox.value.profile(credential: credential.toKmp())
            try Task.checkCancellation()
            return NeteaseProfile(kmp: profile)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    func clearSessionCookies(for credential: NeteaseCredential) {
        let box = gatewayBox
        let kmpCredential = credential.toKmp()
        Task.detached {
            try? await box.value.clearSessionCookies(credential: kmpCredential)
        }
    }

    private static func randomHex(byteCount: Int) -> String {
        let alphabet = Array("0123456789abcdef".utf8)
        var generator = SystemRandomNumberGenerator()
        return String(
            decoding: (0..<(byteCount * 2)).map { _ in alphabet[Int.random(in: 0..<16, using: &generator)] },
            as: UTF8.self
        )
    }
}

struct NeteaseWebResponseError: LocalizedError, Equatable, Sendable {
    let code: Int
    let message: String?

    var errorDescription: String? {
        if let message, !message.isEmpty { return "\(message)（\(code)）" }
        return "网易云音乐请求失败（\(code)），请稍后重试。"
    }
}

private final class GatewayHandleBox: @unchecked Sendable {
    let value: AppleAccountGatewayHandle

    init(_ value: AppleAccountGatewayHandle) {
        self.value = value
    }

    deinit {
        value.close()
    }
}
