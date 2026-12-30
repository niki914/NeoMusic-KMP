import Foundation
@preconcurrency import NeoMusicCore

enum PlaylistWriteFailure: LocalizedError {
    case message(String), creationUnconfirmed

    var errorDescription: String? {
        switch self {
        case .message(let message): message
        case .creationUnconfirmed: "请在网易云歌单列表核对本次创建结果。"
        }
    }
}

struct NeteasePartialTrackWrite: LocalizedError {
    let original: [Int64]
    let intermediate: [Int64]
    let target: [Int64]
    let cause: any Error

    var errorDescription: String? { cause.localizedDescription }
}

enum NeteaseTrackChange: Sendable {
    case prepend([Int64])
    case remove(Set<Int64>)
    case edit(original: [Int64], desired: [Int64])

    func order(from current: [Int64]) throws -> [Int64] {
        switch self {
        case .prepend(let selection):
            var seen = Set(current)
            return selection.filter { seen.insert($0).inserted } + current
        case .remove(let ids):
            return current.filter { !ids.contains($0) }
        case let .edit(original, desired):
            if current == desired { return desired }
            guard original == current else {
                throw PlaylistWriteFailure.message("歌单曲序已更新，请重新打开编辑页后再排序。")
            }
            return desired
        }
    }

    internal func toKmp() -> any TrackChange {
        switch self {
        case .prepend(let ids):
            return TrackChangePrepend(trackIds: ids.map { KotlinLong(value: $0) })
        case .remove(let ids):
            return TrackChangeRemove(trackIds: Set(ids.map { KotlinLong(value: $0) }))
        case let .edit(original, desired):
            return TrackChangeEdit(
                original: original.map { KotlinLong(value: $0) },
                desired: desired.map { KotlinLong(value: $0) }
            )
        }
    }
}

enum NeteasePlaylistChange: Sendable {
    case confirmCreation(isPublic: Bool)
    case name(String), description(String), cover(Data), publish, tracks(NeteaseTrackChange), delete

    var diagnosticKind: String {
        switch self {
        case .confirmCreation: "confirm_creation"
        case .name: "name"
        case .description: "description"
        case .cover: "cover"
        case .publish: "publish"
        case .tracks: "tracks"
        case .delete: "delete"
        }
    }

    internal func toKmp() -> any PlaylistChange {
        switch self {
        case .confirmCreation(let isPublic):
            return PlaylistChangeConfirmCreation(isPublic: isPublic)
        case .name(let value):
            return PlaylistChangeName(value: value)
        case .description(let value):
            return PlaylistChangeDescription(value: value)
        case .cover(let data):
            return PlaylistChangeCover(data: KMPBridge.byteArray(from: data))
        case .publish:
            return PlaylistChangePublish.shared
        case .tracks(let change):
            return PlaylistChangeTracks(change: change.toKmp())
        case .delete:
            return PlaylistChangeDelete.shared
        }
    }
}
