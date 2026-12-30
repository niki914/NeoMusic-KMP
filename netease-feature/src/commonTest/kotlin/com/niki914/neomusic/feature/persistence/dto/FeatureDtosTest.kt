package com.niki914.neomusic.feature.persistence.dto

import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.AudioQuality
import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.DownloadCollection
import com.niki914.neomusic.domain.model.DownloadCollectionKind
import com.niki914.neomusic.domain.model.DownloadJob
import com.niki914.neomusic.domain.model.DownloadRecord
import com.niki914.neomusic.domain.model.DownloadTrack
import com.niki914.neomusic.domain.model.HomeArtistBadge
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta
import com.niki914.neomusic.domain.model.PendingPlaybackReport
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.UserProfile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

class FeatureDtosTest {
    private val sampleArtist = ArtistRef(10L, "Artist A", "https://example.com/a.jpg")
    private val sampleTrack = Track(
        id = 101L,
        title = "Song One",
        artist = "Artist A",
        album = "Album One",
        artworkUrl = "https://example.com/cover.jpg",
        durationSeconds = 213.5,
        unavailable = true,
        artists = listOf(sampleArtist),
        albumId = 202L,
        trackNumber = 3,
        discNumber = 2,
    )
    private val minimalTrack = Track(
        id = 102L,
        title = "Song Two",
        artist = "Artist B",
        album = "Album Two",
        durationSeconds = 180.0,
    )

    private inline fun <reified T> roundTrip(value: T): T =
        FeatureJson.decodeFromString(FeatureJson.encodeToString(value))

    @Test
    fun catalogDtosRoundTripLosslessly() {
        assertEquals(sampleArtist, roundTrip(sampleArtist.toDto()).toDomain())
        assertEquals(ArtistRef(11L, "Minimal"), roundTrip(ArtistRef(11L, "Minimal").toDto()).toDomain())

        assertEquals(sampleTrack, roundTrip(sampleTrack.toDto()).toDomain())
        assertEquals(minimalTrack, roundTrip(minimalTrack.toDto()).toDomain())
        val emptyArtistsTrack = minimalTrack.copy(artists = emptyList())
        assertEquals(emptyArtistsTrack, roundTrip(emptyArtistsTrack.toDto()).toDomain())
        assertNull(roundTrip(minimalTrack.toDto()).toDomain().artists)

        val playlist = Playlist(
            id = 500L,
            title = "Favorites",
            creator = "Alice",
            creatorId = 99L,
            artworkUrl = "https://example.com/p.jpg",
            trackCount = 42,
            isFavorites = true,
            isSubscribed = false,
            createTimeMs = 1_700_000_000_000L,
            updateTimeMs = 1_700_000_100_000L,
            description = "Desc",
            updateFrequency = "Weekly",
            privacy = 0,
            specialType = 5,
            coverId = 777L,
        )
        assertEquals(playlist, roundTrip(playlist.toDto()).toDomain())

        val detail = PlaylistDetail(
            playlist = playlist,
            tracks = listOf(sampleTrack, minimalTrack),
            addedTimesMs = mapOf(101L to 1_700_000_010_000L, 102L to 1_700_000_020_000L),
            trackIds = listOf(101L, 102L, 103L),
            loadedTrackCount = 2,
        )
        assertEquals(detail, roundTrip(detail.toDto()).toDomain())
        val minimalDetail = PlaylistDetail(playlist = playlist, tracks = emptyList())
        assertEquals(minimalDetail, roundTrip(minimalDetail.toDto()).toDomain())

        val album = Album(
            id = 202L,
            title = "Album One",
            artist = "Artist A",
            artworkUrl = "https://example.com/al.jpg",
            publishTimeMs = 1_699_000_000_000L,
            type = "LP",
            trackCount = 12,
            artists = listOf(sampleArtist),
            releaseYear = 2023,
        )
        assertEquals(album, roundTrip(album.toDto()).toDomain())
        val minimalAlbum = Album(id = 203L, title = "Empty", artist = "Unknown", artists = emptyList())
        assertEquals(minimalAlbum, roundTrip(minimalAlbum.toDto()).toDomain())

        val artistDetail = ArtistDetail(sampleArtist, "Bio text", listOf(sampleTrack))
        assertEquals(artistDetail, roundTrip(artistDetail.toDto()).toDomain())

        val albumDetail = AlbumDetail(album, listOf(sampleTrack, minimalTrack))
        assertEquals(albumDetail, roundTrip(albumDetail.toDto()).toDomain())

        val lyrics = RawLyrics("[00:01.00]Hi", "[00:01.00]你好", timingChecked = true, timingVersion = 2)
        assertEquals(lyrics, roundTrip(lyrics.toDto()).toDomain())
        val bareLyrics = RawLyrics("plain", "")
        assertEquals(bareLyrics, roundTrip(bareLyrics.toDto()).toDomain())
    }

