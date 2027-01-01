package com.niki914.neomusic.data.model

data class PlaybackHistoryEntry(
    val id: Long,
    val entry: QueueEntry,
    val startedAtMillis: Long,
)
