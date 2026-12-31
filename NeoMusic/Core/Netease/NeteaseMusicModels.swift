import Foundation
@preconcurrency import NeoMusicCore

struct NeteaseMusicSong: Codable, Sendable, Equatable, Identifiable {
    let id: Int64
    let title: String
    let artist: String
    let album: String
    let artworkURL: URL?
    let duration: Double
    var unavailable = false
    var artists: [NeteaseArtistReference]? = nil
    var albumID: Int64? = nil
    var trackNumber: Int? = nil
    var discNumber: Int? = nil

    internal init(kmp: Track) {
        self.id = kmp.id
        self.title = kmp.title
        self.artist = kmp.artist
        self.album = kmp.album
        self.artworkURL = KMPBridge.url(from: kmp.artworkUrl)
        self.duration = kmp.durationSeconds
        self.unavailable = kmp.unavailable
        self.artists = kmp.artists?.map(NeteaseArtistReference.init(kmp:))
        self.albumID = kmp.albumId?.int64Value
        self.trackNumber = kmp.trackNumber.map { Int($0.int32Value) }
        self.discNumber = kmp.discNumber.map { Int($0.int32Value) }
    }

    internal init(
        id: Int64,
        title: String,
        artist: String,
        album: String,
        artworkURL: URL?,
        duration: Double,
        unavailable: Bool = false,
        artists: [NeteaseArtistReference]? = nil,
        albumID: Int64? = nil,
        trackNumber: Int? = nil,
        discNumber: Int? = nil
    ) {
        self.id = id
        self.title = title
        self.artist = artist
        self.album = album
        self.artworkURL = artworkURL
        self.duration = duration
        self.unavailable = unavailable
        self.artists = artists
        self.albumID = albumID
        self.trackNumber = trackNumber
        self.discNumber = discNumber
    }

    internal func toKmp() -> Track {
        Track(
            id: id,
            title: title,
            artist: artist,
            album: album,
            artworkUrl: artworkURL?.absoluteString,
            durationSeconds: duration,
            unavailable: unavailable,
            artists: artists?.map { $0.toKmp() },
            albumId: albumID.map { KotlinLong(value: $0) },
            trackNumber: trackNumber.map { KotlinInt(value: Int32($0)) },
            discNumber: discNumber.map { KotlinInt(value: Int32($0)) }
        )
    }
}

struct NeteaseMusicPlaylist: Codable, Sendable, Equatable, Identifiable {
    let id: Int64
    let title: String
    let creator: String
    let creatorID: Int64
    let artworkURL: URL?
    let trackCount: Int
    var isFavorites: Bool
    var isSubscribed: Bool? = nil
    var createTime: Date? = nil
    var updateTime: Date? = nil
    var description: String? = nil
    var updateFrequency: String? = nil
    var privacy: Int? = nil
    var specialType: Int? = nil
    var coverID: Int64? = nil

    internal init(kmp: Playlist) {
        self.id = kmp.id
        self.title = kmp.title
        self.creator = kmp.creator
        self.creatorID = kmp.creatorId
        self.artworkURL = KMPBridge.url(from: kmp.artworkUrl)
        self.trackCount = Int(kmp.trackCount)
        self.isFavorites = kmp.isFavorites
        self.isSubscribed = kmp.isSubscribed?.boolValue
        self.createTime = KMPBridge.optionalDate(epochMillis: kmp.createTimeMs)
        self.updateTime = KMPBridge.optionalDate(epochMillis: kmp.updateTimeMs)
        self.description = kmp.description_
        self.updateFrequency = kmp.updateFrequency
        self.privacy = kmp.privacy.map { Int($0.int32Value) }
        self.specialType = kmp.specialType.map { Int($0.int32Value) }
        self.coverID = kmp.coverId?.int64Value
    }

    internal init(
        id: Int64,
        title: String,
        creator: String,
        creatorID: Int64,
        artworkURL: URL?,
        trackCount: Int,
        isFavorites: Bool,
        isSubscribed: Bool? = nil,
        createTime: Date? = nil,
        updateTime: Date? = nil,
        description: String? = nil,
        updateFrequency: String? = nil,
        privacy: Int? = nil,
        specialType: Int? = nil,
        coverID: Int64? = nil
    ) {
        self.id = id
        self.title = title
        self.creator = creator
        self.creatorID = creatorID
        self.artworkURL = artworkURL
        self.trackCount = trackCount
        self.isFavorites = isFavorites
        self.isSubscribed = isSubscribed
        self.createTime = createTime
        self.updateTime = updateTime
        self.description = description
        self.updateFrequency = updateFrequency
        self.privacy = privacy
        self.specialType = specialType
        self.coverID = coverID
    }

