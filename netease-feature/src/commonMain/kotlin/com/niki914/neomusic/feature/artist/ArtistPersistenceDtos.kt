package com.niki914.neomusic.feature.artist

import com.niki914.neomusic.feature.persistence.dto.AlbumDetailDto
import com.niki914.neomusic.feature.persistence.dto.AlbumDto
import com.niki914.neomusic.feature.persistence.dto.ArtistDetailDto
import com.niki914.neomusic.feature.persistence.dto.ArtistRefDto
import kotlinx.serialization.Serializable

@Serializable
internal data class AlbumLibraryAdditionsDto(
    val addedAtMs: Map<String, Long> = emptyMap(),
    val baselineRecorded: Boolean = false,
) {
    fun toDomain(): AlbumLibraryAdditions = AlbumLibraryAdditions(
        addedAtMs = buildMap {
            for ((key, value) in addedAtMs) {
                key.toLongOrNull()?.let { put(it, value) }
            }
        },
        baselineRecorded = baselineRecorded,
    )
}

internal fun AlbumLibraryAdditions.toDto(): AlbumLibraryAdditionsDto = AlbumLibraryAdditionsDto(
    addedAtMs = addedAtMs.entries.associate { (id, ts) -> id.toString() to ts },
    baselineRecorded = baselineRecorded,
)

@Serializable
internal data class ArtistSubscriptionsDto(
    val artists: List<ArtistRefDto>,
    val albums: List<AlbumDto>,
    val refreshedAtMs: Map<String, Long> = emptyMap(),
    val albumAdditions: AlbumLibraryAdditionsDto? = null,
)

@Serializable
internal data class ArtistPageDto(
    val detail: ArtistDetailDto? = null,
    val biography: String? = null,
    val releases: List<AlbumDto>? = null,
    val similar: List<ArtistRefDto>? = null,
    val refreshedAtMs: Map<String, Long> = emptyMap(),
)

@Serializable
internal data class AlbumPageDto(
    val detail: AlbumDetailDto,
    val refreshedAtMs: Long? = null,
)

@Serializable
internal data class PortraitMetadataDto(
    val url: String? = null,
    val checkedAtMs: Long,
) {
    fun toDomain(): PortraitMetadata = PortraitMetadata(
        url = url,
        checkedAtMs = checkedAtMs,
    )
}

internal fun PortraitMetadata.toDto(): PortraitMetadataDto = PortraitMetadataDto(
    url = url,
    checkedAtMs = checkedAtMs,
)
