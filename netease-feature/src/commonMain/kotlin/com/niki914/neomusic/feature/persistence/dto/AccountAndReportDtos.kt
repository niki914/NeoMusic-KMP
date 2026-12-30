package com.niki914.neomusic.feature.persistence.dto

import com.niki914.neomusic.domain.model.PendingPlaybackReport
import com.niki914.neomusic.domain.model.PlaybackReportEndReason
import com.niki914.neomusic.domain.model.PlaybackReportSource
import com.niki914.neomusic.domain.model.UserProfile
import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable

internal fun decodePlaybackReportSource(raw: String): PlaybackReportSource =
    PlaybackReportSource.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: PlaybackReportSource.LIST

internal fun decodePlaybackReportEndReason(raw: String): PlaybackReportEndReason =
    PlaybackReportEndReason.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: PlaybackReportEndReason.INTERRUPT

@Serializable
internal data class UserProfileDto(
    val userId: Long,
    val nickname: String,
    val avatarUrl: String? = null,
) {
    fun toDomain(): UserProfile = UserProfile(
        userId = userId,
        nickname = nickname,
        avatarUrl = avatarUrl,
    )
}

internal fun UserProfile.toDto(): UserProfileDto = UserProfileDto(
    userId = userId,
    nickname = nickname,
    avatarUrl = avatarUrl,
)

@Serializable
internal data class PendingPlaybackReportDto(
    val id: String,
    val ownerId: Long,
    val trackId: Long,
    val sourceId: Long? = null,
    val sourceType: String,
    val seconds: Int,
    val endReason: String,
    val downloaded: Boolean,
    val wifi: Boolean,
    val recordedAtMs: Long,
) {
    fun toDomain(): PendingPlaybackReport = PendingPlaybackReport(
        id = id,
        ownerId = ownerId,
        trackId = trackId,
        sourceId = sourceId,
        sourceType = decodePlaybackReportSource(sourceType),
        seconds = seconds,
        endReason = decodePlaybackReportEndReason(endReason),
        downloaded = downloaded,
        wifi = wifi,
        recordedAtMs = recordedAtMs,
    )
}

internal fun PendingPlaybackReport.toDto(): PendingPlaybackReportDto = PendingPlaybackReportDto(
    id = id,
    ownerId = ownerId,
    trackId = trackId,
    sourceId = sourceId,
    sourceType = sourceType.name,
    seconds = seconds,
    endReason = endReason.name,
    downloaded = downloaded,
    wifi = wifi,
    recordedAtMs = recordedAtMs,
)

@Serializable
internal data class PlaybackReportEnvelopeDto(
    val pending: List<PendingPlaybackReportDto> = emptyList(),
    val draft: PendingPlaybackReportDto? = null,
)

@Serializable
internal data class AvatarSnapshotDto(
    val userId: Long,
    val avatarUrl: String? = null,
    val imageBase64: String,
) {
    fun decodeImageBytes(): ByteArray = Base64.decode(imageBase64)

    fun decodeImageBytesOrNull(): ByteArray? = try {
        Base64.decode(imageBase64)
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        fun fromImageBytes(
            userId: Long,
            avatarUrl: String?,
            imageBytes: ByteArray,
        ): AvatarSnapshotDto = AvatarSnapshotDto(
            userId = userId,
            avatarUrl = avatarUrl,
            imageBase64 = Base64.encode(imageBytes),
        )
    }
}