    @Test
    fun homeDtosRoundTripLosslessly() {
        val tag = StyleTag(1L, "Jazz", 10L, "Genre")
        val category = StyleCategory(10L, "Genre", listOf(tag))
        assertEquals(tag, roundTrip(tag.toDto()).toDomain())
        assertEquals(category, roundTrip(category.toDto()).toDomain())

        val daily = DailySnapshot(date = "2026-12-29", tracks = listOf(sampleTrack), id = "custom-daily-id")
        assertEquals(daily, roundTrip(daily.toDto()).toDomain())

        val styleDaily = StyleDailySnapshot(
            date = "2026-12-29",
            activeTags = listOf(tag),
            tracks = listOf(minimalTrack),
            id = "custom-style-id",
        )
        assertEquals(styleDaily, roundTrip(styleDaily.toDto()).toDomain())

        val memoryMeta = MemoryPlaylistMeta(
            year = 2025,
            month = 8,
            isAnnual = false,
            eyebrow = "Memory",
            artistsText = "Artist A",
            rawTitle = "Raw",
        )
        val badge = HomeArtistBadge(10L, "Artist A", "https://example.com/b.jpg")
        val element = HomeElement(
            mainTitle = HomeTextTitle("Main"),
            subTitle = HomeTextTitle("Sub"),
            image = HomeImage("https://example.com/i.jpg"),
        )
        val resource = HomeResource(
            resourceType = "song",
            resourceId = "101",
            uiElement = element,
            track = sampleTrack,
            memoryMeta = memoryMeta,
            seedTrackIds = listOf(101L, 102L),
        )
        val creative = HomeCreative("c1", "SONG_LIST", element, listOf(resource))
        val block = HomeBlock("HOMEPAGE_BLOCK_STYLE_RCMD", element, listOf(creative))
        val heroCards = HomeHeroCardKind.entries.mapIndexed { index, kind ->
            HomeHeroCard(
                id = "hero-$index",
                kind = kind,
                eyebrow = "Eye $index",
                title = "Title $index",
                subtitle = "Sub $index",
                resourceId = "101,102",
                artworkUrl = "https://example.com/h$index.jpg",
                artists = if (index % 2 == 0) listOf(badge) else emptyList(),
                seedTrackId = 101L,
                seedTrack = if (index == 0) sampleTrack else null,
            )
        }
        val feed = HomeFeed(
            blocks = listOf(block),
            hasMore = true,
            cursor = "cursor-1",
            heroCards = heroCards,
        )
        assertEquals(memoryMeta, roundTrip(memoryMeta.toDto()).toDomain())
        assertEquals(badge, roundTrip(badge.toDto()).toDomain())
        assertEquals(element, roundTrip(element.toDto()).toDomain())
        assertEquals(resource, roundTrip(resource.toDto()).toDomain())
        assertEquals(creative, roundTrip(creative.toDto()).toDomain())
        assertEquals(block, roundTrip(block.toDto()).toDomain())
        assertEquals(feed, roundTrip(feed.toDto()).toDomain())

        val emptyFeed = HomeFeed(blocks = emptyList())
        assertEquals(emptyFeed, roundTrip(emptyFeed.toDto()).toDomain())

        val unknownHeroJson = """{"id":"x","kind":"FUTURE_KIND","eyebrow":"","title":"","subtitle":"","resourceId":""}"""
        val unknownHero = FeatureJson.decodeFromString<HomeHeroCardDto>(unknownHeroJson).toDomain()
        assertEquals(HomeHeroCardKind.PLACEHOLDER, unknownHero.kind)
    }

    @Test
    fun downloadDtosRoundTripAndEnumFallbacks() {
        val dlTrack = DownloadTrack(sampleTrack, "Album Artist", trackNumber = 3, discNumber = 2, year = 2023)
        assertEquals(dlTrack, roundTrip(dlTrack.toDto()).toDomain())

        for (quality in AudioQuality.entries) {
            val record = DownloadRecord(
                metadata = dlTrack,
                relativePath = "music/a.flac",
                lyricsRelativePath = "music/a.lrc",
                quality = quality,
                downloadedAtMs = 1_700_000_000_000L,
                ownerId = 42L,
            )
            val encoded = FeatureJson.encodeToString(record.toDto())
            assertTrue(encoded.contains("\"${quality.wireValue}\""))
            assertEquals(record, FeatureJson.decodeFromString<DownloadRecordDto>(encoded).toDomain())
        }
        assertEquals(AudioQuality.STANDARD, decodeAudioQuality("unknown_quality"))
        assertEquals(AudioQuality.HIGH, decodeAudioQuality("exhigh"))
        assertEquals(AudioQuality.STANDARD, decodeAudioQuality("high"))

        for (kind in DownloadCollectionKind.entries) {
            val collection = DownloadCollection(kind, 99L, 42L, "Title", "Artist", listOf(1L, 2L))
            assertEquals(collection, roundTrip(collection.toDto()).toDomain())
        }
        assertEquals(DownloadCollectionKind.PLAYLIST, decodeDownloadCollectionKind("playlist"))
        assertEquals(DownloadCollectionKind.ALBUM, decodeDownloadCollectionKind("OTHER"))

        val job = DownloadJob(
            id = "job-1",
            ownerId = 42L,
            metadata = dlTrack,
            requestedQuality = AudioQuality.HI_RES,
            actualQuality = AudioQuality.LOSSLESS,
            type = "flac",
            expectedSize = 30_000_000L,
            stagedFilename = "stage.tmp",
            destinationRelativePath = "music/a.flac",
            error = "temp error",
            cancelled = true,
            isSongSelection = false,
            sources = setOf("playlist:1", "album:2"),
        )
        assertEquals(job, roundTrip(job.toDto()).toDomain())
        val minimalJob = DownloadJob("job-2", 42L, dlTrack, AudioQuality.STANDARD, sources = emptySet())
        assertEquals(minimalJob, roundTrip(minimalJob.toDto()).toDomain())

        val snapshot = DownloadSnapshotDto(
            records = listOf(DownloadRecord(dlTrack, "p.mp3", quality = AudioQuality.HIGH, downloadedAtMs = 1L).toDto()),
            collections = listOf(DownloadCollection(DownloadCollectionKind.ALBUM, 1L, 42L, "A", "B", listOf(1L)).toDto()),
            jobs = listOf(job.toDto()),
        )
        assertEquals(snapshot, roundTrip(snapshot))
        assertEquals(DownloadSnapshotDto(), FeatureJson.decodeFromString("{}"))
    }

