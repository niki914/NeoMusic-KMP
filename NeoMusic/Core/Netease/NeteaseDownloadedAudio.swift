// Adapted from NeoDizzy (GPL-3.0); see Resources/DownloadSourceNotices.txt.
// Decryption and format sniffing delegated to KMP `:netease-protocol` (`NcmDecryptor`).
import Foundation
@preconcurrency import NeoMusicCore

nonisolated enum NeteaseDownloadedAudio {
    enum Failure: LocalizedError {
        case damagedContainer, unsupportedAudio
        var errorDescription: String? {
            switch self {
            case .damagedContainer: "NCM 文件损坏或加密格式不受支持，请重新下载"
            case .unsupportedAudio: "音频文件损坏或格式不受支持"
            }
        }
    }

    struct Prepared: Sendable {
        let url: URL
        let fileExtension: String
        let byteCount: Int64
    }

    static func sniffFormat(headerBytes: Data) -> String? {
        AppleBridgeHelpers.shared.sniffAudioFormat(headerBytes: KMPBridge.byteArray(from: headerBytes))
    }

    @concurrent static func prepare(_ source: URL, declaredType: String, staging: URL) async throws -> URL {
        try Task.checkCancellation()
        guard FileManager.default.fileExists(atPath: source.path) else {
            throw CocoaError(.fileReadNoSuchFile, userInfo: [NSURLErrorKey: source])
        }
        try FileManager.default.createDirectory(at: staging, withIntermediateDirectories: true)
        let stem = UUID().uuidString
        let tempOutput = staging.appendingPathComponent(stem).appendingPathExtension("partial")
        defer { try? FileManager.default.removeItem(at: tempOutput) }

        do {
            let unwrapped = try AppleBridgeHelpers.shared.unwrapNcmFile(
                sourcePath: source.path,
                destinationPath: tempOutput.path,
                declaredType: declaredType
            )
            try Task.checkCancellation()
            let finalURL = staging.appendingPathComponent(stem).appendingPathExtension(unwrapped.fileExtension)
            try FileManager.default.moveItem(at: tempOutput, to: finalURL)
            try Task.checkCancellation()
            return finalURL
        } catch let cancellation as CancellationError {
            throw cancellation
        } catch {
            AppLogger.failure(AppLogger.download, "download.audio.decrypt", error: error)
            if let mapped = mapUnwrapFailure(error) {
                throw mapped
            }
            throw error
        }
    }

    private static func mapUnwrapFailure(_ error: Error) -> Failure? {
        let nsError = error as NSError
        if let kotlinException = nsError.userInfo["KotlinException"] as? KotlinThrowable {
            let info = AppleBridgeHelpers.shared.classifyDomainError(error: kotlinException)
            switch info.kind {
            case "download_damaged_container":
                return .damagedContainer
            case "download_unsupported_audio":
                return .unsupportedAudio
            default:
                break
            }
        }
        let message = error.localizedDescription.lowercased()
        if message.contains("damaged_container") {
            return .damagedContainer
        }
        if message.contains("unsupported_audio") {
            return .unsupportedAudio
        }
        return nil
    }
}
