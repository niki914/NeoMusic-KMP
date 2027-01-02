package com.niki914.neomusic.home

import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.playback.NowPlaying
import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.HomeHeroCard
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeQuickAction
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.feature.home.HeroReleaseCandidate
import com.niki914.neomusic.feature.home.HomePlaylistTitle
import com.niki914.neomusic.feature.home.HomeSelectors
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.feature.home.fallbackFeedSong
import com.niki914.neomusic.feature.home.heroFeaturedPlaylists
import com.niki914.neomusic.feature.home.heroReleaseCandidates
import com.niki914.neomusic.feature.home.hotChart
import com.niki914.neomusic.feature.home.hotChartArtistNames
import com.niki914.neomusic.feature.home.resolvedPlaylistArtworkUrl
import com.niki914.neomusic.home.hero.RadarPlaylistTheme

data class HomeCard(
    val key: String,
    val visual: HeroVisual,
    val action: HomeCardAction,
    val failed: Boolean = false,
) {
    val covers: List<String> get() = visual.covers
}

sealed interface HeroVisual {
    val covers: List<String>

    data class Ribbon(
        val action: HomeQuickAction,
        val artworkUrl: String?,
        val artistNames: List<String>,
        val prefix: String = "",
    ) : HeroVisual {
        override val covers: List<String> get() = listOfNotNull(artworkUrl?.takeIf { it.isNotEmpty() })
    }

    data object HeartMode : HeroVisual {
        override val covers: List<String> get() = emptyList()
    }

    data object PrivateRoaming : HeroVisual {
        override val covers: List<String> get() = emptyList()
    }

    data class Radar(
        val theme: RadarPlaylistTheme,
        val artistNames: List<String>,
        val title: String? = null,
    ) : HeroVisual {
        val resolvedTitle: String get() = title?.takeIf { it.isNotBlank() } ?: theme.defaultHeroTitle
        override val covers: List<String> get() = emptyList()
    }

    data class SimilarArtists(
        val portraits: List<String>,
        val title: String = "",
        val primaryName: String = "",
    ) : HeroVisual {
        val resolvedTitle: String
            get() = title.takeIf { it.isNotBlank() }
                ?: primaryName.takeIf { it.isNotBlank() }?.let { "$it 与类似艺人" }
                ?: ""
        override val covers: List<String> get() = portraits
    }

    data class FeaturedCover(
        override val covers: List<String>,
        val eyebrow: String,
        val title: String,
        val subtitle: String,
        val creditArtistNames: List<String> = emptyList(),
        val creditMaxLines: Int = 3,
    ) : HeroVisual
}

sealed interface HomeCardImage {
    val covers: List<String>

    data class Crop(override val covers: List<String>) : HomeCardImage, MemoryCardImage

    data class SquareBlur(override val covers: List<String>) : HomeCardImage, MemoryCardImage
}

sealed interface HomePageDestination

sealed interface HomeCardAction {
    data class Collection(val kind: CollectionKind, val id: Long, val title: String) : HomeCardAction, HomePageDestination

    data class DisplayPage(val key: String, val title: String) : HomeCardAction, HomePageDestination

    data class QuickAction(val actionKey: String, val title: String) : HomeCardAction
}

internal fun formatArtistCredits(
    names: List<String>,
    prefix: String = "",
    fits: (String) -> Boolean = { true },
): String {
    val cleaned = names.map { it.trim() }.filter { it.isNotEmpty() }
    if (cleaned.isEmpty()) return ""
    val full = cleaned.joinToString("、")
    if (cleaned.size == 1 || fits(prefix + full)) return full
    for (count in cleaned.size - 1 downTo 1) {
        val candidate = cleaned.take(count).joinToString("、") + "以及其它"
        if (fits(prefix + candidate)) return candidate
    }
    return cleaned.first() + "以及其它"
}



