import Foundation
@preconcurrency import NeoMusicCore

struct NeteaseDailySnapshot: Codable, Sendable, Identifiable {
    let id: String
    let date: String
    let songs: [NeteaseMusicSong]

    init(date: String, songs: [NeteaseMusicSong], id: String = UUID().uuidString) {
        self.id = id
        self.date = date
        self.songs = songs
    }

    internal init(kmp: DailySnapshot) {
        self.init(
            date: kmp.date,
            songs: kmp.tracks.map(NeteaseMusicSong.init(kmp:)),
            id: kmp.id
        )
    }

    internal func toKmp() -> DailySnapshot {
        DailySnapshot(
            date: date,
            tracks: songs.map { $0.toKmp() },
            id: id
        )
    }

    enum CodingKeys: String, CodingKey { case id, date, songs }

    init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        date = try values.decode(String.self, forKey: .date)
        songs = try values.decode([NeteaseMusicSong].self, forKey: .songs)
        id = try values.decodeIfPresent(String.self, forKey: .id) ?? date
    }
}

struct NeteaseStyleTag: Codable, Sendable, Equatable, Hashable, Identifiable {
    let tagID: Int64
    let tagName: String
    let categoryID: Int64
    let categoryName: String

    var id: String { "\(categoryID):\(tagID)" }

    init(tagID: Int64, tagName: String, categoryID: Int64, categoryName: String) {
        self.tagID = tagID
        self.tagName = tagName
        self.categoryID = categoryID
        self.categoryName = categoryName
    }

    internal init(kmp: StyleTag) {
        self.init(
            tagID: kmp.tagId,
            tagName: kmp.tagName,
            categoryID: kmp.categoryId,
            categoryName: kmp.categoryName
        )
    }

    internal func toKmp() -> StyleTag {
        StyleTag(
            tagId: tagID,
            tagName: tagName,
            categoryId: categoryID,
            categoryName: categoryName
        )
    }
}

struct NeteaseStyleCategory: Codable, Sendable, Equatable, Identifiable {
    let categoryID: Int64
    let categoryName: String
    let tags: [NeteaseStyleTag]

    var id: Int64 { categoryID }

    init(categoryID: Int64, categoryName: String, tags: [NeteaseStyleTag]) {
        self.categoryID = categoryID
        self.categoryName = categoryName
        self.tags = tags
    }

    internal init(kmp: StyleCategory) {
        self.init(
            categoryID: kmp.categoryId,
            categoryName: kmp.categoryName,
            tags: kmp.tags.map(NeteaseStyleTag.init(kmp:))
        )
    }

    internal func toKmp() -> StyleCategory {
        StyleCategory(
            categoryId: categoryID,
            categoryName: categoryName,
            tags: tags.map { $0.toKmp() }
        )
    }
}

struct NeteaseStyleDailySnapshot: Codable, Sendable, Equatable, Identifiable {
    let id: String
    let date: String
    let activeTags: [NeteaseStyleTag]
    let songs: [NeteaseMusicSong]

    var activeTagLabel: String {
        activeTags.map(\.tagName).filter { !$0.isEmpty }.joined(separator: " / ")
    }

    init(date: String, activeTags: [NeteaseStyleTag], songs: [NeteaseMusicSong], id: String = UUID().uuidString) {
        self.id = id
        self.date = date
        self.activeTags = activeTags
        self.songs = songs
    }

    internal init(kmp: StyleDailySnapshot) {
        self.init(
            date: kmp.date,
            activeTags: kmp.activeTags.map(NeteaseStyleTag.init(kmp:)),
            songs: kmp.tracks.map(NeteaseMusicSong.init(kmp:)),
            id: kmp.id
        )
    }

    internal func toKmp() -> StyleDailySnapshot {
        StyleDailySnapshot(
            date: date,
            activeTags: activeTags.map { $0.toKmp() },
            tracks: songs.map { $0.toKmp() },
            id: id
        )
    }
}

enum NeteaseHomeCategory: String, CaseIterable, Codable, Sendable {
    case likedSongs, songRecommendations, recommendedPlaylists, radarPlaylists
    case charts, followedArtists, scenePlaylists, newSongs

    internal init(kmp: HomeCategory) {
        switch kmp {
        case .likedSongs: self = .likedSongs
        case .songRecommendations: self = .songRecommendations
        case .recommendedPlaylists: self = .recommendedPlaylists
        case .radarPlaylists: self = .radarPlaylists
        case .charts: self = .charts
        case .followedArtists: self = .followedArtists
        case .scenePlaylists: self = .scenePlaylists
        case .newSongs: self = .newSongs
        }
    }

    internal func toKmp() -> HomeCategory {
        switch self {
        case .likedSongs: .likedSongs
        case .songRecommendations: .songRecommendations
        case .recommendedPlaylists: .recommendedPlaylists
        case .radarPlaylists: .radarPlaylists
        case .charts: .charts
        case .followedArtists: .followedArtists
        case .scenePlaylists: .scenePlaylists
        case .newSongs: .newSongs
        }
    }
}

