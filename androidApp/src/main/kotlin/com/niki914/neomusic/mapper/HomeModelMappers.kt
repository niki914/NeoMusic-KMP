package com.niki914.neomusic.mapper

import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.HomeBlock as UiHomeBlock
import com.niki914.neomusic.data.model.MemoryPeriod
import com.niki914.neomusic.data.model.MemoryPlaylist as UiMemoryPlaylist
import com.niki914.neomusic.data.model.MemoryPlaylists
import com.niki914.neomusic.data.model.Playlist as UiPlaylist
import com.niki914.neomusic.domain.model.HomeBlock as DomainHomeBlock
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.Playlist as DomainPlaylist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.feature.home.HomeMemoryPlaylist
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.feature.home.displayFeedBlocks
import com.niki914.neomusic.feature.home.memoryArtistNames
import com.niki914.neomusic.feature.home.memoryPlaylistIds
import com.niki914.neomusic.feature.home.memoryResource
import com.niki914.neomusic.feature.home.officialChartIdSet

fun DomainPlaylist.toCirroPlaylist(): UiPlaylist = UiPlaylist(
    id = id,
    name = title,
    cover = artworkUrl.orEmpty(),
    playCount = 0L,
    trackCount = trackCount,
    creator = creator,
    isChart = isOfficialChart,
)

fun DomainHomeBlock.toCirroHomeBlock(
    officialChartIds: Set<Long>,
    cachedDetails: Map<Long, PlaylistDetail>,
): UiHomeBlock {
    val creatives = creatives.orEmpty()
    val songCreatives = creatives.map { creative ->
        creative.resources.orEmpty().mapNotNull { resource ->
            if (resource.resourceType?.lowercase() == "song" && resource.isDisplayable) {
                resource.track?.takeIf { it.title.isNotBlank() }?.toCirroSong()
            } else {
                null
            }
        }
    }
    val seenSongIds = mutableSetOf<Long>()
    val columns = if (songCreatives.any { it.size > 1 }) {
        songCreatives.flatMap { it.chunked(3) }
    } else {
        songCreatives.flatten().chunked(3)
    }.map { column -> column.filter { seenSongIds.add(it.id) } }.filter { it.isNotEmpty() }

    val playlists = mutableListOf<UiPlaylist>()
    val collections = mutableListOf<CollectionInfo>()
    val seenPlaylists = mutableSetOf<Long>()
    val seenCollections = mutableSetOf<Pair<CollectionKind, Long>>()
    for (resource in resources) {
        if (!resource.isDisplayable) continue
        val id = resource.numericId?.takeIf { it > 0L } ?: continue
        when (resource.resourceType?.lowercase().orEmpty()) {
            "list", "playlist" -> {
                if (!seenPlaylists.add(id)) continue
                val detail = cachedDetails[id]
                val isChart = id in officialChartIds || detail?.playlist?.isOfficialChart == true
                val cover = if (isChart) {
                    detail?.displayArtworkUrl(isChart = true) ?: resource.artworkUrl.orEmpty()
                } else {
                    resource.artworkUrl.orEmpty()
                }
                playlists.add(
                    UiPlaylist(
                        id = id,
                        name = resource.title,
                        cover = cover,
                        trackCount = detail?.playlist?.trackCount ?: 0,
                        creator = resource.uiElement?.subTitle?.title.orEmpty(),
                        isChart = isChart,
                    ),
                )
            }
            "album", "artist" -> {
                val kind = if (resource.resourceType?.lowercase() == "album") {
                    CollectionKind.ALBUM
                } else {
                    CollectionKind.ARTIST
                }
                if (!seenCollections.add(kind to id)) continue
                collections.add(
                    CollectionInfo(
                        kind = kind,
                        id = id,
                        title = resource.title,
                        author = resource.uiElement?.subTitle?.title.orEmpty(),
                        cover = resource.artworkUrl.orEmpty(),
                    ),
                )
            }
        }
    }

    return UiHomeBlock(
        code = blockCode,
        title = title,
        playlists = playlists,
        collections = collections,
        columns = columns,
    )
}

fun HomeState.toCirroDisplayBlocks(): List<UiHomeBlock> {
    val officialChartIds = officialChartIdSet
    val result = mutableListOf<UiHomeBlock>()
    val seenIdentities = mutableSetOf<String>()

    fun add(block: DomainHomeBlock) {
        for (expanded in block.expandedMusicBlocks) {
            if (!seenIdentities.add(expanded.contentIdentity)) continue
            val mapped = expanded.toCirroHomeBlock(officialChartIds, cachedDetails)
            if (mapped.playlists.isEmpty() && mapped.collections.isEmpty() && mapped.columns.isEmpty()) {
                continue
            }
            result.add(mapped)
        }
    }

    displayFeedBlocks.forEach(::add)
    listOfNotNull(charts, newSongs).forEach(::add)

    if (recommendations.isNotEmpty()) {
        val shownIds = result.flatMap { block -> block.playlists.map { it.id } }.toSet()
        val playlists = recommendations
            .filter { it.id > 0L && it.id !in shownIds }
            .distinctBy { it.id }
            .map { it.toCirroPlaylist() }
        if (playlists.isNotEmpty()) {
            result.add(
                UiHomeBlock(
                    code = "NEOMUSIC_RECOMMENDED_PLAYLISTS",
                    title = "推荐歌单",
                    playlists = playlists,
                ),
            )
        }
    }

    return result
}

fun HomeState.toCirroMemoryPlaylists(): MemoryPlaylists {
    val playlists = memoryPlaylistIds.mapNotNull { id ->
        val resource: HomeResource = memoryResource(id) ?: return@mapNotNull null
        val descriptor = HomeMemoryPlaylist.parseDescriptor(
            rawTitle = resource.title,
            creator = resource.uiElement?.subTitle?.title.orEmpty(),
            blockCode = HomeMemoryPlaylist.BLOCK_CODE,
            meta = resource.memoryMeta,
            artistsFallback = memoryArtistNames(id),
        )
        val period = when (val parsed = descriptor?.period) {
            is HomeMemoryPlaylist.Period.Monthly -> MemoryPeriod(
                year = parsed.year ?: 0,
                month = parsed.month,
            )
            is HomeMemoryPlaylist.Period.Annual -> MemoryPeriod(year = parsed.year)
            else -> null
        }
        UiMemoryPlaylist(
            id = id,
            title = descriptor?.title ?: resource.title,
            cover = resource.artworkUrl.orEmpty(),
            coverText = descriptor?.eyebrow.orEmpty(),
            subtitle = descriptor?.artistsText?.takeIf { it.isNotEmpty() }
                ?: memoryArtistNames(id).joinToString("、"),
            period = period,
        )
    }
    return MemoryPlaylists(playlists = playlists)
}