internal fun HomeState.fallbackHeroCards(currentSong: NowPlaying? = null): List<HomeCard> {
    val cards = mutableListOf<HomeCard>()
    val dailyTracks = daily?.tracks.orEmpty()
    cards += HomeCard(
        key = "hero-fallback:daily",
        visual = HeroVisual.Ribbon(
            action = HomeQuickAction.DAILY_SONGS,
            artworkUrl = dailyTracks.firstOrNull { !it.artworkUrl.isNullOrEmpty() }?.artworkUrl,
            artistNames = HomeSelectors.uniqueArtistNames(dailyTracks),
        ),
        action = HomeCardAction.QuickAction(HeroQuickPrefix + HomeQuickAction.DAILY_SONGS.name, "每日推荐"),
    )
    val usedPlaylistIds = mutableSetOf<Long>()
    fun addPlaylistHero(resource: HomeResource): Boolean {
        val card = playlistFallbackCard(resource, usedPlaylistIds) ?: return false
        usedPlaylistIds += (card.action as HomeCardAction.Collection).id
        cards += card
        return true
    }
    fun addRelease(candidate: HeroReleaseCandidate): Boolean {
        val card = releaseFallbackCard(candidate) ?: return false
        cards += card
        return true
    }
    val releases = heroReleaseCandidates
    val featured = heroFeaturedPlaylists
    if (releases.getOrNull(0)?.let(::addRelease) != true) {
        featured.firstOrNull()?.let(::addPlaylistHero)
    }
    cards += HomeCard(
        key = "hero-fallback:heart-mode",
        visual = HeroVisual.HeartMode,
        action = HomeCardAction.QuickAction(HeroQuickPrefix + HomeQuickAction.HEART_MODE.name, "心动模式"),
    )
    val seedSong = currentSong?.takeIf { it.id > 0L && it.title.isNotBlank() }?.let { playing ->
        Triple(playing.id, playing.title.trim(), playing.artist.trim() to playing.cover?.takeIf { it.isNotEmpty() })
    } ?: fallbackFeedSong?.takeIf { it.title.isNotBlank() }?.let { feedSong ->
        Triple(feedSong.id, feedSong.title.trim(), feedSong.artist.trim() to feedSong.artworkUrl?.takeIf { it.isNotEmpty() })
    }
    seedSong?.let { (seedId, seedTitle, artistAndCover) ->
        val (artist, coverUrl) = artistAndCover
        cards += HomeCard(
            key = "hero-fallback:similar:$seedId",
            visual = HeroVisual.FeaturedCover(
                covers = listOfNotNull(coverUrl),
                eyebrow = "从「$seedTitle」听起",
                title = "相似歌曲推荐",
                subtitle = if (artist.isEmpty()) "为你连续播放相似曲风" else "$artist 与相似曲风",
            ),
            action = HomeCardAction.QuickAction(SimilarSongStationPrefix + "similar:$seedId:$seedId", "相似歌曲推荐"),
        )
    }
    cards += HomeCard(
        key = "hero-fallback:private-roaming",
        visual = HeroVisual.PrivateRoaming,
        action = HomeCardAction.QuickAction(HeroQuickPrefix + HomeQuickAction.PRIVATE_ROAMING.name, "漫游"),
    )
    if (releases.getOrNull(1)?.let(::addRelease) != true) {
        featured.firstOrNull { it.numericId !in usedPlaylistIds }?.let(::addPlaylistHero)
    }
    hotChart?.let { chart ->
        val hotId = chart.numericId?.takeIf { it > 0L } ?: return@let
        val hotArtists = hotChartArtistNames
        cards += HomeCard(
            key = "hero-fallback:hot-chart",
            visual = HeroVisual.FeaturedCover(
                covers = listOfNotNull(resolvedPlaylistArtworkUrl(hotId)?.takeIf { it.isNotEmpty() }),
                eyebrow = "榜单精选",
                title = "热歌",
                subtitle = formatArtistCredits(hotArtists),
                creditArtistNames = hotArtists,
                creditMaxLines = 2,
            ),
            action = HomeCardAction.Collection(CollectionKind.PLAYLIST, hotId, "热歌"),
        )
    }
    return cards
}

private fun HomeState.releaseFallbackCard(candidate: HeroReleaseCandidate): HomeCard? {
    val resource = candidate.resource
    val id = resource.numericId?.takeIf { it > 0L } ?: return null
    if (resource.title.isBlank()) return null
    return HomeCard(
        key = "hero-fallback:album:$id",
        visual = HeroVisual.FeaturedCover(
            covers = listOfNotNull(resource.artworkUrl?.takeIf { it.isNotEmpty() }),
            eyebrow = if (candidate.isFollowedArtist) "最新发行" else "新碟上架",
            title = resource.title,
            subtitle = resource.uiElement?.subTitle?.title?.trim().orEmpty(),
        ),
        action = HomeCardAction.Collection(CollectionKind.ALBUM, id, resource.title),
    )
}

