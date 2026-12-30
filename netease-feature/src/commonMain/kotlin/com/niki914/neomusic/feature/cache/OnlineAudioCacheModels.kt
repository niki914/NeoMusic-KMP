package com.niki914.neomusic.feature.cache

enum class OnlineAudioCacheLimit(
    val limitMb: Int,
    val byteLimit: Long,
    val title: String,
) {
    DISABLED(0, 0L, "关闭缓存"),
    MB256(256, 256_000_000L, "256 MB"),
    MB512(512, 512_000_000L, "512 MB"),
    GB1(1024, 1_000_000_000L, "1 GB"),
    GB2(2048, 2_000_000_000L, "2 GB");

    val isEnabled: Boolean
        get() = byteLimit > 0L

    companion object {
        fun fromLimitMb(mb: Int): OnlineAudioCacheLimit =
            entries.firstOrNull { it.limitMb == mb } ?: MB512
    }
}

data class OnlineAudioCacheState(
    val limit: OnlineAudioCacheLimit = OnlineAudioCacheLimit.MB512,
    val allowsCellular: Boolean = false,
    val cachedBytes: Long = 0L,
    val isClearing: Boolean = false,
    val currentOwnerId: Long? = null,
)

sealed interface OnlineAudioCacheIntent {
    data object LoadPreferences : OnlineAudioCacheIntent
    data class SetLimit(val limit: OnlineAudioCacheLimit) : OnlineAudioCacheIntent
    data class SetAllowsCellular(val allowsCellular: Boolean) : OnlineAudioCacheIntent
    data class OpenOwner(val ownerId: Long) : OnlineAudioCacheIntent
    data object Revoke : OnlineAudioCacheIntent
    data class RemoveOwner(val ownerId: Long) : OnlineAudioCacheIntent
    data object RefreshUsage : OnlineAudioCacheIntent
    data object ClearCache : OnlineAudioCacheIntent
}

sealed interface OnlineAudioCacheEffect {
    data class FilesInvalidated(val paths: List<String>) : OnlineAudioCacheEffect
}

data class OnlineStreamCachePlan(
    val enabled: Boolean,
    val partialRelativePath: String? = null,
    val prefetchFullTrack: Boolean = false,
    val expectedByteCount: Long? = null,
    val onComplete: (suspend (partialRelativePath: String, reportedByteCount: Long?) -> String?)? = null,
)
