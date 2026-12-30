import Foundation
@preconcurrency import NeoMusicCore

struct NeteaseArtistReference: Codable, Sendable, Equatable, Identifiable {
    let id: Int64
    let name: String
    var artworkURL: URL?

    internal init(kmp: ArtistRef) {
        self.id = kmp.id
        self.name = kmp.name
        self.artworkURL = KMPBridge.url(from: kmp.artworkUrl)
    }

    internal init(id: Int64, name: String, artworkURL: URL? = nil) {
        self.id = id
        self.name = name
        self.artworkURL = artworkURL
    }

    internal func toKmp() -> ArtistRef {
        ArtistRef(id: id, name: name, artworkUrl: artworkURL?.absoluteString)
    }

    var shareURL: URL? { URL(string: "https://music.163.com/#/artist?id=\(id)") }
}

struct NeteaseArtistAlbum: Codable, Sendable, Identifiable {
    let id: Int64
    let title: String
    let artist: String
    let artworkURL: URL?
    let publishTime: Date?
    let type: String
    let trackCount: Int
    var artists: [NeteaseArtistReference]? = nil

    internal init(kmp: Album) {
        self.id = kmp.id
        self.title = kmp.title
        self.artist = kmp.artist
        self.artworkURL = KMPBridge.url(from: kmp.artworkUrl)
        self.publishTime = KMPBridge.optionalDate(epochMillis: kmp.publishTimeMs)
        self.type = kmp.type
        self.trackCount = Int(kmp.trackCount)
        self.artists = kmp.artists?.map(NeteaseArtistReference.init(kmp:))
    }

    internal init(
        id: Int64,
        title: String,
        artist: String,
        artworkURL: URL?,
        publishTime: Date?,
        type: String,
        trackCount: Int,
        artists: [NeteaseArtistReference]? = nil
    ) {
        self.id = id
        self.title = title
        self.artist = artist
        self.artworkURL = artworkURL
        self.publishTime = publishTime
        self.type = type
        self.trackCount = trackCount
        self.artists = artists
    }

    internal func toKmp() -> Album {
        Album(
            id: id,
            title: title,
            artist: artist,
            artworkUrl: artworkURL?.absoluteString,
            publishTimeMs: KMPBridge.optionalEpochMillis(from: publishTime),
            type: type,
            trackCount: Int32(trackCount),
            artists: artists?.map { $0.toKmp() },
            releaseYear: releaseYear.map { KotlinInt(value: Int32($0)) }
        )
    }

    static let releaseTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? .gmt
    private static let releaseCalendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = releaseTimeZone
        return calendar
    }()

    var releaseYear: Int? {
        guard let publishTime else { return nil }
        return Self.releaseCalendar.component(.year, from: publishTime)
    }
}

struct NeteaseArtistDetail: Codable, Sendable {
    let artist: NeteaseArtistReference
    let biography: String
    let songs: [NeteaseMusicSong]

    internal init(kmp: NeoMusicCore.ArtistDetail) {
        self.artist = NeteaseArtistReference(kmp: kmp.artist)
        self.biography = kmp.biography
        self.songs = kmp.tracks.map(NeteaseMusicSong.init(kmp:))
    }

    internal init(artist: NeteaseArtistReference, biography: String, songs: [NeteaseMusicSong]) {
        self.artist = artist
        self.biography = biography
        self.songs = songs
    }

    internal func toKmp() -> NeoMusicCore.ArtistDetail {
        NeoMusicCore.ArtistDetail(
            artist: artist.toKmp(),
            biography: biography,
            tracks: songs.map { $0.toKmp() }
        )
    }
}

struct NeteaseArtistAlbumDetail: Codable, Sendable {
    let album: NeteaseArtistAlbum
    let songs: [NeteaseMusicSong]

    internal init(kmp: AlbumDetail) {
        self.album = NeteaseArtistAlbum(kmp: kmp.album)
        self.songs = kmp.tracks.map(NeteaseMusicSong.init(kmp:))
    }

    internal init(album: NeteaseArtistAlbum, songs: [NeteaseMusicSong]) {
        self.album = album
        self.songs = songs
    }

    internal func toKmp() -> AlbumDetail {
        AlbumDetail(
            album: album.toKmp(),
            tracks: songs.map { $0.toKmp() }
        )
    }
}
