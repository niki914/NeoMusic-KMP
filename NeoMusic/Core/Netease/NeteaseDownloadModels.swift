import Foundation
@preconcurrency import NeoMusicCore

enum NeteaseDownloadState: Equatable, Sendable {
    case queued, waiting, downloading(Double), processing, downloaded, failed(String)
    var isActive: Bool {
        switch self { case .queued, .waiting, .downloading, .processing: true; default: false }
    }

    init(kmp: any DownloadState) {
        switch onEnum(of: kmp) {
        case .queued: self = .queued
        case .waiting: self = .waiting
        case .downloading(let value): self = .downloading(value.progress)
        case .processing: self = .processing
        case .downloaded: self = .downloaded
        case .failed(let value): self = .failed(value.message)
        }
    }

    func toKmp() -> any DownloadState {
        switch self {
        case .queued: DownloadStateQueued.shared
        case .waiting: DownloadStateWaiting.shared
        case .downloading(let progress): DownloadStateDownloading(progress: progress)
        case .processing: DownloadStateProcessing.shared
        case .downloaded: DownloadStateDownloaded.shared
        case .failed(let message): DownloadStateFailed(message: message)
        }
    }
}

struct NeteaseDownloadSong: Codable, Sendable, Equatable {
    var song: NeteaseMusicSong
    var albumArtist: String
    var trackNumber: Int
    var discNumber: Int
    var year: Int? = nil

    init(song: NeteaseMusicSong, albumArtist: String, trackNumber: Int, discNumber: Int, year: Int? = nil) {
        self.song = song
        self.albumArtist = albumArtist
        self.trackNumber = trackNumber
        self.discNumber = discNumber
        self.year = year
    }

    init(kmp: DownloadTrack) {
        self.song = NeteaseMusicSong(kmp: kmp.track)
        self.albumArtist = kmp.albumArtist
        self.trackNumber = Int(kmp.trackNumber)
        self.discNumber = Int(kmp.discNumber)
        self.year = kmp.year?.intValue
    }

    func toKmp() -> DownloadTrack {
        DownloadTrack(
            track: song.toKmp(),
            albumArtist: albumArtist,
            trackNumber: Int32(trackNumber),
            discNumber: Int32(discNumber),
            year: year.map { KotlinInt(int: Int32($0)) }
        )
    }
}

struct NeteaseDownloadRecord: Codable, Sendable, Equatable {
    let metadata: NeteaseDownloadSong
    let relativePath: String
    let lyricsRelativePath: String?
    let quality: NeteaseMusicQuality
    let downloadedAt: Date
    var ownerID: Int64? = nil
    var songID: Int64 { metadata.song.id }
    var song: NeteaseMusicSong { metadata.song }

    init(
        metadata: NeteaseDownloadSong,
        relativePath: String,
        lyricsRelativePath: String?,
        quality: NeteaseMusicQuality,
        downloadedAt: Date,
        ownerID: Int64? = nil
    ) {
        self.metadata = metadata
        self.relativePath = relativePath
        self.lyricsRelativePath = lyricsRelativePath
        self.quality = quality
        self.downloadedAt = downloadedAt
        self.ownerID = ownerID
    }

    init(kmp: DownloadRecord) {
        self.metadata = NeteaseDownloadSong(kmp: kmp.metadata)
        self.relativePath = kmp.relativePath
        self.lyricsRelativePath = kmp.lyricsRelativePath
        self.quality = NeteaseMusicQuality(kmp: kmp.quality)
        self.downloadedAt = KMPBridge.date(epochMillis: kmp.downloadedAtMs)
        self.ownerID = kmp.ownerId?.int64Value
    }

    func toKmp() -> DownloadRecord {
        DownloadRecord(
            metadata: metadata.toKmp(),
            relativePath: relativePath,
            lyricsRelativePath: lyricsRelativePath,
            quality: quality.toKmp(),
            downloadedAtMs: KMPBridge.epochMillis(from: downloadedAt),
            ownerId: ownerID.map { KotlinLong(value: $0) }
        )
    }
}

struct NeteaseDownloadCollection: Codable, Sendable, Equatable {
    enum Kind: String, Codable, Sendable {
        case album, playlist

        init(kmp: DownloadCollectionKind) {
            switch kmp {
            case .album: self = .album
            case .playlist: self = .playlist
            }
        }

        func toKmp() -> DownloadCollectionKind {
            switch self {
            case .album: .album
            case .playlist: .playlist
            }
        }
    }

    let kind: Kind
    let id: Int64
    let ownerID: Int64
    let title: String
    let artist: String
    let orderedSongIDs: [Int64]
    var key: String { "\(kind.rawValue):\(id)" }

    init(kind: Kind, id: Int64, ownerID: Int64, title: String, artist: String, orderedSongIDs: [Int64]) {
        self.kind = kind
        self.id = id
        self.ownerID = ownerID
        self.title = title
        self.artist = artist
        self.orderedSongIDs = orderedSongIDs
    }

