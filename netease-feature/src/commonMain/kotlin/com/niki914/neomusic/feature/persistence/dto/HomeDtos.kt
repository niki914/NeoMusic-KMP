package com.niki914.neomusic.feature.persistence.dto

import com.niki914.neomusic.domain.model.DailySnapshot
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
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.StyleTag
import kotlinx.serialization.Serializable

internal fun decodeHomeHeroCardKind(raw: String): HomeHeroCardKind =
    HomeHeroCardKind.entries.firstOrNull { it.name == raw } ?: HomeHeroCardKind.PLACEHOLDER

@Serializable
internal data class StyleTagDto(
    val tagId: Long,
    val tagName: String,
    val categoryId: Long,
    val categoryName: String,
) {
    fun toDomain(): StyleTag = StyleTag(
        tagId = tagId,
        tagName = tagName,
        categoryId = categoryId,
        categoryName = categoryName,
    )
}

internal fun StyleTag.toDto(): StyleTagDto = StyleTagDto(
    tagId = tagId,
    tagName = tagName,
    categoryId = categoryId,
    categoryName = categoryName,
)

@Serializable
internal data class StyleCategoryDto(
    val categoryId: Long,
    val categoryName: String,
    val tags: List<StyleTagDto>,
) {
    fun toDomain(): StyleCategory = StyleCategory(
        categoryId = categoryId,
        categoryName = categoryName,
        tags = tags.map { it.toDomain() },
    )
}

internal fun StyleCategory.toDto(): StyleCategoryDto = StyleCategoryDto(
    categoryId = categoryId,
    categoryName = categoryName,
    tags = tags.map { it.toDto() },
)

@Serializable
internal data class DailySnapshotDto(
    val date: String,
    val tracks: List<TrackDto>,
    val id: String = date,
) {
    fun toDomain(): DailySnapshot = DailySnapshot(
        date = date,
        tracks = tracks.map { it.toDomain() },
        id = id,
    )
}

internal fun DailySnapshot.toDto(): DailySnapshotDto = DailySnapshotDto(
    date = date,
    tracks = tracks.map { it.toDto() },
    id = id,
)

@Serializable
internal data class StyleDailySnapshotDto(
    val date: String,
    val activeTags: List<StyleTagDto>,
    val tracks: List<TrackDto>,
    val id: String = date,
) {
    fun toDomain(): StyleDailySnapshot = StyleDailySnapshot(
        date = date,
        activeTags = activeTags.map { it.toDomain() },
        tracks = tracks.map { it.toDomain() },
        id = id,
    )
}

internal fun StyleDailySnapshot.toDto(): StyleDailySnapshotDto = StyleDailySnapshotDto(
    date = date,
    activeTags = activeTags.map { it.toDto() },
    tracks = tracks.map { it.toDto() },
    id = id,
)

@Serializable
internal data class MemoryPlaylistMetaDto(
    val year: Int? = null,
    val month: Int? = null,
    val isAnnual: Boolean = false,
    val eyebrow: String? = null,
    val artistsText: String? = null,
    val rawTitle: String? = null,
) {
    fun toDomain(): MemoryPlaylistMeta = MemoryPlaylistMeta(
        year = year,
        month = month,
        isAnnual = isAnnual,
        eyebrow = eyebrow,
        artistsText = artistsText,
        rawTitle = rawTitle,
    )
}

internal fun MemoryPlaylistMeta.toDto(): MemoryPlaylistMetaDto = MemoryPlaylistMetaDto(
    year = year,
    month = month,
    isAnnual = isAnnual,
    eyebrow = eyebrow,
    artistsText = artistsText,
    rawTitle = rawTitle,
)

@Serializable
internal data class HomeArtistBadgeDto(
    val id: Long,
    val name: String,
    val artworkUrl: String? = null,
) {
    fun toDomain(): HomeArtistBadge = HomeArtistBadge(
        id = id,
        name = name,
        artworkUrl = artworkUrl,
    )
}

internal fun HomeArtistBadge.toDto(): HomeArtistBadgeDto = HomeArtistBadgeDto(
    id = id,
    name = name,
    artworkUrl = artworkUrl,
)

@Serializable
internal data class HomeHeroCardDto(
    val id: String,
    val kind: String,
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val resourceId: String,
    val artworkUrl: String? = null,
    val artists: List<HomeArtistBadgeDto>? = null,
    val seedTrackId: Long? = null,
    val seedTrack: TrackDto? = null,
) {
    fun toDomain(): HomeHeroCard = HomeHeroCard(
        id = id,
        kind = decodeHomeHeroCardKind(kind),
        eyebrow = eyebrow,
        title = title,
        subtitle = subtitle,
        resourceId = resourceId,
        artworkUrl = artworkUrl,
        artists = artists?.map { it.toDomain() },
        seedTrackId = seedTrackId,
        seedTrack = seedTrack?.toDomain(),
    )
}

