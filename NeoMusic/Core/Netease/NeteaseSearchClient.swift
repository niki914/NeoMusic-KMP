import Foundation
@preconcurrency import NeoMusicCore

enum NeteaseSearchKind: Int, Codable, CaseIterable, Sendable {
    case combined = 1018, song = 1, artist = 100, album = 10, playlist = 1000

    internal init(kmp: SearchKind) {
        switch kmp {
        case .combined: self = .combined
        case .song: self = .song
        case .artist: self = .artist
        case .album: self = .album
        case .playlist: self = .playlist
        }
    }

    internal func toKmp() -> SearchKind {
        switch self {
        case .combined: .combined
        case .song: .song
        case .artist: .artist
        case .album: .album
        case .playlist: .playlist
        }
    }
}

struct NeteaseSearchResource: Codable, Sendable, Identifiable {
    let kind: NeteaseSearchKind
    let resourceID: Int64
    let title: String
    let subtitle: String
    let artworkURL: URL?
    var song: NeteaseMusicSong?

    internal init(kmp: SearchResource) {
        self.kind = NeteaseSearchKind(kmp: kmp.kind)
        self.resourceID = kmp.resourceId
        self.title = kmp.title
        self.subtitle = kmp.subtitle
        self.artworkURL = KMPBridge.url(from: kmp.artworkUrl)
        self.song = kmp.track.map(NeteaseMusicSong.init(kmp:))
    }

    internal init(
        kind: NeteaseSearchKind,
        resourceID: Int64,
        title: String,
        subtitle: String,
        artworkURL: URL?,
        song: NeteaseMusicSong? = nil
    ) {
        self.kind = kind
        self.resourceID = resourceID
        self.title = title
        self.subtitle = subtitle
        self.artworkURL = artworkURL
        self.song = song
    }

    internal func toKmp() -> SearchResource {
        SearchResource(
            kind: kind.toKmp(),
            resourceId: resourceID,
            title: title,
            subtitle: subtitle,
            artworkUrl: artworkURL?.absoluteString,
            track: song?.toKmp()
        )
    }

    var id: String { "\(kind.rawValue):\(resourceID)" }
}

struct NeteaseSearchGroup: Codable, Sendable {
    let kind: NeteaseSearchKind
    var items: [NeteaseSearchResource]
    var hasMore: Bool

    internal init(kmp: SearchGroup) {
        self.kind = NeteaseSearchKind(kmp: kmp.kind)
        self.items = kmp.items.map(NeteaseSearchResource.init(kmp:))
        self.hasMore = kmp.hasMore
    }

    internal init(kind: NeteaseSearchKind, items: [NeteaseSearchResource], hasMore: Bool) {
        self.kind = kind
        self.items = items
        self.hasMore = hasMore
    }

    internal func toKmp() -> SearchGroup {
        SearchGroup(
            kind: kind.toKmp(),
            items: items.map { $0.toKmp() },
            hasMore: hasMore
        )
    }
}

struct NeteaseSearchPage: Codable, Sendable {
    var groups: [NeteaseSearchGroup]
    let nextOffset: Int
    var hasMore: Bool

    internal init(kmp: SearchPage) {
        self.groups = kmp.groups.map(NeteaseSearchGroup.init(kmp:))
        self.nextOffset = Int(kmp.nextOffset)
        self.hasMore = kmp.hasMore
    }

    internal init(groups: [NeteaseSearchGroup], nextOffset: Int, hasMore: Bool) {
        self.groups = groups
        self.nextOffset = nextOffset
        self.hasMore = hasMore
    }

    internal func toKmp() -> SearchPage {
        SearchPage(
            groups: groups.map { $0.toKmp() },
            nextOffset: Int32(nextOffset),
            hasMore: hasMore
        )
    }
}

struct NeteaseSearchCategory: Codable, Sendable, Identifiable, Equatable {
    let name: String
    let group: Int
    let isHot: Bool

    internal init(kmp: SearchCategory) {
        self.name = kmp.name
        self.group = Int(kmp.group)
        self.isHot = kmp.isHot
    }

