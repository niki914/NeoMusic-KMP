import Foundation
@preconcurrency import NeoMusicCore

/// Homepage resources mapped cleanly to KMP `:music-domain` `HomeFeed`.
struct NeteaseHomeFeed: Codable, Sendable, Equatable {
    struct HeroCard: Codable, Sendable, Equatable, Identifiable {
        struct ArtistBadge: Codable, Sendable, Equatable, Identifiable {
            let id: Int64
            let name: String
            let artworkURL: URL?

            init(id: Int64, name: String, artworkURL: URL?) {
                self.id = id
                self.name = name
                self.artworkURL = artworkURL
            }

            internal init(kmp: HomeArtistBadge) {
                self.init(id: kmp.id, name: kmp.name, artworkURL: KMPBridge.url(from: kmp.artworkUrl))
            }

            internal func toKmp() -> HomeArtistBadge {
                HomeArtistBadge(id: id, name: name, artworkUrl: artworkURL?.absoluteString)
            }
        }

        enum Kind: String, Codable, Sendable, Equatable {
            case dailySongs
            case styleDailySongs
            case heartMode
            case privateRoaming
            case playlist
            case similarArtist
            case similarSong
            case placeholder

            internal init(kmp: HomeHeroCardKind) {
                switch kmp {
                case .dailySongs: self = .dailySongs
                case .styleDailySongs: self = .styleDailySongs
                case .heartMode: self = .heartMode
                case .privateRoaming: self = .privateRoaming
                case .playlist: self = .playlist
                case .similarArtist: self = .similarArtist
                case .similarSong: self = .similarSong
                case .placeholder: self = .placeholder
                }
            }

            internal func toKmp() -> HomeHeroCardKind {
                switch self {
                case .dailySongs: .dailySongs
                case .styleDailySongs: .styleDailySongs
                case .heartMode: .heartMode
                case .privateRoaming: .privateRoaming
                case .playlist: .playlist
                case .similarArtist: .similarArtist
                case .similarSong: .similarSong
                case .placeholder: .placeholder
                }
            }
        }

        let id: String
        let kind: Kind
        let eyebrow: String
        let title: String
        let subtitle: String
        let resourceID: String
        let artworkURL: URL?
        var artists: [ArtistBadge]? = nil
        var seedSongID: Int64? = nil
        var seedSong: NeteaseMusicSong? = nil

        init(
            id: String,
            kind: Kind,
            eyebrow: String,
            title: String,
            subtitle: String,
            resourceID: String,
            artworkURL: URL?,
            artists: [ArtistBadge]? = nil,
            seedSongID: Int64? = nil,
            seedSong: NeteaseMusicSong? = nil
        ) {
            self.id = id
            self.kind = kind
            self.eyebrow = eyebrow
            self.title = title
            self.subtitle = subtitle
            self.resourceID = resourceID
            self.artworkURL = artworkURL
            self.artists = artists
            self.seedSongID = seedSongID
            self.seedSong = seedSong
        }

        internal init(kmp: HomeHeroCard) {
            self.init(
                id: kmp.id,
                kind: Kind(kmp: kmp.kind),
                eyebrow: kmp.eyebrow,
                title: kmp.title,
                subtitle: kmp.subtitle,
                resourceID: kmp.resourceId,
                artworkURL: KMPBridge.url(from: kmp.artworkUrl),
                artists: kmp.artists?.map(ArtistBadge.init(kmp:)),
                seedSongID: kmp.seedTrackId?.int64Value,
                seedSong: kmp.seedTrack.map(NeteaseMusicSong.init(kmp:))
            )
        }

        internal func toKmp() -> HomeHeroCard {
            HomeHeroCard(
                id: id,
                kind: kind.toKmp(),
                eyebrow: eyebrow,
                title: title,
                subtitle: subtitle,
                resourceId: resourceID,
                artworkUrl: artworkURL?.absoluteString,
                artists: artists?.map { $0.toKmp() },
                seedTrackId: seedSongID.map(KotlinLong.init(longLong:)),
                seedTrack: seedSong?.toKmp()
            )
        }

        var parsedResourceIDs: [Int64] {
            NeteaseHomeFeed.parseNumericIDList(from: resourceID)
        }
    }

