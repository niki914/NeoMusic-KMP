import Foundation
@preconcurrency import NeoMusicCore

extension NeteaseHomeStore {
    func officialPlaylistCategory(id: Int64) -> NeteaseHomeCategory? {
        _ = feed
        return kmpStore.officialPlaylistCategory(id: id).map(NeteaseHomeCategory.init(kmp:))
    }

    var hotChartID: Int64? {
        _ = charts
        _ = feed
        return currentKmpState.hotChartId?.int64Value
    }

    var hotChart: NeteaseHomeFeed.Resource? {
        _ = charts
        _ = feed
        return currentKmpState.hotChart.map(NeteaseHomeFeed.Resource.init(kmp:))
    }

    var radarPlaylist: NeteaseHomeFeed.Resource? {
        _ = feed
        return currentKmpState.radarPlaylist.map(NeteaseHomeFeed.Resource.init(kmp:))
    }

    func canOpenCachedQuickAction(_ action: NeteaseHomeQuickAction) -> Bool {
        _ = daily
        _ = styleDaily
        _ = charts
        _ = feed
        _ = detailsRevision
        return currentKmpState.canOpenCachedQuickAction(action: action.toKmp(), today: Self.day(now()))
    }

    func quickActionArtwork(_ action: NeteaseHomeQuickAction) -> URL? {
        _ = daily
        _ = styleDaily
        _ = charts
        _ = feed
        _ = detailsRevision
        return KMPBridge.url(from: kmpStore.quickActionArtwork(action: action.toKmp()))
    }

    var currentDailySnapshot: NeteaseDailySnapshot? {
        _ = daily
        return currentKmpState.currentDailySnapshot(today: Self.day(now())).map(NeteaseDailySnapshot.init(kmp:))
    }

    var currentStyleDailySnapshot: NeteaseStyleDailySnapshot? {
        _ = styleDaily
        return currentKmpState.currentStyleDailySnapshot(today: Self.day(now())).map(NeteaseStyleDailySnapshot.init(kmp:))
    }

    var styleDailyTagLabel: String {
        _ = styleDaily
        _ = feed
        return currentKmpState.styleDailyTagLabel(today: Self.day(now()))
    }

    var styleDailyArtistNames: [String] {
        _ = styleDaily
        return currentKmpState.styleDailyArtistNames(today: Self.day(now()))
    }

    var dailyArtistNames: [String] {
        _ = daily
        return currentKmpState.dailyArtistNames(today: Self.day(now()))
    }

    var dailyArtistSubtitle: String {
        _ = daily
        return currentKmpState.dailyArtistSubtitle(today: Self.day(now()))
    }

    var hotChartArtistNames: [String] {
        _ = charts
        _ = feed
        _ = detailsRevision
        return currentKmpState.hotChartArtistNames
    }

    var hotChartArtistSubtitle: String {
        _ = charts
        _ = feed
        _ = detailsRevision
        return currentKmpState.hotChartArtistSubtitle
    }

    func heroCard(kind: NeteaseHomeFeed.HeroCard.Kind) -> NeteaseHomeFeed.HeroCard? {
        _ = feed
        return currentKmpState.heroCard(kind: kind.toKmp()).map(NeteaseHomeFeed.HeroCard.init(kmp:))
    }

    var heroHeartPlaylistID: Int64? {
        _ = feed
        _ = likedPlaylistID
        return currentKmpState.heroHeartPlaylistId?.int64Value
    }

    var heroHeartSeedSong: NeteaseMusicSong? {
        _ = feed
        return currentKmpState.heroHeartSeedTrack.map(NeteaseMusicSong.init(kmp:))
    }

    var heroHeartSeedSongID: Int64? {
        _ = feed
        return currentKmpState.heroHeartSeedTrackId?.int64Value
    }

    var heroRoamingSeedSongID: Int64? {
        _ = feed
        return currentKmpState.heroRoamingSeedTrackId?.int64Value
    }

    var heroRadarPlaylistID: Int64? {
        _ = feed
        return currentKmpState.heroRadarPlaylistId?.int64Value
    }

    var memoryPlaylistIDs: [Int64] {
        _ = feed
        return currentKmpState.memoryPlaylistIds.map(\.int64Value)
    }

    func memoryResource(id: Int64) -> NeteaseHomeFeed.Resource? {
        _ = feed
        return currentKmpState.memoryResource(id: id).map(NeteaseHomeFeed.Resource.init(kmp:))
    }

    func memoryArtistNames(playlistID: Int64) -> [String] {
        _ = detailsRevision
        return currentKmpState.memoryArtistNames(playlistId: playlistID)
    }

    func radarArtistNames(playlistID: Int64) -> [String] {
        _ = detailsRevision
        return currentKmpState.radarArtistNames(playlistId: playlistID)
    }

    func radarArtistSubtitle(playlistID: Int64) -> String {
        _ = detailsRevision
        return currentKmpState.radarArtistSubtitle(playlistId: playlistID)
    }

    static func uniqueArtistNames(from songs: [NeteaseMusicSong], maxSongs: Int = 35, maxNames: Int = 40) -> [String] {
        let kmpTracks = songs.prefix(maxSongs).map { $0.toKmp() }
        return HomeSelectors.shared.uniqueArtistNames(
            tracks: kmpTracks,
            maxTracks: Int32(maxSongs),
            maxNames: Int32(maxNames)
        )
    }

