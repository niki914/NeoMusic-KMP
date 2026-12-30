import Foundation
@preconcurrency import NeoMusicCore

enum NeteaseSongPayload {
    static let missingValuePlaceholder = "——"

    static func isMissingPlaceholder(_ value: String) -> Bool {
        AppleBridgeHelpers.shared.isMissingSongPlaceholder(text: value)
    }

    static func realText(_ value: String?) -> String? {
        AppleBridgeHelpers.shared.realSongText(text: value)
    }

    static func validCatalogID(_ id: Int64?) -> Int64? {
        guard let id, AppleBridgeHelpers.shared.isValidCatalogSongId(id: id) else { return nil }
        return id
    }
}
