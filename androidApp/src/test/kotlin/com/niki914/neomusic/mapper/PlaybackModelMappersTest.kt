package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.AudioQuality as UiAudioQuality
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.QueueSource
import com.niki914.neomusic.domain.model.AudioQuality as DomainAudioQuality
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.PlaybackStream
import com.niki914.neomusic.domain.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackModelMappersTest {

    private fun track(
        artists: List<ArtistRef>? = null,
        artist: String = "Some Artist",
        unavailable: Boolean = false,
        durationSeconds: Double = 12.3456,
    ) = Track(
        id = 42L,
        title = "Title",
        artist = artist,
        album = "Album",
        artworkUrl = "https://img/42.jpg",
        durationSeconds = durationSeconds,
        unavailable = unavailable,
        artists = artists,
        albumId = 7L,
    )

    @Test
    fun trackWithArtistsListMapsNamesAndIds() {
        val song = track(
            artists = listOf(ArtistRef(100L, "A"), ArtistRef(200L, "B")),
        ).toCirroSong()
        assertEquals(42L, song.id)
        assertEquals("Title", song.name)
        assertEquals(listOf("A", "B"), song.artists)
        assertEquals(listOf(100L, 200L), song.artistIds)
        assertEquals("A & B", song.artistText)
        assertEquals("Album", song.album)
        assertEquals("https://img/42.jpg", song.cover)
        assertEquals(7L, song.albumId)
        assertEquals(0, song.fee)
        assertFalse(song.explicit)
        assertFalse(song.albumExplicit)
        assertTrue(song.playable)
    }

    @Test
    fun trackWithoutArtistsFallsBackToArtistText() {
        val song = track(artists = null, artist = "Solo").toCirroSong()
        assertEquals(listOf("Solo"), song.artists)
        assertEquals(listOf(0L), song.artistIds)

        val empty = track(artists = emptyList(), artist = "Solo").toCirroSong()
        assertEquals(listOf("Solo"), empty.artists)

        val blank = track(artists = null, artist = " ").toCirroSong()
        assertEquals(emptyList<String>(), blank.artists)
        assertEquals(emptyList<Long>(), blank.artistIds)
    }

    @Test
    fun unavailableTrackIsNotPlayable() {
        assertFalse(track(unavailable = true).toCirroSong().playable)
        assertTrue(track(unavailable = false).toCirroSong().playable)
    }

    @Test
    fun durationSecondsRoundsToMsAndClampsAtZero() {
        assertEquals(12_346L, track(durationSeconds = 12.3456).toCirroSong().durationMs)
        assertEquals(0L, track(durationSeconds = 0.0004).toCirroSong().durationMs)
        assertEquals(0L, track(durationSeconds = -3.0).toCirroSong().durationMs)
    }

    private fun stream(
        expiresAtMs: Long,
        quality: DomainAudioQuality = DomainAudioQuality.LOSSLESS,
    ) = PlaybackStream(
        url = "https://cdn/song.flac",
        expiresAtMs = expiresAtMs,
        quality = quality,
        fileExtension = "flac",
        byteCount = 123_456L,
        checksum = "abc123",
    )

    @Test
    fun streamWithFutureExpiryComputesRelativeSeconds() {
        val audio = stream(expiresAtMs = 1_700_000_000_000L + 1_200_000L).toSongAudio(nowMs = 1_700_000_000_000L)
        assertEquals(1200L, audio.expiresInSeconds)
        assertEquals("https://cdn/song.flac", audio.url)
        assertEquals("flac", audio.type)
        assertEquals(123_456L, audio.sizeBytes)
        assertEquals("abc123", audio.md5)
        assertNull(audio.gainDb)
        assertNull(audio.peak)
    }

    @Test
    fun streamWithPastExpiryClampsToZero() {
        val audio = stream(expiresAtMs = 1_000L).toSongAudio(nowMs = 5_000L)
        assertEquals(0L, audio.expiresInSeconds)
    }

    @Test
    fun streamQualityMapsToUiWire() {
        assertEquals("standard", stream(0L, DomainAudioQuality.STANDARD).toSongAudio(0L).level)
        assertEquals("exhigh", stream(0L, DomainAudioQuality.HIGH).toSongAudio(0L).level)
        assertEquals("lossless", stream(0L, DomainAudioQuality.LOSSLESS).toSongAudio(0L).level)
        assertEquals("hires", stream(0L, DomainAudioQuality.HI_RES).toSongAudio(0L).level)
    }

    @Test
    fun audioQualityRoundTripsDomainUiDomain() {
        for (domain in DomainAudioQuality.entries) {
            assertEquals(domain, domain.toUiAudioQuality().toDomainAudioQuality())
        }
        assertEquals(UiAudioQuality.EXHIGH, DomainAudioQuality.HIGH.toUiAudioQuality())
        assertEquals(UiAudioQuality.HIRES, DomainAudioQuality.HI_RES.toUiAudioQuality())
        assertEquals(DomainAudioQuality.HIGH, UiAudioQuality.EXHIGH.toDomainAudioQuality())
        assertEquals(
            listOf(UiAudioQuality.STANDARD, UiAudioQuality.EXHIGH, UiAudioQuality.LOSSLESS, UiAudioQuality.HIRES),
            UiAudioQuality.supported,
        )
        assertFalse(UiAudioQuality.DOLBY in UiAudioQuality.supported)
    }

    @Test
    fun queueSourceMapsToReportSourceAndId() {
        val album = QueueSource(kind = CollectionKind.ALBUM, id = "123", title = "Album")
        assertEquals(PlaybackReportSource.ALBUM, album.toPlaybackReportSource())
        assertEquals(123L, album.toPlaybackReportSourceId())

        val playlist = QueueSource(kind = CollectionKind.PLAYLIST, id = "456")
        assertEquals(PlaybackReportSource.LIST, playlist.toPlaybackReportSource())
        assertEquals(456L, playlist.toPlaybackReportSourceId())

        assertEquals(PlaybackReportSource.LIST, null.toPlaybackReportSource())
        assertNull(null.toPlaybackReportSourceId())

        val daily = QueueSource(kind = CollectionKind.DAILY, id = "999")
        assertNull(daily.toPlaybackReportSourceId())
        assertEquals(PlaybackReportSource.LIST, daily.toPlaybackReportSource())

        val artist = QueueSource(kind = CollectionKind.ARTIST, id = "888")
        assertNull(artist.toPlaybackReportSourceId())

        val blank = QueueSource(kind = CollectionKind.PLAYLIST, id = "")
        assertNull(blank.toPlaybackReportSourceId())
        assertEquals(PlaybackReportSource.LIST, blank.toPlaybackReportSource())
    }
}