    internal init(name: String, group: Int, isHot: Bool) {
        self.name = name
        self.group = group
        self.isHot = isHot
    }

    internal func toKmp() -> SearchCategory {
        SearchCategory(name: name, group: Int32(group), isHot: isHot)
    }

    var id: String { name }
}

struct NeteaseSearchSuggestions: Sendable {
    var keywords: [String]
    var resources: [NeteaseSearchResource]

    internal init(kmp: SearchSuggestions) {
        self.keywords = kmp.keywords
        self.resources = kmp.resources.map(NeteaseSearchResource.init(kmp:))
    }

    internal init(keywords: [String], resources: [NeteaseSearchResource]) {
        self.keywords = keywords
        self.resources = resources
    }

    internal func toKmp() -> SearchSuggestions {
        SearchSuggestions(
            keywords: keywords,
            resources: resources.map { $0.toKmp() }
        )
    }
}

/// Thin compatibility wrapper holding transport configuration and delegating to KMP `CatalogGateway`.
final class NeteaseSearchClient: Sendable {
    let transport: NeteaseAccountClient

    init(transport: NeteaseAccountClient = .init()) {
        self.transport = transport
    }

    private func withKmpRuntime<T: Sendable>(
        _ body: (NeoMusicAppleRuntime) async throws -> T
    ) async throws -> T {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("neomusic-search-client-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let runtime = NeteaseMusicClient.makeIsolatedKmpRuntime(
            rootDirectory: root,
            transport: transport,
            artworkCache: nil,
            networkTypeDebounce: .zero
        )
        defer { runtime.close() }
        return try await body(runtime)
    }

    @concurrent func categories(credential: NeteaseCredential?) async throws -> [NeteaseSearchCategory] {
        do {
            return try await withKmpRuntime { runtime in
                let values = try await runtime.catalogGateway.searchCategories(credential: credential?.toKmp())
                return values.map(NeteaseSearchCategory.init(kmp:))
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func playlists(
        category: String,
        offset: Int = 0,
        limit: Int = 50,
        credential: NeteaseCredential?
    ) async throws -> NeteaseSearchPage {
        do {
            return try await withKmpRuntime { runtime in
                let page = try await runtime.catalogGateway.playlistsByCategory(
                    category: category,
                    offset: Int32(offset),
                    limit: Int32(limit),
                    credential: credential?.toKmp()
                )
                return NeteaseSearchPage(kmp: page)
            }
        } catch {
            throw KMPBridge.mapAccountError(error)
        }
    }

    @concurrent func search(
        _ query: String,
        kind: NeteaseSearchKind,
        offset: Int = 0,
        credential: NeteaseCredential?,
        onAuthenticationRequired: (@MainActor @Sendable () -> Void)? = nil
    ) async throws -> NeteaseSearchPage {
        do {
            return try await withKmpRuntime { runtime in
                let page = try await runtime.catalogGateway.search(
                    query: query,
                    kind: kind.toKmp(),
                    offset: Int32(offset),
                    credential: credential?.toKmp()
                )
                return NeteaseSearchPage(kmp: page)
            }
        } catch {
            let mapped = KMPBridge.mapAccountError(error)
            if mapped == .authenticationRequired {
                await onAuthenticationRequired?()
            }
            throw mapped
        }
    }

    @concurrent func suggestions(
        _ query: String,
        credential: NeteaseCredential?,
        onAuthenticationRequired: (@MainActor @Sendable () -> Void)? = nil
    ) async throws -> NeteaseSearchSuggestions {
        do {
            return try await withKmpRuntime { runtime in
                let value = try await runtime.catalogGateway.searchSuggestions(
                    query: query,
                    credential: credential?.toKmp()
                )
                return NeteaseSearchSuggestions(kmp: value)
            }
        } catch {
            let mapped = KMPBridge.mapAccountError(error)
            if mapped == .authenticationRequired {
                await onAuthenticationRequired?()
            }
            throw mapped
        }
    }

    static func resource(_ song: NeteaseMusicSong) -> NeteaseSearchResource {
        .init(kind: .song, resourceID: song.id, title: song.title, subtitle: song.artist, artworkURL: song.artworkURL, song: song)
    }
}
