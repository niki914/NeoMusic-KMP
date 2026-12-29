package com.niki914.neomusic.domain.model

enum class PlaybackReportEndReason { PLAY_END, UI, INTERRUPT }
enum class PlaybackReportSource { LIST, ALBUM }

data class PendingPlaybackReport(
    val id: String,
    val ownerId: Long,
    val trackId: Long,
    val sourceId: Long? = null,
    val sourceType: PlaybackReportSource,
    val seconds: Int,
    val endReason: PlaybackReportEndReason,
    val downloaded: Boolean,
    val wifi: Boolean,
    val recordedAtMs: Long,
)
