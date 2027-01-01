package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.domain.model.Album
import com.niki914.neomusic.domain.model.AlbumDetail
import com.niki914.neomusic.domain.model.ArtistDetail
import com.niki914.neomusic.domain.model.ArtistRef
import com.niki914.neomusic.domain.model.Playlist as DomainPlaylist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionModelMappersTest {

    private fun track(id: Long, artworkUrl: String? = "https://img/$id.jpg") = Track(
        id = id,
        title = "Song$id",
        artist = "Artist$id",
        album = "Album$id",
        artworkUrl = artworkUrl,
        durationSeconds = 180.0,
        artists = listOf(ArtistRef(id = 100L + id, name = "Artist$id")),
        albumId = 200L + id,
    )

    private fun domainPlaylist(
        id: Long = 7L,
        title: String = "夜晚歌单",
        artworkUrl: String? = "https://img/pl.jpg",
        specialType: Int? = null,
        isSubscribed: Boolean? = false,
    ) = DomainPlaylist(
        id = id,
        title = title,
        creator = "Neo",
        creatorId = 42L,
        artworkUrl = artworkUrl,
        trackCount = 3,
        isFavorites = false,
        isSubscribed = isSubscribed,
        updateTimeMs = 1_700_000_000_000L,
        description = "深夜歌单简介",
        specialType = specialType,
    )

    @Test
    fun playlistDetailMapsInfoAndSongs() {
        val detail = PlaylistDetail(
            playlist = domainPlaylist(),
            tracks = listOf(track(1L), track(2L)),
        )

        val mapped = detail.toCirroCollectionDetail(subscribed = true)

        assertEquals(CollectionKind.PLAYLIST, mapped.info.kind)
        assertEquals(7L, mapped.info.id)
        assertEquals("夜晚歌单", mapped.info.title)
        assertEquals("Neo", mapped.info.author)
        assertEquals("深夜歌单简介", mapped.info.description)
        assertEquals("https://img/pl.jpg", mapped.info.cover)
        assertEquals(1_700_000_000_000L, mapped.info.updateTimeMs)
        assertEquals(3, mapped.info.trackCount)
        assertTrue(mapped.info.subscribed)
        assertEquals(listOf(1L, 2L), mapped.songs.map { it.id })
        assertEquals("Song1", mapped.songs[0].name)
        assertEquals(listOf("Artist1"), mapped.songs[0].artists)
        assertEquals(180_000L, mapped.songs[0].durationMs)
    }

    @Test
    fun chartDetailUsesFirstTrackArtworkAndChartKind() {
        val detail = PlaylistDetail(
            playlist = domainPlaylist(
                id = 1L,
                title = "云音乐热歌榜",
                artworkUrl = "https://img/chart.jpg",
                specialType = 10,
                isSubscribed = null,
            ),
            tracks = listOf(track(1L, artworkUrl = null), track(2L, artworkUrl = "https://img/first.jpg")),
        )

        val mapped = detail.toCirroCollectionDetail(subscribed = false)

        assertEquals(CollectionKind.CHART, mapped.info.kind)
        assertEquals("https://img/first.jpg", mapped.info.cover)
        assertFalse(mapped.info.subscribed)
    }

    @Test
    fun albumDetailMapsArtistsAndTrackCountFallback() {
        val detail = AlbumDetail(
            album = Album(
                id = 9L,
                title = "测试专辑",
                artist = "某歌手",
                artworkUrl = "https://img/album.jpg",
                publishTimeMs = 1_600_000_000_000L,
                type = "Single",
                trackCount = 0,
                artists = listOf(ArtistRef(5L, "主唱"), ArtistRef(6L, "合唱")),
            ),
            tracks = listOf(track(1L), track(2L)),
        )

        val mapped = detail.toCirroCollectionDetail(subscribed = true)

        assertEquals(CollectionKind.ALBUM, mapped.info.kind)
        assertEquals("Single", mapped.info.albumType)
        assertEquals(2, mapped.info.trackCount)
        assertEquals(5L, mapped.info.primaryArtistId)
        assertEquals("主唱", mapped.info.primaryArtistName)
        assertEquals(listOf("主唱", "合唱"), mapped.info.artistNames)
        assertEquals(listOf(5L, 6L), mapped.info.artistIds)
        assertTrue(mapped.info.subscribed)
    }

    @Test
    fun artistDetailMapsBiographyAsDescription() {
        val detail = ArtistDetail(
            artist = ArtistRef(11L, "歌手甲", "https://img/artist.jpg"),
            biography = "歌手甲的简介",
            tracks = listOf(track(1L)),
        )

        val mapped = detail.toCirroCollectionDetail(subscribed = false)

        assertEquals(CollectionKind.ARTIST, mapped.info.kind)
        assertEquals("歌手甲", mapped.info.title)
        assertEquals("歌手甲的简介", mapped.info.description)
        assertEquals("https://img/artist.jpg", mapped.info.cover)
        assertEquals(1, mapped.info.trackCount)
        assertFalse(mapped.info.subscribed)
    }

    @Test
    fun albumAndArtistRefMapToCollectionInfo() {
        val album = Album(
            id = 3L,
            title = "专辑三",
            artist = "歌手乙",
            artworkUrl = null,
            publishTimeMs = null,
            type = "专辑",
            trackCount = 10,
        )
        val albumInfo = album.toCirroCollectionInfo()
        assertEquals(CollectionKind.ALBUM, albumInfo.kind)
        assertEquals("", albumInfo.cover)
        assertEquals(0L, albumInfo.updateTimeMs)
        assertFalse(albumInfo.subscribed)
        assertTrue(album.toCirroCollectionInfo(subscribed = true).subscribed)

        val artistInfo = ArtistRef(4L, "歌手丙", "https://img/p.jpg").toCirroCollectionInfo()
        assertEquals(CollectionKind.ARTIST, artistInfo.kind)
        assertEquals("歌手丙", artistInfo.title)
        assertEquals("https://img/p.jpg", artistInfo.cover)
        assertFalse(artistInfo.subscribed)
    }
}