internal fun HomeHeroCard.toDto(): HomeHeroCardDto = HomeHeroCardDto(
    id = id,
    kind = kind.name,
    eyebrow = eyebrow,
    title = title,
    subtitle = subtitle,
    resourceId = resourceId,
    artworkUrl = artworkUrl,
    artists = artists?.map { it.toDto() },
    seedTrackId = seedTrackId,
    seedTrack = seedTrack?.toDto(),
)

@Serializable
internal data class HomeTextTitleDto(
    val title: String? = null,
) {
    fun toDomain(): HomeTextTitle = HomeTextTitle(title = title)
}

internal fun HomeTextTitle.toDto(): HomeTextTitleDto = HomeTextTitleDto(title = title)

@Serializable
internal data class HomeImageDto(
    val imageUrl: String? = null,
) {
    fun toDomain(): HomeImage = HomeImage(imageUrl = imageUrl)
}

internal fun HomeImage.toDto(): HomeImageDto = HomeImageDto(imageUrl = imageUrl)

@Serializable
internal data class HomeElementDto(
    val mainTitle: HomeTextTitleDto? = null,
    val subTitle: HomeTextTitleDto? = null,
    val image: HomeImageDto? = null,
) {
    fun toDomain(): HomeElement = HomeElement(
        mainTitle = mainTitle?.toDomain(),
        subTitle = subTitle?.toDomain(),
        image = image?.toDomain(),
    )
}

internal fun HomeElement.toDto(): HomeElementDto = HomeElementDto(
    mainTitle = mainTitle?.toDto(),
    subTitle = subTitle?.toDto(),
    image = image?.toDto(),
)

@Serializable
internal data class HomeResourceDto(
    val resourceType: String? = null,
    val resourceId: String? = null,
    val uiElement: HomeElementDto? = null,
    val track: TrackDto? = null,
    val memoryMeta: MemoryPlaylistMetaDto? = null,
    val seedTrackIds: List<Long>? = null,
) {
    fun toDomain(): HomeResource = HomeResource(
        resourceType = resourceType,
        resourceId = resourceId,
        uiElement = uiElement?.toDomain(),
        track = track?.toDomain(),
        memoryMeta = memoryMeta?.toDomain(),
        seedTrackIds = seedTrackIds,
    )
}

internal fun HomeResource.toDto(): HomeResourceDto = HomeResourceDto(
    resourceType = resourceType,
    resourceId = resourceId,
    uiElement = uiElement?.toDto(),
    track = track?.toDto(),
    memoryMeta = memoryMeta?.toDto(),
    seedTrackIds = seedTrackIds,
)

@Serializable
internal data class HomeCreativeDto(
    val creativeId: String? = null,
    val creativeType: String? = null,
    val uiElement: HomeElementDto? = null,
    val resources: List<HomeResourceDto>? = null,
) {
    fun toDomain(): HomeCreative = HomeCreative(
        creativeId = creativeId,
        creativeType = creativeType,
        uiElement = uiElement?.toDomain(),
        resources = resources?.map { it.toDomain() },
    )
}

internal fun HomeCreative.toDto(): HomeCreativeDto = HomeCreativeDto(
    creativeId = creativeId,
    creativeType = creativeType,
    uiElement = uiElement?.toDto(),
    resources = resources?.map { it.toDto() },
)

@Serializable
internal data class HomeBlockDto(
    val blockCode: String,
    val uiElement: HomeElementDto? = null,
    val creatives: List<HomeCreativeDto>? = null,
) {
    fun toDomain(): HomeBlock = HomeBlock(
        blockCode = blockCode,
        uiElement = uiElement?.toDomain(),
        creatives = creatives?.map { it.toDomain() },
    )
}

internal fun HomeBlock.toDto(): HomeBlockDto = HomeBlockDto(
    blockCode = blockCode,
    uiElement = uiElement?.toDto(),
    creatives = creatives?.map { it.toDto() },
)

@Serializable
internal data class HomeFeedDto(
    val blocks: List<HomeBlockDto>,
    val hasMore: Boolean? = null,
    val cursor: String? = null,
    val heroCards: List<HomeHeroCardDto>? = null,
) {
    fun toDomain(): HomeFeed = HomeFeed(
        blocks = blocks.map { it.toDomain() },
        hasMore = hasMore,
        cursor = cursor,
        heroCards = heroCards?.map { it.toDomain() },
    )
}

internal fun HomeFeed.toDto(): HomeFeedDto = HomeFeedDto(
    blocks = blocks.map { it.toDto() },
    hasMore = hasMore,
    cursor = cursor,
    heroCards = heroCards?.map { it.toDto() },
)