    nonisolated static func parseNumericIDList(from raw: String?) -> [Int64] {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              !trimmed.isEmpty else { return [] }
        if let data = trimmed.data(using: .utf8),
           let array = try? JSONSerialization.jsonObject(with: data) as? [Any] {
            var seen = Set<Int64>()
            return array.compactMap { value -> Int64? in
                if let n = value as? Int64 { return n }
                if let n = value as? Int { return Int64(n) }
                if let s = value as? String { return Int64(s.trimmingCharacters(in: .whitespacesAndNewlines)) }
                return nil
            }.filter { $0 > 0 && seen.insert($0).inserted }
        }
        var seen = Set<Int64>()
        return trimmed
            .trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
            .split(separator: ",")
            .compactMap { Int64($0.trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(.init(charactersIn: "\"'")))) }
            .filter { $0 > 0 && seen.insert($0).inserted }
    }

    var blocks: [Block]
    let hasMore: Bool?
    let cursor: String?
    var heroCards: [HeroCard]? = nil

    init(blocks: [Block], hasMore: Bool?, cursor: String?, heroCards: [HeroCard]? = nil) {
        self.blocks = blocks
        self.hasMore = hasMore
        self.cursor = cursor
        self.heroCards = heroCards
    }

    internal init(kmp: HomeFeed) {
        self.init(
            blocks: kmp.blocks.map(Block.init(kmp:)),
            hasMore: kmp.hasMore?.boolValue,
            cursor: kmp.cursor,
            heroCards: kmp.heroCards?.map(HeroCard.init(kmp:))
        )
    }

    internal func toKmp() -> HomeFeed {
        HomeFeed(
            blocks: blocks.map { $0.toKmp() },
            hasMore: hasMore.map(KotlinBoolean.init(bool:)),
            cursor: cursor,
            heroCards: heroCards?.map { $0.toKmp() }
        )
    }

    enum BlockKind: String, Codable, Sendable {
        case charts = "NEOMUSIC_CHARTS"
        case followedArtists = "NEOMUSIC_FOLLOWED_RELEASES"
        case recommendedPlaylists = "HOMEPAGE_BLOCK_PLAYLIST_RCMD"
        case recommendedSongs = "HOMEPAGE_BLOCK_STYLE_RCMD"
        case radarPlaylists = "HOMEPAGE_BLOCK_MGC_PLAYLIST"
        case vipSongs = "HOMPAGE_BLOCK_VIP_RCMD"
        case newReleases = "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG"
        case officialPlaylists = "HOMEPAGE_BLOCK_OFFICIAL_PLAYLIST"

        internal init(kmp: HomeBlockKind) {
            switch kmp {
            case .charts: self = .charts
            case .followedArtists: self = .followedArtists
            case .recommendedPlaylists: self = .recommendedPlaylists
            case .recommendedSongs: self = .recommendedSongs
            case .radarPlaylists: self = .radarPlaylists
            case .vipSongs: self = .vipSongs
            case .newReleases: self = .newReleases
            case .officialPlaylists: self = .officialPlaylists
            }
        }

        internal func toKmp() -> HomeBlockKind {
            switch self {
            case .charts: .charts
            case .followedArtists: .followedArtists
            case .recommendedPlaylists: .recommendedPlaylists
            case .recommendedSongs: .recommendedSongs
            case .radarPlaylists: .radarPlaylists
            case .vipSongs: .vipSongs
            case .newReleases: .newReleases
            case .officialPlaylists: .officialPlaylists
            }
        }
    }

    struct Block: Codable, Sendable, Equatable, Identifiable {
        let blockCode: String
        let uiElement: Element?
        let creatives: [Creative]?

        init(blockCode: String, uiElement: Element?, creatives: [Creative]?) {
            self.blockCode = blockCode
            self.uiElement = uiElement
            self.creatives = creatives
        }

        internal init(kmp: HomeBlock) {
            self.init(
                blockCode: kmp.blockCode,
                uiElement: kmp.uiElement.map(Element.init(kmp:)),
                creatives: kmp.creatives?.map(Creative.init(kmp:))
            )
        }

        internal func toKmp() -> HomeBlock {
            HomeBlock(
                blockCode: blockCode,
                uiElement: uiElement?.toKmp(),
                creatives: creatives?.map { $0.toKmp() }
            )
        }

        var kind: BlockKind? { toKmp().kind.map(BlockKind.init(kmp:)) }
        var isNonMusicBlock: Bool { toKmp().isNonMusicBlock }
        var category: NeteaseHomeCategory? { toKmp().category.map(NeteaseHomeCategory.init(kmp:)) }
        var shelfKind: NeteaseHomeShelfKind? { toKmp().shelfKind.map(NeteaseHomeShelfKind.init(kmp:)) }
        var expandedMusicBlocks: [Block] { toKmp().expandedMusicBlocks.map(Block.init(kmp:)) }
        var contentIdentity: String { toKmp().contentIdentity }
        var id: String { toKmp().id }
        var title: String { toKmp().title }
        var hasDisplayableResources: Bool { toKmp().hasDisplayableResources }
        var resources: [Resource] { toKmp().resources.map(Resource.init(kmp:)) }
    }

    struct Creative: Codable, Sendable, Equatable {
        let creativeId: String?
        let creativeType: String?
        let uiElement: Element?
        let resources: [Resource]?

        init(creativeId: String?, creativeType: String?, uiElement: Element?, resources: [Resource]?) {
            self.creativeId = creativeId
            self.creativeType = creativeType
            self.uiElement = uiElement
            self.resources = resources
        }

        internal init(kmp: HomeCreative) {
            self.init(
                creativeId: kmp.creativeId,
                creativeType: kmp.creativeType,
                uiElement: kmp.uiElement.map(Element.init(kmp:)),
                resources: kmp.resources?.map(Resource.init(kmp:))
            )
        }

        internal func toKmp() -> HomeCreative {
            HomeCreative(
                creativeId: creativeId,
                creativeType: creativeType,
                uiElement: uiElement?.toKmp(),
                resources: resources?.map { $0.toKmp() }
            )
        }
    }

    struct Element: Codable, Sendable, Equatable {
        struct Title: Codable, Sendable, Equatable { let title: String? }
        struct Image: Codable, Sendable, Equatable { let imageUrl: String? }
        let mainTitle: Title?
        let subTitle: Title?
        let image: Image?

        init(mainTitle: Title?, subTitle: Title?, image: Image?) {
            self.mainTitle = mainTitle
            self.subTitle = subTitle
            self.image = image
        }

        internal init(kmp: HomeElement) {
            self.init(
                mainTitle: kmp.mainTitle.map { Title(title: $0.title) },
                subTitle: kmp.subTitle.map { Title(title: $0.title) },
                image: kmp.image.map { Image(imageUrl: $0.imageUrl) }
            )
        }

        internal func toKmp() -> HomeElement {
            HomeElement(
                mainTitle: mainTitle.map { HomeTextTitle(title: $0.title) },
                subTitle: subTitle.map { HomeTextTitle(title: $0.title) },
                image: image.map { HomeImage(imageUrl: $0.imageUrl) }
            )
        }
    }

    struct Resource: Codable, Sendable, Equatable, Identifiable {
        let resourceType: String?
        let resourceID: String?
        let uiElement: Element?
        let song: NeteaseMusicSong?
        var memoryMeta: NeteaseMemoryPlaylistMeta? = nil
        var seedSongIDs: [Int64]? = nil

        enum CodingKeys: String, CodingKey {
            case resourceType, resourceId, uiElement, song, memoryMeta, seedSongIDs
        }

        init(song: NeteaseMusicSong) {
            resourceType = "song"
            resourceID = String(song.id)
            uiElement = nil
            self.song = song
            self.memoryMeta = nil
            self.seedSongIDs = nil
        }

        init(
            resourceType: String?,
            resourceID: String?,
            uiElement: Element?,
            song: NeteaseMusicSong?,
            memoryMeta: NeteaseMemoryPlaylistMeta? = nil,
            seedSongIDs: [Int64]? = nil
        ) {
            self.resourceType = resourceType
            self.resourceID = resourceID
            self.uiElement = uiElement
            self.song = song
            self.memoryMeta = memoryMeta
            self.seedSongIDs = seedSongIDs
        }

        init(
            resourceType: String,
            resourceID: String,
            title: String,
            subtitle: String?,
            image: String?,
            song: NeteaseMusicSong? = nil,
            memoryMeta: NeteaseMemoryPlaylistMeta? = nil,
            seedSongIDs: [Int64]? = nil
        ) {
            self.resourceType = resourceType
            self.resourceID = resourceID
            self.uiElement = .init(
                mainTitle: .init(title: title),
                subTitle: subtitle.map { .init(title: $0) },
                image: image.map { .init(imageUrl: $0) }
            )
            self.song = song
            self.memoryMeta = memoryMeta
            self.seedSongIDs = seedSongIDs
        }

        init(type: String, id: Int64, title: String, artist: String, image: String?) {
            self.init(
                resourceType: type,
                resourceID: String(id),
                title: title,
                subtitle: artist,
                image: image
            )
        }

        internal init(kmp: HomeResource) {
            self.init(
                resourceType: kmp.resourceType,
                resourceID: kmp.resourceId,
                uiElement: kmp.uiElement.map(Element.init(kmp:)),
                song: kmp.track.map(NeteaseMusicSong.init(kmp:)),
                memoryMeta: kmp.memoryMeta.map(NeteaseMemoryPlaylistMeta.init(kmp:)),
                seedSongIDs: kmp.seedTrackIds?.map(\.int64Value)
            )
        }

        internal func toKmp() -> HomeResource {
            HomeResource(
                resourceType: resourceType,
                resourceId: resourceID,
                uiElement: uiElement?.toKmp(),
                track: song?.toKmp(),
                memoryMeta: memoryMeta?.toKmp(),
                seedTrackIds: seedSongIDs?.map(KotlinLong.init(longLong:))
            )
        }

        init(from decoder: any Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            resourceType = try c.decodeIfPresent(String.self, forKey: .resourceType)
            resourceID = (try? c.decode(String.self, forKey: .resourceId))
                ?? (try? c.decode(Int64.self, forKey: .resourceId)).map(String.init)
            uiElement = try c.decodeIfPresent(Element.self, forKey: .uiElement)
            song = try c.decodeIfPresent(NeteaseMusicSong.self, forKey: .song)
            memoryMeta = try c.decodeIfPresent(NeteaseMemoryPlaylistMeta.self, forKey: .memoryMeta)
            seedSongIDs = try c.decodeIfPresent([Int64].self, forKey: .seedSongIDs)
        }

        func encode(to encoder: any Encoder) throws {
            var c = encoder.container(keyedBy: CodingKeys.self)
            try c.encodeIfPresent(resourceType, forKey: .resourceType)
            try c.encodeIfPresent(resourceID, forKey: .resourceId)
            try c.encodeIfPresent(uiElement, forKey: .uiElement)
            try c.encodeIfPresent(song, forKey: .song)
            try c.encodeIfPresent(memoryMeta, forKey: .memoryMeta)
            try c.encodeIfPresent(seedSongIDs, forKey: .seedSongIDs)
        }

        var id: String { toKmp().id }
        var isDisplayable: Bool { toKmp().isDisplayable }
        var numericID: Int64? { toKmp().numericId?.int64Value }
        var resolvedSeedSongIDs: [Int64] { toKmp().resolvedSeedTrackIds.map(\.int64Value) }
        var isSupportedMusicResource: Bool { toKmp().isSupportedMusicResource }
        var title: String { toKmp().title }
        var artworkURL: URL? { KMPBridge.url(from: toKmp().artworkUrl) }

        func replacingImage(_ imageURL: String?) -> Resource {
            Resource(kmp: toKmp().replacingImage(imageUrl: imageURL))
        }

        func attachingSong(_ enrichedSong: NeteaseMusicSong) -> Resource {
            Resource(kmp: toKmp().attachingTrack(enrichedTrack: enrichedSong.toKmp()))
        }
    }

    func merging(_ page: Self) -> Self {
        NeteaseHomeFeed(kmp: toKmp().merging(page: page.toKmp()))
    }
}