    static func radarArtistSubtitle(from songs: [NeteaseMusicSong]) -> String {
        HomeSelectors.shared.radarArtistSubtitle(tracks: songs.map { $0.toKmp() })
    }

    var currentDailySnapshotID: String? { currentDailySnapshot?.id }
    var currentDailySongs: [NeteaseMusicSong] { currentDailySnapshot?.songs ?? [] }

    var dailyArtworkExpiresAt: Date? {
        _ = daily
        return KMPBridge.optionalDate(epochMillis: kmpStore.dailyArtworkExpiresAtEpochMillis)
    }

    var canRequestAutoplay: Bool {
        _ = userID
        return kmpStore.canRequestAutoplay
    }

    var canRequestHeartRecommendations: Bool {
        _ = userID
        _ = likedPlaylistID
        _ = feed
        return kmpStore.canRequestHeartRecommendations
    }

    func heartRecommendations(seedID: Int64) async throws -> [NeteaseMusicSong] {
        do {
            let tracks = try await kmpStore.heartRecommendations(seedId: seedID)
            applyState(kmpStore.state.value)
            return tracks.map(NeteaseMusicSong.init(kmp:))
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func nextRoamingSongs() async throws -> [NeteaseMusicSong] {
        do {
            let tracks = try await kmpStore.nextRoamingTracks()
            applyState(kmpStore.state.value)
            return tracks.map(NeteaseMusicSong.init(kmp:))
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    @discardableResult
    func retainReferencedSongs(ids: Set<Int64>, adding songs: [NeteaseMusicSong] = []) -> Bool {
        let kmpIDs = Set(ids.map(KotlinLong.init(longLong:)))
        let changed = kmpStore.retainReferencedTracks(ids: kmpIDs, adding: songs.map { $0.toKmp() })
        applyState(kmpStore.state.value)
        return changed
    }

    func consumeRoamingBatch(id: UUID) {
        let rawID = roamingBatchIDs[id] ?? id.uuidString
        kmpStore.consumeRoamingBatch(id: rawID)
        roamingBatchIDs.removeValue(forKey: id)
    }

    func performQuickAction(
        _ action: NeteaseHomeQuickAction,
        currentSongID: Int64? = nil,
        prependSeedIfNotPlaying: Bool = false
    ) async throws -> NeteaseHomeQuickActionResult {
        do {
            let result = try await kmpStore.performQuickAction(
                action: action.toKmp(),
                currentTrackId: currentSongID.map(KotlinLong.init(longLong:)),
                prependSeedIfNotPlaying: prependSeedIfNotPlaying
            )
            applyState(kmpStore.state.value)
            return NeteaseHomeQuickActionResult(kmp: result) { [weak self] uuid, rawID in
                self?.roamingBatchIDs[uuid] = rawID
            }
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func performSimilarArtistStation(cardID: String, artistIDs: [Int64]) async throws -> [NeteaseMusicSong] {
        do {
            let tracks = try await kmpStore.performSimilarArtistStation(
                cardId: cardID,
                artistIds: artistIDs.map(KotlinLong.init(longLong:))
            )
            applyState(kmpStore.state.value)
            return tracks.map(NeteaseMusicSong.init(kmp:))
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func performSimilarSongStation(cardID: String, songIDs: [Int64]) async throws -> [NeteaseMusicSong] {
        do {
            let tracks = try await kmpStore.performSimilarSongStation(
                cardId: cardID,
                trackIds: songIDs.map(KotlinLong.init(longLong:))
            )
            applyState(kmpStore.state.value)
            return tracks.map(NeteaseMusicSong.init(kmp:))
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func autoplaySimilarSongs(
        sourceType: NeteaseSimilarRoamingSourceType,
        sourceIDs: [Int64],
        excluding: Set<Int64>
    ) async throws -> [NeteaseMusicSong] {
        do {
            let tracks = try await kmpStore.autoplaySimilarTracks(
                sourceType: sourceType.toKmp(),
                sourceIds: sourceIDs.map(KotlinLong.init(longLong:)),
                excluding: Set(excluding.map(KotlinLong.init(longLong:)))
            )
            applyState(kmpStore.state.value)
            return tracks.map(NeteaseMusicSong.init(kmp:))
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    func nextSimilarRoamingSongs(
        sourceType: NeteaseSimilarRoamingSourceType,
        sourceIDs: [Int64],
        relaySeedIDs: [Int64] = [],
        excluding: Set<Int64> = []
    ) async throws -> [NeteaseMusicSong] {
        do {
            let tracks = try await kmpStore.nextSimilarRoamingTracks(
                sourceType: sourceType.toKmp(),
                sourceIds: sourceIDs.map(KotlinLong.init(longLong:)),
                relaySeedIds: relaySeedIDs.map(KotlinLong.init(longLong:)),
                excluding: Set(excluding.map(KotlinLong.init(longLong:)))
            )
            applyState(kmpStore.state.value)
            return tracks.map(NeteaseMusicSong.init(kmp:))
        } catch {
            applyState(kmpStore.state.value)
            throw KMPBridge.mapMusicError(error)
        }
    }

    static func playlist(_ resource: NeteaseHomeFeed.Resource) -> NeteaseMusicPlaylist? {
        HomeSelectors.shared.playlist(resource: resource.toKmp()).map(NeteaseMusicPlaylist.init(kmp:))
    }
}