    init(kmp: DownloadCollection) {
        self.kind = Kind(kmp: kmp.kind)
        self.id = kmp.id
        self.ownerID = kmp.ownerId
        self.title = kmp.title
        self.artist = kmp.artist
        self.orderedSongIDs = kmp.orderedTrackIds.map(\.int64Value)
    }

    func toKmp() -> DownloadCollection {
        DownloadCollection(
            kind: kind.toKmp(),
            id: id,
            ownerId: ownerID,
            title: title,
            artist: artist,
            orderedTrackIds: orderedSongIDs.map { KotlinLong(value: $0) }
        )
    }
}

struct NeteaseDownloadSource: Sendable {
    let url: URL
    let type: String
    let quality: NeteaseMusicQuality
    let size: Int64?

    init(url: URL, type: String, quality: NeteaseMusicQuality, size: Int64?) {
        self.url = url
        self.type = type
        self.quality = quality
        self.size = size
    }

    init?(kmp: DownloadSource) {
        guard let url = KMPBridge.url(from: kmp.url) else { return nil }
        self.url = url
        self.type = kmp.type
        self.quality = NeteaseMusicQuality(kmp: kmp.quality)
        self.size = kmp.size?.int64Value
    }

    func toKmp() -> DownloadSource {
        DownloadSource(
            url: url.absoluteString,
            type: type,
            quality: quality.toKmp(),
            size: size.map { KotlinLong(value: $0) }
        )
    }
}

struct NeteaseDownloadJob: Codable, Sendable, Equatable {
    let id: UUID
    let ownerID: Int64
    let metadata: NeteaseDownloadSong
    let requestedQuality: NeteaseMusicQuality
    var actualQuality: NeteaseMusicQuality?
    var type: String?
    var expectedSize: Int64?
    var stagedFilename: String?
    var destinationRelativePath: String?
    var error: String?
    var cancelled = false
    var isSongSelection: Bool?
    var sources: Set<String>? = nil

    init(
        id: UUID,
        ownerID: Int64,
        metadata: NeteaseDownloadSong,
        requestedQuality: NeteaseMusicQuality,
        actualQuality: NeteaseMusicQuality? = nil,
        type: String? = nil,
        expectedSize: Int64? = nil,
        stagedFilename: String? = nil,
        destinationRelativePath: String? = nil,
        error: String? = nil,
        cancelled: Bool = false,
        isSongSelection: Bool? = nil,
        sources: Set<String>? = nil
    ) {
        self.id = id
        self.ownerID = ownerID
        self.metadata = metadata
        self.requestedQuality = requestedQuality
        self.actualQuality = actualQuality
        self.type = type
        self.expectedSize = expectedSize
        self.stagedFilename = stagedFilename
        self.destinationRelativePath = destinationRelativePath
        self.error = error
        self.cancelled = cancelled
        self.isSongSelection = isSongSelection
        self.sources = sources
    }

    init(kmp: DownloadJob) {
        self.id = KMPBridge.uuid(fromString: kmp.id)
        self.ownerID = kmp.ownerId
        self.metadata = NeteaseDownloadSong(kmp: kmp.metadata)
        self.requestedQuality = NeteaseMusicQuality(kmp: kmp.requestedQuality)
        self.actualQuality = kmp.actualQuality.map(NeteaseMusicQuality.init(kmp:))
        self.type = kmp.type
        self.expectedSize = kmp.expectedSize?.int64Value
        self.stagedFilename = kmp.stagedFilename
        self.destinationRelativePath = kmp.destinationRelativePath
        self.error = kmp.error
        self.cancelled = kmp.cancelled
        self.isSongSelection = kmp.isSongSelection?.boolValue
        self.sources = kmp.sources
    }

    func toKmp() -> DownloadJob {
        DownloadJob(
            id: id.uuidString.lowercased(),
            ownerId: ownerID,
            metadata: metadata.toKmp(),
            requestedQuality: requestedQuality.toKmp(),
            actualQuality: actualQuality?.toKmp(),
            type: type,
            expectedSize: expectedSize.map { KotlinLong(value: $0) },
            stagedFilename: stagedFilename,
            destinationRelativePath: destinationRelativePath,
            error: error,
            cancelled: cancelled,
            isSongSelection: isSongSelection.map { KotlinBoolean(bool: $0) },
            sources: sources
        )
    }
}

enum NeteaseDownloadError: LocalizedError {
    case unavailable, invalidFile, accountChanged, missingMetadata
    var errorDescription: String? {
        switch self {
        case .unavailable: "此歌曲没有可下载的完整音源。"
        case .invalidFile: "下载文件不完整或格式错误，请重试。"
        case .accountChanged: "网易云账号已变化，请重新发起下载。"
        case .missingMetadata: "歌曲信息不完整，请重试。"
        }
    }
}