enum NeteaseHomeShelfKind: String, Codable, Sendable, Equatable {
    case songs
    case covers
    case placeholder

    internal init(kmp: HomeShelfKind) {
        switch kmp {
        case .songs: self = .songs
        case .covers: self = .covers
        case .placeholder: self = .placeholder
        }
    }

    internal func toKmp() -> HomeShelfKind {
        switch self {
        case .songs: .songs
        case .covers: .covers
        case .placeholder: .placeholder
        }
    }
}

struct NeteaseMemoryPlaylistMeta: Codable, Sendable, Equatable {
    var year: Int?
    var month: Int?
    var isAnnual: Bool = false
    var eyebrow: String? = nil
    var artistsText: String? = nil
    var rawTitle: String? = nil

    init(
        year: Int?,
        month: Int?,
        isAnnual: Bool = false,
        eyebrow: String? = nil,
        artistsText: String? = nil,
        rawTitle: String? = nil
    ) {
        self.year = year
        self.month = month
        self.isAnnual = isAnnual
        self.eyebrow = eyebrow
        self.artistsText = artistsText
        self.rawTitle = rawTitle
    }

    internal init(kmp: MemoryPlaylistMeta) {
        self.init(
            year: kmp.year?.intValue,
            month: kmp.month?.intValue,
            isAnnual: kmp.isAnnual,
            eyebrow: kmp.eyebrow,
            artistsText: kmp.artistsText,
            rawTitle: kmp.rawTitle
        )
    }

    internal func toKmp() -> MemoryPlaylistMeta {
        MemoryPlaylistMeta(
            year: year.map { KotlinInt(int: Int32($0)) },
            month: month.map { KotlinInt(int: Int32($0)) },
            isAnnual: isAnnual,
            eyebrow: eyebrow,
            artistsText: artistsText,
            rawTitle: rawTitle
        )
    }
}

enum NeteaseMemoryPlaylist {
    static let blockCode = "PAGE_RECOMMEND_MONTH_YEAR_PLAYLIST"
    static let creatorName = "云村听歌足迹"
    static let defaultEyebrow = "你的足迹"

    enum Period: Equatable, Sendable {
        case monthly(year: Int?, month: Int)
        case annual(year: Int)
        case footprint
    }

    struct Descriptor: Equatable, Sendable {
        let period: Period
        let title: String
        let eyebrow: String
        let artistsText: String
        let byline: String
        let updateCaption: String?

        var year: Int? {
            switch period {
            case .monthly(let year, _): year
            case .annual(let year): year
            case .footprint: nil
            }
        }

        var month: Int? {
            switch period {
            case .monthly(_, let month): month
            case .annual, .footprint: nil
            }
        }

        var isAnnual: Bool {
            if case .annual = period { return true }
            return false
        }

        var primaryBadge: String? {
            switch period {
            case .monthly(_, let month): String(format: "%02d", month)
            case .annual(let year): String(year)
            case .footprint: nil
            }
        }

        var monthAbbreviation: String? {
            guard let month else { return nil }
            return NeteaseMemoryPlaylist.englishMonthAbbreviation(month)
        }

        var secondaryBadge: String? {
            switch period {
            case .monthly(let year, _): year.map(String.init)
            case .annual: "年度报告"
            case .footprint: nil
            }
        }
    }

    static func englishMonthAbbreviation(_ month: Int) -> String? {
        switch month {
        case 1: "Jan"
        case 2: "Feb"
        case 3: "Mar"
        case 4: "Apr"
        case 5: "May"
        case 6: "Jun"
        case 7: "Jul"
        case 8: "Aug"
        case 9: "Sep"
        case 10: "Oct"
        case 11: "Nov"
        case 12: "Dec"
        default: nil
        }
    }

    static func isMemoryCreator(_ creator: String) -> Bool {
        creator.trimmingCharacters(in: .whitespacesAndNewlines) == creatorName
    }

    static func conciseTitle(rawTitle: String, creator: String) -> String? {
        parseDescriptor(rawTitle: rawTitle, creator: creator)?.title
    }

