package com.niki914.neomusic.feature.home

import com.niki914.neomusic.domain.model.DailySnapshot
import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.Playlist
import com.niki914.neomusic.domain.model.PlaylistDetail
import com.niki914.neomusic.domain.model.SavedSession
import com.niki914.neomusic.domain.model.StyleCategory
import com.niki914.neomusic.domain.model.StyleDailySnapshot
import com.niki914.neomusic.domain.model.StyleTag
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.persistence.dto.TrackDto
import com.niki914.neomusic.feature.persistence.dto.toDto
import kotlinx.serialization.Serializable

enum class HomeRetrySource {
    FEED,
    RECOMMENDATIONS,
    CHARTS,
    FOLLOWED_RELEASES,
    NEW_SONGS,
}

sealed interface HomeQuickActionState {
    data object Loading : HomeQuickActionState
    data class Failed(val message: String) : HomeQuickActionState
}

data class HeroReleaseCandidate(
    val resource: HomeResource,
    val isFollowedArtist: Boolean,
)

data class HomeState(
    val userId: Long? = null,
    val restored: Boolean = false,
    val sessionRevision: Long = 0L,
    val recommendations: List<Playlist> = emptyList(),
    val recommendationsError: String? = null,
    val feed: HomeFeed? = null,
    val feedError: String? = null,
    val charts: HomeBlock? = null,
    val chartsError: String? = null,
    val followedReleases: HomeBlock? = null,
    val followedReleasesError: String? = null,
    val newSongs: HomeBlock? = null,
    val newSongsError: String? = null,
    val refreshingSources: Set<HomeRetrySource> = emptySet(),
    val daily: DailySnapshot? = null,
    val dailyError: String? = null,
    val styleDaily: StyleDailySnapshot? = null,
    val styleDailyError: String? = null,
    val styleCategories: List<StyleCategory> = emptyList(),
    val isSwitchingStyleTag: Boolean = false,
    val quickActionStates: Map<HomeQuickAction, HomeQuickActionState> = emptyMap(),
    val similarArtistStates: Map<String, HomeQuickActionState> = emptyMap(),
    val likedPlaylistId: Long? = null,
    val detailsRevision: Long = 0L,
    val cachedDetails: Map<Long, PlaylistDetail> = emptyMap(),
    val trackCatalogRevision: Long = 0L,
)

sealed interface HomeIntent {
    data class Activate(val session: SavedSession?, val refresh: Boolean = true) : HomeIntent
    data class Refresh(val force: Boolean = true) : HomeIntent
    data class Retry(val source: HomeRetrySource) : HomeIntent
    data object EnsureStyleCategoriesLoaded : HomeIntent
    data class SelectStyleDailyTag(val tag: StyleTag) : HomeIntent
    data class ConsumeRoamingBatch(val id: String) : HomeIntent
    data class PerformQuickAction(
        val action: HomeQuickAction,
        val currentTrackId: Long? = null,
        val prependSeedIfNotPlaying: Boolean = false,
    ) : HomeIntent
}

sealed interface HomeEffect {
    data object Changed : HomeEffect
    data class DetailChanged(val playlistId: Long) : HomeEffect
    data class ArtworkChanged(val urls: Set<String>) : HomeEffect
    data class ActionFailed(val action: HomeQuickAction, val message: String) : HomeEffect
}

data class RoamingCache(
    val id: String,
    val tracks: List<Track>,
    val updatedAtMs: Long,
    val consumed: Boolean = false,
)

@Serializable
internal data class RoamingCacheDto(
    val id: String,
    val tracks: List<TrackDto>,
    val updatedAtMs: Long,
    val consumed: Boolean = false,
) {
    fun toDomain(): RoamingCache = RoamingCache(
        id = id,
        tracks = tracks.map { it.toDomain() },
        updatedAtMs = updatedAtMs,
        consumed = consumed,
    )
}

internal fun RoamingCache.toDto(): RoamingCacheDto = RoamingCacheDto(
    id = id,
    tracks = tracks.map { it.toDto() },
    updatedAtMs = updatedAtMs,
    consumed = consumed,
)