private fun HomeState.playlistFallbackCard(resource: HomeResource, usedPlaylistIds: Set<Long>): HomeCard? {
    val id = resource.numericId?.takeIf { it > 0L } ?: return null
    if (resource.title.isBlank() || id in usedPlaylistIds) return null
    val category = HomeSelectors.computePlaylistCategories(this)[id]
    val detail = cachedDetails[id]
    val creator = detail?.playlist?.creator?.trim()
        ?: resource.uiElement?.subTitle?.title?.trim().orEmpty()
    val cleanTitle = HomePlaylistTitle.display(resource.title, creator, category).trim()
        .ifEmpty { resource.title }
    val theme = RadarPlaylistTheme.match(resource.title, creator, category)
    if (theme != null) {
        return HomeCard(
            key = "hero-fallback:playlist:$id",
            visual = HeroVisual.Radar(
                theme = theme,
                artistNames = HomeSelectors.uniqueArtistNames(detail?.tracks.orEmpty()),
                title = cleanTitle.ifEmpty { theme.defaultHeroTitle },
            ),
            action = HomeCardAction.Collection(CollectionKind.PLAYLIST, id, cleanTitle),
        )
    }
    return HomeCard(
        key = "hero-fallback:playlist:$id",
        visual = HeroVisual.FeaturedCover(
            covers = listOfNotNull(
                resolvedPlaylistArtworkUrl(id, detail, resource.artworkUrl)?.takeIf { it.isNotEmpty() }
            ),
            eyebrow = "精选歌单",
            title = cleanTitle,
            subtitle = creator.takeIf { it.isNotBlank() && it != "NeoMusic 官方歌单" } ?: "为你精选的歌单",
        ),
        action = HomeCardAction.Collection(CollectionKind.PLAYLIST, id, cleanTitle),
    )
}

internal const val HeroQuickPrefix = "quick:"
internal const val SimilarArtistStationPrefix = "similarArtist:"
internal const val SimilarSongStationPrefix = "similarSong:"

