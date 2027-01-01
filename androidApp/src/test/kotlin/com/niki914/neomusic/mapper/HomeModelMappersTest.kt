package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.domain.model.AccountValidationState
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.domain.model.UserProfile as DomainUserProfile
import com.niki914.neomusic.feature.account.AccountState
import com.niki914.neomusic.feature.home.HomeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeModelMappersTest {

    private fun track(id: Long, title: String = "Song$id", artworkUrl: String? = "https://img/$id.jpg") = Track(
        id = id,
        title = title,
        artist = "Artist$id",
        album = "Album$id",
        artworkUrl = artworkUrl,
        durationSeconds = 180.0,
    )

    private fun playlistResource(
        id: Long,
        title: String,
        cover: String? = null,
        creator: String? = null,
        meta: MemoryPlaylistMeta? = null,
    ) = HomeResource(
        resourceType = "list",
        resourceId = id.toString(),
        uiElement = HomeElement(
            mainTitle = HomeTextTitle(title),
            subTitle = creator?.let(::HomeTextTitle),
            image = cover?.let(::HomeImage),
        ),
        memoryMeta = meta,
    )

    private fun playlistBlock(
        code: String,
        title: String,
        resources: List<HomeResource>,
    ) = HomeBlock(
        blockCode = code,
        uiElement = HomeElement(subTitle = HomeTextTitle(title)),
        creatives = listOf(HomeCreative(resources = resources)),
    )

    private fun domainPlaylist(
        id: Long,
        title: String = "Playlist$id",
        artworkUrl: String? = "https://img/p$id.jpg",
        specialType: Int? = null,
    ) = Playlist(
        id = id,
        title = title,
        creator = "网易云音乐",
        creatorId = 0L,
        artworkUrl = artworkUrl,
        trackCount = 42,
        isFavorites = false,
        specialType = specialType,
    )

    @Test
    fun feedPlaylistBlockMapsPlaylists() {
        val state = HomeState(
            feed = HomeFeed(
                blocks = listOf(
                    playlistBlock(
                        code = "HOMEPAGE_BLOCK_PLAYLIST_RCMD",
                        title = "每日推荐歌单",
                        resources = listOf(
                            playlistResource(10L, "每日歌单", cover = "https://img/10.jpg", creator = "NeoMusic"),
                        ),
                    ),
                ),
            ),
        )

        val blocks = state.toCirroDisplayBlocks()

        assertEquals(1, blocks.size)
        val block = blocks.single()
        assertEquals("HOMEPAGE_BLOCK_PLAYLIST_RCMD", block.code)
        assertEquals("每日推荐歌单", block.title)
        assertEquals(1, block.playlists.size)
        assertEquals(10L, block.playlists.single().id)
        assertEquals("每日歌单", block.playlists.single().name)
        assertEquals("https://img/10.jpg", block.playlists.single().cover)
        assertEquals("NeoMusic", block.playlists.single().creator)
        assertTrue(block.collections.isEmpty())
        assertTrue(block.columns.isEmpty())
    }

    @Test
    fun officialChartUsesFirstSongArtwork() {
        val chartDetail = PlaylistDetail(
            playlist = domainPlaylist(1L, title = "云音乐热歌榜", artworkUrl = "https://img/chart.jpg", specialType = 10),
            tracks = listOf(
                track(101L, artworkUrl = null),
                track(102L, artworkUrl = "https://img/first.jpg"),
                track(103L, artworkUrl = "https://img/second.jpg"),
            ),
        )
        val state = HomeState(
            feed = HomeFeed(
                blocks = listOf(
                    playlistBlock(
                        code = "HOMEPAGE_BLOCK_PLAYLIST_RCMD",
                        title = "每日推荐歌单",
                        resources = listOf(
                            playlistResource(2L, "普通歌单", cover = "https://img/plain.jpg"),
                        ),
                    ),
                ),
            ),
            charts = playlistBlock(
                code = "HOMEPAGE_BLOCK_TOPLIST",
                title = "排行榜",
                resources = listOf(
                    playlistResource(1L, "云音乐热歌榜", cover = "https://img/chart.jpg"),
                ),
            ),
            cachedDetails = mapOf(
                1L to chartDetail,
                2L to PlaylistDetail(
                    playlist = domainPlaylist(2L, title = "普通歌单", artworkUrl = "https://img/detail2.jpg"),
                    tracks = listOf(track(201L, artworkUrl = "https://img/track2.jpg")),
                ),
            ),
        )

        val blocks = state.toCirroDisplayBlocks()
        val chart = blocks.first { it.code == "HOMEPAGE_BLOCK_TOPLIST" }
        assertEquals("https://img/first.jpg", chart.playlists.single().cover)
        assertEquals(42, chart.playlists.single().trackCount)

        val feed = blocks.first { it.code == "HOMEPAGE_BLOCK_PLAYLIST_RCMD" }
        assertEquals("https://img/plain.jpg", feed.playlists.single().cover)
    }

    @Test
    fun expandedNewAlbumNewSongSplitsSongsAndAlbums() {
        val songResource = HomeResource(
            resourceType = "song",
            resourceId = "1",
            track = track(1L),
        )
        val albumResource = HomeResource(
            resourceType = "album",
            resourceId = "9",
            uiElement = HomeElement(
                mainTitle = HomeTextTitle("新专辑"),
                subTitle = HomeTextTitle("某歌手"),
                image = HomeImage("https://img/album.jpg"),
            ),
        )
        val state = HomeState(
            feed = HomeFeed(
                blocks = listOf(
                    HomeBlock(
                        blockCode = "HOMEPAGE_BLOCK_NEW_ALBUM_NEW_SONG",
                        uiElement = HomeElement(subTitle = HomeTextTitle("新歌新碟")),
                        creatives = listOf(HomeCreative(resources = listOf(songResource, albumResource))),
                    ),
                ),
            ),
        )

        val blocks = state.toCirroDisplayBlocks()

        assertEquals(2, blocks.size)
        val songs = blocks.first { it.columns.isNotEmpty() }
        assertEquals("新歌速递", songs.title)
        assertEquals(listOf(1L), songs.songs.map { it.id })
        val albums = blocks.first { it.collections.isNotEmpty() }
        assertEquals("新碟上架", albums.title)
        val album = albums.collections.single()
        assertEquals(CollectionKind.ALBUM, album.kind)
        assertEquals(9L, album.id)
        assertEquals("某歌手", album.author)
        assertEquals("https://img/album.jpg", album.cover)
    }

    @Test
    fun songBlockGroupsByCreativeWhenMultiSongCreatives() {
        fun song(id: Long) = HomeResource(resourceType = "song", resourceId = id.toString(), track = track(id))
        val state = HomeState(
            feed = HomeFeed(
                blocks = listOf(
                    HomeBlock(
                        blockCode = "PAGE_RECOMMEND_RED_SIMILAR_SONG",
                        uiElement = HomeElement(subTitle = HomeTextTitle("根据你喜欢的歌曲推荐")),
                        creatives = listOf(
                            HomeCreative(resources = listOf(song(1L), song(2L), song(3L))),
                            HomeCreative(resources = listOf(song(4L), song(5L), song(6L))),
                        ),
                    ),
                ),
            ),
        )

        val block = state.toCirroDisplayBlocks().single()

        assertEquals(listOf(3, 3), block.columns.map { it.size })
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), block.songs.map { it.id })
    }

    @Test
    fun songBlockChunksFlatSongsIntoColumnsOfThree() {
        fun song(id: Long) = HomeResource(resourceType = "song", resourceId = id.toString(), track = track(id))
        val state = HomeState(
            feed = HomeFeed(
                blocks = listOf(
                    HomeBlock(
                        blockCode = "PAGE_RECOMMEND_RED_SIMILAR_SONG",
                        uiElement = HomeElement(subTitle = HomeTextTitle("根据你喜欢的歌曲推荐")),
                        creatives = listOf(
                            HomeCreative(resources = listOf(song(1L))),
                            HomeCreative(resources = listOf(song(2L))),
                            HomeCreative(resources = listOf(song(3L))),
                            HomeCreative(resources = listOf(song(4L))),
                        ),
                    ),
                ),
            ),
        )

        val block = state.toCirroDisplayBlocks().single()

        assertEquals(listOf(3, 1), block.columns.map { it.size })
        assertEquals(listOf(1L, 2L, 3L, 4L), block.songs.map { it.id })
    }

    @Test
    fun songBlockDeduplicatesSongsAcrossColumns() {
        fun song(id: Long) = HomeResource(resourceType = "song", resourceId = id.toString(), track = track(id))
        val state = HomeState(
            feed = HomeFeed(
                blocks = listOf(
                    HomeBlock(
                        blockCode = "PAGE_RECOMMEND_RED_SIMILAR_SONG",
                        uiElement = HomeElement(subTitle = HomeTextTitle("根据你喜欢的歌曲推荐")),
                        creatives = listOf(
                            HomeCreative(resources = listOf(song(1L), song(2L), song(3L))),
                            HomeCreative(resources = listOf(song(3L), song(4L))),
                        ),
                    ),
                ),
            ),
        )

        val block = state.toCirroDisplayBlocks().single()

        assertEquals(listOf(1L, 2L, 3L, 4L), block.songs.map { it.id })
        assertEquals(listOf(listOf(1L, 2L, 3L), listOf(4L)), block.columns.map { column -> column.map { it.id } })
    }

    @Test
    fun displayBlocksDedupeAcrossSourcesAndAppendUnseenRecommendations() {
        val charts = playlistBlock(
            code = "HOMEPAGE_BLOCK_TOPLIST",
            title = "排行榜",
            resources = listOf(playlistResource(1L, "云音乐热歌榜", cover = "https://img/chart.jpg")),
        )
        val state = HomeState(
            feed = HomeFeed(blocks = listOf(charts)),
            charts = charts,
            recommendations = listOf(
                domainPlaylist(1L, title = "云音乐热歌榜", artworkUrl = "https://img/chart.jpg"),
                domainPlaylist(5L, title = "每日推荐", artworkUrl = "https://img/5.jpg"),
            ),
        )

        val blocks = state.toCirroDisplayBlocks()

        assertEquals(1, blocks.count { it.code == "HOMEPAGE_BLOCK_TOPLIST" })
        val recommendations = blocks.first { it.code == "NEOMUSIC_RECOMMENDED_PLAYLISTS" }
        assertEquals(listOf(5L), recommendations.playlists.map { it.id })
        assertEquals("每日推荐", recommendations.playlists.single().name)
        assertEquals("https://img/5.jpg", recommendations.playlists.single().cover)
    }

    @Test
    fun memoryPlaylistsMapMonthlyAndAnnualPeriods() {
        val state = HomeState(
            feed = HomeFeed(
                blocks = listOf(
                    playlistBlock(
                        code = "PAGE_RECOMMEND_MONTH_YEAR_PLAYLIST",
                        title = "回忆歌单",
                        resources = listOf(
                            playlistResource(
                                id = 11L,
                                title = "三月歌单",
                                cover = "https://img/m11.jpg",
                                creator = "云村听歌足迹",
                                meta = MemoryPlaylistMeta(year = 2025, month = 3, artistsText = "周杰伦、五月天"),
                            ),
                            playlistResource(
                                id = 12L,
                                title = "2024年度报告歌单",
                                cover = "https://img/m12.jpg",
                                creator = "云村听歌足迹",
                                meta = MemoryPlaylistMeta(year = 2024, isAnnual = true, artistsText = "五月天"),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val memories = state.toCirroMemoryPlaylists()

        assertEquals("回忆歌单", memories.title)
        assertEquals(2, memories.playlists.size)
        val monthly = memories.playlists.first { it.id == 11L }
        assertEquals("三月歌单", monthly.title)
        assertEquals("https://img/m11.jpg", monthly.cover)
        assertEquals("周杰伦、五月天", monthly.subtitle)
        assertEquals(2025, monthly.period?.year)
        assertEquals(3, monthly.period?.month)
        assertEquals("3", monthly.period?.number)
        val annual = memories.playlists.first { it.id == 12L }
        assertEquals("2024年度报告歌单", annual.title)
        assertEquals("五月天", annual.subtitle)
        assertEquals(2024, annual.period?.year)
        assertEquals(null, annual.period?.month)
        assertEquals("'24", annual.period?.number)
    }

    @Test
    fun sessionMappingCoversEveryValidationState() {
        val profile = DomainUserProfile(userId = 7L, nickname = "Neo", avatarUrl = "https://img/me.jpg")

        assertEquals(Session.Unknown, AccountState(validationState = AccountValidationState.VALIDATING).toCirroSession())
        assertEquals(Session.LoggedOut, AccountState(validationState = AccountValidationState.SIGNED_OUT).toCirroSession())
        assertEquals(Session.LoggedOut, AccountState(validationState = AccountValidationState.REQUIRES_LOGIN).toCirroSession())
        assertEquals(Session.Offline, AccountState(validationState = AccountValidationState.UNVERIFIED).toCirroSession())

        val loggedIn = AccountState(
            profile = profile,
            validationState = AccountValidationState.VALID,
        ).toCirroSession()
        assertTrue(loggedIn is Session.LoggedIn)
        assertEquals(7L, (loggedIn as Session.LoggedIn).profile.userId)
        assertEquals("Neo", loggedIn.profile.nickname)
        assertEquals("https://img/me.jpg", loggedIn.profile.avatarUrl)

        val withoutProfile = AccountState(validationState = AccountValidationState.VALID).toCirroSession()
        assertTrue(withoutProfile is Session.LoggedIn)
        assertEquals(0L, (withoutProfile as Session.LoggedIn).profile.userId)
    }
}