    internal func toKmp() -> Playlist {
        Playlist(
            id: id,
            title: title,
            creator: creator,
            creatorId: creatorID,
            artworkUrl: artworkURL?.absoluteString,
            trackCount: Int32(trackCount),
            isFavorites: isFavorites,
            isSubscribed: isSubscribed.map { KotlinBoolean(value: $0) },
            createTimeMs: KMPBridge.optionalEpochMillis(from: createTime),
            updateTimeMs: KMPBridge.optionalEpochMillis(from: updateTime),
            description: description,
            updateFrequency: updateFrequency,
            privacy: privacy.map { KotlinInt(value: Int32($0)) },
            specialType: specialType.map { KotlinInt(value: Int32($0)) },
            coverId: coverID.map { KotlinLong(value: $0) }
        )
    }

    var isOfficialChart: Bool {
        toKmp().isOfficialChart
    }

    func isManageable(by owner: Int64) -> Bool {
        toKmp().isManageable(ownerId: owner)
    }
}

struct NeteasePlaylistDetail: Codable, Sendable {
    let playlist: NeteaseMusicPlaylist
    let songs: [NeteaseMusicSong]
    let addedTimes: [Int64: Date]
    var trackIDs: [Int64]? = nil
    var loadedTrackCount: Int? = nil

    internal init(kmp: PlaylistDetail) {
        self.playlist = NeteaseMusicPlaylist(kmp: kmp.playlist)
        self.songs = kmp.tracks.map(NeteaseMusicSong.init(kmp:))
        var times: [Int64: Date] = [:]
        times.reserveCapacity(kmp.addedTimesMs.count)
        for (key, value) in kmp.addedTimesMs {
            times[key.int64Value] = KMPBridge.date(epochMillis: value.int64Value)
        }
        self.addedTimes = times
        self.trackIDs = kmp.trackIds?.map(\.int64Value)
        self.loadedTrackCount = kmp.loadedTrackCount.map { Int($0.int32Value) }
    }

    internal init(
        playlist: NeteaseMusicPlaylist,
        songs: [NeteaseMusicSong],
        addedTimes: [Int64: Date],
        trackIDs: [Int64]? = nil,
        loadedTrackCount: Int? = nil
    ) {
        self.playlist = playlist
        self.songs = songs
        self.addedTimes = addedTimes
        self.trackIDs = trackIDs
        self.loadedTrackCount = loadedTrackCount
    }

    internal func toKmp() -> PlaylistDetail {
        var times: [KotlinLong: KotlinLong] = [:]
        times.reserveCapacity(addedTimes.count)
        for (key, value) in addedTimes {
            times[KotlinLong(value: key)] = KotlinLong(value: KMPBridge.epochMillis(from: value))
        }
        return PlaylistDetail(
            playlist: playlist.toKmp(),
            tracks: songs.map { $0.toKmp() },
            addedTimesMs: times,
            trackIds: trackIDs?.map { KotlinLong(value: $0) },
            loadedTrackCount: loadedTrackCount.map { KotlinInt(value: Int32($0)) }
        )
    }

    var orderedTrackIDs: [Int64] { trackIDs ?? songs.map(\.id) }

    func displayArtworkURL(ownerID: Int64? = nil, isChart: Bool = false) -> URL? {
        if isChart || playlist.isOfficialChart {
            return songs.first(where: { $0.artworkURL != nil })?.artworkURL
        }
        return playlist.artworkURL
    }

    static let initialPageSize = 100
    var initialPageCount: Int { min(Self.initialPageSize, orderedTrackIDs.count) }
    var hasInitialPage: Bool { nextOffset >= initialPageCount }
    var nextOffset: Int { min(max(0, loadedTrackCount ?? songs.count), orderedTrackIDs.count) }
    var isComplete: Bool { nextOffset >= orderedTrackIDs.count }
}

enum NeteaseMusicQuality: String, Codable, CaseIterable, Sendable {
    case standard, high = "exhigh", lossless, hiRes = "hires"