internal fun HomeState.toUiHomeCard(card: HomeHeroCard): HomeCard? {
        return when (card.kind) {
            HomeHeroCardKind.PLACEHOLDER -> null
            HomeHeroCardKind.DAILY_SONGS -> {
                val tracks = daily?.tracks.orEmpty()
                HomeCard(
                    key = "hero:${card.id}",
                    visual = HeroVisual.Ribbon(
                        action = HomeQuickAction.DAILY_SONGS,
                        artworkUrl = tracks.firstOrNull { !it.artworkUrl.isNullOrEmpty() }?.artworkUrl
                            ?: card.artworkUrl,
                        artistNames = HomeSelectors.uniqueArtistNames(tracks),
                    ),
                    action = HomeCardAction.QuickAction(
                        HeroQuickPrefix + HomeQuickAction.DAILY_SONGS.name,
                        "每日推荐",
                    ),
                )
            }
            HomeHeroCardKind.STYLE_DAILY_SONGS -> {
                val tracks = styleDaily?.tracks.orEmpty()
                val tag = styleDaily?.activeTagLabel?.trim().orEmpty().ifEmpty {
                    card.title.trim().takeIf { it.isNotEmpty() && it != "风格推荐" && it != "每日推荐" }.orEmpty()
                }
                val artists = HomeSelectors.uniqueArtistNames(tracks)
                val visual = if (tag.isNotBlank() && artists.isEmpty()) {
                    HeroVisual.Ribbon(
                        action = HomeQuickAction.STYLE_DAILY_SONGS,
                        artworkUrl = tracks.firstOrNull { !it.artworkUrl.isNullOrEmpty() }?.artworkUrl
                            ?: card.artworkUrl,
                        artistNames = listOf("当前曲风 · $tag"),
                    )
                } else {
                    HeroVisual.Ribbon(
                        action = HomeQuickAction.STYLE_DAILY_SONGS,
                        artworkUrl = tracks.firstOrNull { !it.artworkUrl.isNullOrEmpty() }?.artworkUrl
                            ?: card.artworkUrl,
                        artistNames = artists,
                        prefix = if (tag.isBlank()) "" else "$tag · ",
                    )
                }
                HomeCard(
                    key = "hero:${card.id}",
                    visual = visual,
                    action = HomeCardAction.QuickAction(
                        HeroQuickPrefix + HomeQuickAction.STYLE_DAILY_SONGS.name,
                        "风格推荐",
                    ),
                )
            }
            HomeHeroCardKind.HEART_MODE -> HomeCard(
                key = "hero:${card.id}",
                visual = HeroVisual.HeartMode,
                action = HomeCardAction.QuickAction(
                    HeroQuickPrefix + HomeQuickAction.HEART_MODE.name,
                    "心动模式",
                ),
            )
            HomeHeroCardKind.PRIVATE_ROAMING -> HomeCard(
                key = "hero:${card.id}",
                visual = HeroVisual.PrivateRoaming,
                action = HomeCardAction.QuickAction(
                    HeroQuickPrefix + HomeQuickAction.PRIVATE_ROAMING.name,
                    "漫游",
                ),
            )
            HomeHeroCardKind.PLAYLIST -> {
                val id = card.resourceId.toLongOrNull()?.takeIf { it > 0L } ?: return null
                val category = HomeSelectors.computePlaylistCategories(this)[id]
                val detail = cachedDetails[id]
                val theme = RadarPlaylistTheme.heroTheme(
                    playlistId = id,
                    cardTitle = card.title,
                    cardEyebrow = card.eyebrow,
                    detailTitle = detail?.playlist?.title,
                    detailCreator = detail?.playlist?.creator,
                    category = category,
                )
                if (theme != null) {
                    val resolvedTitle = detail?.playlist?.title?.let { detailTitle ->
                        HomePlaylistTitle.display(
                            detailTitle,
                            detail.playlist.creator.takeIf { it.isNotBlank() } ?: "云音乐私人雷达",
                            category ?: HomeCategory.RADAR_PLAYLISTS,
                        ).trim().ifEmpty { theme.defaultHeroTitle }
                    } ?: theme.defaultHeroTitle
                    HomeCard(
                        key = "hero:${card.id}",
                        visual = HeroVisual.Radar(
                            theme = theme,
                            artistNames = HomeSelectors.uniqueArtistNames(detail?.tracks.orEmpty()),
                            title = resolvedTitle,
                        ),
                        action = HomeCardAction.Collection(CollectionKind.PLAYLIST, id, resolvedTitle),
                    )
                } else {
                    HomeCard(
                        key = "hero:${card.id}",
                        visual = HeroVisual.FeaturedCover(
                            covers = listOfNotNull(
                                resolvedPlaylistArtworkUrl(id, detail, card.artworkUrl)
                                    ?.takeIf { it.isNotEmpty() }
                            ),
                            eyebrow = card.eyebrow,
                            title = card.title,
                            subtitle = card.subtitle,
                        ),
                        action = HomeCardAction.Collection(CollectionKind.PLAYLIST, id, card.title),
                    )
                }
            }
            HomeHeroCardKind.SIMILAR_ARTIST -> {
                val badges = card.artists.orEmpty()
                val ids = card.parsedResourceIds.ifEmpty {
                    badges.map { it.id }.filter { it > 0L }
                }
                val primaryName = badges.firstOrNull()?.name?.trim().orEmpty()
                val title = if (primaryName.isEmpty()) card.title else "$primaryName 与类似艺人"
                val portraits = if (badges.isNotEmpty()) {
                    badges.take(3).map { it.artworkUrl.orEmpty() }
                } else {
                    listOfNotNull(card.artworkUrl?.takeIf { it.isNotEmpty() })
                }
                HomeCard(
                    key = "hero:${card.id}",
                    visual = HeroVisual.SimilarArtists(
                        portraits = portraits,
                        title = title,
                        primaryName = primaryName,
                    ),
                    action = HomeCardAction.QuickAction(
                        SimilarArtistStationPrefix + card.id + ":" + ids.joinToString(","),
                        title,
                    ),
                )
            }
            HomeHeroCardKind.SIMILAR_SONG -> {
                val ids = card.parsedResourceIds.ifEmpty {
                    listOfNotNull(card.seedTrackId?.takeIf { it > 0L })
                }
                val title = card.eyebrow.trim().ifBlank { "相似歌曲" }
                HomeCard(
                    key = "hero:${card.id}",
                    visual = HeroVisual.FeaturedCover(
                        covers = listOfNotNull(
                            card.artworkUrl?.takeIf { it.isNotEmpty() },
                            card.seedTrack?.artworkUrl?.takeIf { it.isNotEmpty() },
                        ).take(1),
                        eyebrow = card.subtitle.trim().ifBlank { "从你喜欢的歌听起" },
                        title = title,
                        subtitle = "",
                    ),
                    action = HomeCardAction.QuickAction(
                        SimilarSongStationPrefix + card.id + ":" + ids.joinToString(","),
                        title,
                    ),
                )
            }
        }
    }

internal fun List<HomeCard>.distinctByKindAndId(): List<HomeCard> {
    val seenCollections = mutableSetOf<Pair<CollectionKind, Long>>()
    val seenSemantic = mutableSetOf<Pair<CollectionKind, String>>()
    val seenKeys = mutableSetOf<String>()
    return filter { card ->
        val action = card.action
        if (action is HomeCardAction.Collection) {
            if (!seenCollections.add(action.kind to action.id)) {
                false
            } else {
                val semantic = semanticDuplicateKey(card, action)
                semantic == null || seenSemantic.add(semantic)
            }
        } else {
            seenKeys.add(card.key)
        }
    }
}

private fun semanticDuplicateKey(
    card: HomeCard,
    action: HomeCardAction.Collection,
): Pair<CollectionKind, String>? {
    if (action.kind != CollectionKind.ALBUM) return null
    val (title, artist) = when (val visual = card.visual) {
        is HeroVisual.FeaturedCover -> visual.title to visual.subtitle
        else -> action.title to ""
    }
    val key = HomeSelectors.normalizeHeroReleaseKey(title, artist)
    if (key.isBlank() || key == "|") return null
    return action.kind to key
}
