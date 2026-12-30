import Foundation
@preconcurrency import NeoMusicCore

// Home supplemental networking and parsing now live in KMP `:netease-protocol` / `:netease-feature`.
enum NeteaseSimilarRoamingSourceType: String, Codable, Sendable, Equatable {
    case artist
    case song

    internal func toKmp() -> SimilarRoamingSourceType {
        switch self {
        case .artist: .artist
        case .song: .song
        }
    }
}