    @Test
    fun accountReportAndAvatarDtosRoundTrip() {
        val profile = UserProfile(7L, "Neo", "https://example.com/avatar.png")
        assertEquals(profile, roundTrip(profile.toDto()).toDomain())
        val bareProfile = UserProfile(8L, "NoAvatar")
        assertEquals(bareProfile, roundTrip(bareProfile.toDto()).toDomain())

        for (source in PlaybackReportSource.entries) {
            for (reason in PlaybackReportEndReason.entries) {
                val report = PendingPlaybackReport(
                    id = "uuid-${source.name}-${reason.name}",
                    ownerId = 7L,
                    trackId = 101L,
                    sourceId = 500L,
                    sourceType = source,
                    seconds = 123,
                    endReason = reason,
                    downloaded = true,
                    wifi = false,
                    recordedAtMs = 1_700_000_000_000L,
                )
                assertEquals(report, roundTrip(report.toDto()).toDomain())
            }
        }
        assertEquals(PlaybackReportSource.LIST, decodePlaybackReportSource("UNKNOWN"))
        assertEquals(PlaybackReportEndReason.INTERRUPT, decodePlaybackReportEndReason("UNKNOWN"))

        val envelope = PlaybackReportEnvelopeDto(
            pending = listOf(
                PendingPlaybackReport("r1", 7L, 1L, null, PlaybackReportSource.LIST, 10, PlaybackReportEndReason.UI, false, true, 5L).toDto(),
            ),
            draft = PendingPlaybackReport("r2", 7L, 2L, 9L, PlaybackReportSource.ALBUM, 20, PlaybackReportEndReason.PLAY_END, true, false, 6L).toDto(),
        )
        assertEquals(envelope, roundTrip(envelope))
        assertEquals(PlaybackReportEnvelopeDto(), FeatureJson.decodeFromString("{}"))

        val rawBytes = byteArrayOf(0, 1, 2, 127, -128, -1, 42)
        val avatar = AvatarSnapshotDto.fromImageBytes(7L, "https://example.com/avatar.png", rawBytes)
        val decodedAvatar = roundTrip(avatar)
        assertEquals(7L, decodedAvatar.userId)
        assertEquals("https://example.com/avatar.png", decodedAvatar.avatarUrl)
        assertContentEquals(rawBytes, decodedAvatar.decodeImageBytes())
        assertContentEquals(rawBytes, decodedAvatar.decodeImageBytesOrNull())

        val emptyAvatar = AvatarSnapshotDto.fromImageBytes(8L, null, ByteArray(0))
        assertContentEquals(ByteArray(0), roundTrip(emptyAvatar).decodeImageBytes())
        assertNull(roundTrip(emptyAvatar).avatarUrl)

        val corruptAvatar = AvatarSnapshotDto(9L, null, "!!!not-base64!!!")
        assertNull(corruptAvatar.decodeImageBytesOrNull())
    }

    @Test
    fun featureJsonOmitsNullsEncodesDefaultsAndIgnoresUnknownKeys() {
        val encoded = FeatureJson.encodeToString(minimalTrack.toDto())
        assertFalse(encoded.contains("artworkUrl"))
        assertFalse(encoded.contains("artists"))
        assertFalse(encoded.contains("albumId"))
        assertTrue(encoded.contains("\"unavailable\":false"))

        val jsonWithUnknown = """
            {"id":1,"title":"T","artist":"A","album":"Al","durationSeconds":1.0,"futureField":{"nested":[1,2,3]}}
        """.trimIndent()
        val decoded = FeatureJson.decodeFromString<TrackDto>(jsonWithUnknown).toDomain()
        assertEquals(1L, decoded.id)
        assertEquals("T", decoded.title)
        assertFalse(decoded.unavailable)
        assertNull(decoded.artworkUrl)
    }
}