    static func parseDescriptor(
        rawTitle: String,
        creator: String,
        blockCode: String? = nil,
        meta: NeteaseMemoryPlaylistMeta? = nil,
        description: String? = nil,
        updateFrequency: String? = nil,
        artistsFallback: [String] = []
    ) -> Descriptor? {
        guard let kmp = AppleBridgeHelpers.shared.parseMemoryPlaylistDescriptor(
            rawTitle: rawTitle,
            creator: creator,
            blockCode: blockCode,
            meta: meta?.toKmp(),
            description: description,
            updateFrequency: updateFrequency,
            artistsFallback: artistsFallback
        ) else {
            return nil
        }
        let period: Period
        switch kmp.period.kind {
        case "monthly":
            period = .monthly(year: kmp.period.year?.intValue, month: kmp.period.month?.intValue ?? 1)
        case "annual":
            period = .annual(year: kmp.period.year?.intValue ?? 0)
        default:
            period = .footprint
        }
        return Descriptor(
            period: period,
            title: kmp.title,
            eyebrow: kmp.eyebrow,
            artistsText: kmp.artistsText,
            byline: kmp.byline,
            updateCaption: kmp.updateCaption
        )
    }
}

enum NeteaseBrandText {
    static func display(_ text: String) -> String {
        AppleBridgeHelpers.shared.formatBrandText(text: text)
    }
}

enum NeteasePlaylistTitle {
    static func stripListeningDotPrefix(_ raw: String) -> String {
        AppleBridgeHelpers.shared.stripListeningDotPrefix(raw: raw)
    }

    static func display(_ title: String, creator: String, category: @autoclosure () -> NeteaseHomeCategory?) -> String {
        AppleBridgeHelpers.shared.formatPlaylistTitle(
            name: title,
            nickname: creator,
            isFavorite: false,
            category: category()?.toKmp()
        )
    }
}

enum NeteaseHomeQuickAction: String, CaseIterable, Sendable {
    case dailySongs, styleDailySongs, hotSongs, heartMode, privateRadar, privateRoaming, similarSongs

    internal init(kmp: NeoMusicCore.HomeQuickAction) {
        switch kmp {
        case .dailySongs: self = .dailySongs
        case .styleDailySongs: self = .styleDailySongs
        case .hotSongs: self = .hotSongs
        case .heartMode: self = .heartMode
        case .privateRadar: self = .privateRadar
        case .privateRoaming: self = .privateRoaming
        case .similarSongs: self = .similarSongs
        }
    }

    internal func toKmp() -> NeoMusicCore.HomeQuickAction {
        switch self {
        case .dailySongs: .dailySongs
        case .styleDailySongs: .styleDailySongs
        case .hotSongs: .hotSongs
        case .heartMode: .heartMode
        case .privateRadar: .privateRadar
        case .privateRoaming: .privateRoaming
        case .similarSongs: .similarSongs
        }
    }
}

enum NeteaseHomeQuickActionState: Equatable, Sendable {
    case loading
    case failed(String)

    internal init(kmp: any NeoMusicCore.HomeQuickActionState) {
        switch onEnum(of: kmp) {
        case .loading:
            self = .loading
        case .failed(let failed):
            self = .failed(failed.message)
        }
    }
}

enum NeteaseHomeQuickActionResult: Sendable {
    case daily(NeteaseDailySnapshot)
    case styleDaily(NeteaseStyleDailySnapshot)
    case playlist(NeteaseMusicPlaylist)
    case songs([NeteaseMusicSong])
    case roaming(id: UUID, songs: [NeteaseMusicSong])

    internal init(kmp: any HomeQuickActionResult, registerRoamingID: ((UUID, String) -> Void)? = nil) {
        switch onEnum(of: kmp) {
        case .daily(let daily):
            self = .daily(NeteaseDailySnapshot(kmp: daily.snapshot))
        case .styleDaily(let styleDaily):
            self = .styleDaily(NeteaseStyleDailySnapshot(kmp: styleDaily.snapshot))
        case .playlistItem(let item):
            self = .playlist(NeteaseMusicPlaylist(kmp: item.playlist))
        case .tracks(let tracks):
            self = .songs(tracks.tracks.map(NeteaseMusicSong.init(kmp:)))
        case .roaming(let roaming):
            let uuid = KMPBridge.uuid(fromString: roaming.id)
            registerRoamingID?(uuid, roaming.id)
            self = .roaming(id: uuid, songs: roaming.tracks.map(NeteaseMusicSong.init(kmp:)))
        }
    }
}

enum NeteaseHomeActionError: LocalizedError {
    case loginRequired, noLikedSongs, noFavoritePlaylist, noCurrentOnlineSong, noRadar, noHotChart, emptySongs
    case requestFailed(String)

    var errorDescription: String? {
        switch self {
        case .loginRequired: "请先登录网易云音乐。"
        case .noLikedSongs: "喜欢歌曲后，就可以从你喜欢的音乐开始。"
        case .noFavoritePlaylist: "暂未读取到你的喜欢歌单，请刷新后重试。"
        case .noCurrentOnlineSong: "请先播放一首网易云歌曲，再查找相似歌曲。"
        case .noRadar: "你的首页暂时没有可用的雷达歌单。"
        case .noHotChart: "排行榜目录中暂时没有热歌榜。"
        case .emptySongs: "暂时没有可播放的歌曲，请稍后重试。"
        case .requestFailed(let message): message
        }
    }
}