    internal init(kmp: AudioQuality) {
        switch kmp {
        case .standard: self = .standard
        case .high: self = .high
        case .lossless: self = .lossless
        case .hiRes: self = .hiRes
        }
    }

    internal func toKmp() -> AudioQuality {
        switch self {
        case .standard: .standard
        case .high: .high
        case .lossless: .lossless
        case .hiRes: .hiRes
        }
    }

    var title: String {
        switch self {
        case .standard: "标准"
        case .high: "高品质"
        case .lossless: "无损"
        case .hiRes: "高解析度无损"
        }
    }

    var isLosslessOrHigher: Bool {
        toKmp().isLosslessOrHigher
    }

    var fallbacks: [Self] {
        toKmp().fallbacks.map(Self.init(kmp:))
    }

    static func resolveServerLevel(_ rawLevel: String?, fileExtension: String?, requested: Self) -> Self {
        Self(kmp: AudioQuality.companion.resolveServerLevel(
            rawLevel: rawLevel,
            fileExtension: fileExtension,
            requested: requested.toKmp()
        ))
    }
}

struct NeteaseMusicStream: Sendable {
    let url: URL
    let expiresAt: Date
    let quality: NeteaseMusicQuality
    var fileExtension: String? = nil
    var byteCount: Int64? = nil
    var checksum: String? = nil
    var isAccompaniment: Bool = false

    internal init(kmp: PlaybackStream) {
        self.url = KMPBridge.url(from: kmp.url) ?? URL(string: kmp.url) ?? URL(string: "https://invalid.local")!
        self.expiresAt = KMPBridge.date(epochMillis: kmp.expiresAtMs)
        self.quality = NeteaseMusicQuality(kmp: kmp.quality)
        self.fileExtension = kmp.fileExtension
        self.byteCount = kmp.byteCount?.int64Value
        self.checksum = kmp.checksum
        self.isAccompaniment = kmp.isAccompaniment
    }

    internal init(
        url: URL,
        expiresAt: Date,
        quality: NeteaseMusicQuality,
        fileExtension: String? = nil,
        byteCount: Int64? = nil,
        checksum: String? = nil,
        isAccompaniment: Bool = false
    ) {
        self.url = url
        self.expiresAt = expiresAt
        self.quality = quality
        self.fileExtension = fileExtension
        self.byteCount = byteCount
        self.checksum = checksum
        self.isAccompaniment = isAccompaniment
    }

    internal func toKmp() -> PlaybackStream {
        PlaybackStream(
            url: url.absoluteString,
            expiresAtMs: KMPBridge.epochMillis(from: expiresAt),
            quality: quality.toKmp(),
            fileExtension: fileExtension,
            byteCount: byteCount.map { KotlinLong(value: $0) },
            checksum: checksum,
            isAccompaniment: isAccompaniment
        )
    }

    var contentVersion: String? {
        if isAccompaniment {
            return checksum.map { "accompany:\(quality.rawValue):\($0)" } ?? "accompany:\(quality.rawValue)"
        }
        guard let checksum else { return nil }
        return quality.rawValue + ":" + checksum
    }
}

struct NeteaseMusicLyrics: Codable, Sendable {
    static let currentTimingVersion = 3
    let original: String
    let translation: String
    var timingChecked: Bool? = nil
    var timingVersion: Int? = nil

    internal init(kmp: RawLyrics) {
        self.original = kmp.original
        self.translation = kmp.translation
        self.timingChecked = kmp.timingChecked.map { $0.boolValue }
        self.timingVersion = kmp.timingVersion.map { Int($0.int32Value) }
    }

    internal init(
        original: String,
        translation: String,
        timingChecked: Bool? = nil,
        timingVersion: Int? = nil
    ) {
        self.original = original
        self.translation = translation
        self.timingChecked = timingChecked
        self.timingVersion = timingVersion
    }

    internal func toKmp() -> RawLyrics {
        RawLyrics(
            original: original,
            translation: translation,
            timingChecked: timingChecked.map { KotlinBoolean(value: $0) },
            timingVersion: timingVersion.map { KotlinInt(value: Int32($0)) }
        )
    }
}

enum NeteaseMusicError: LocalizedError {
    case unavailable
    var errorDescription: String? { "此歌曲当前没有可用的完整音源。" }
}
