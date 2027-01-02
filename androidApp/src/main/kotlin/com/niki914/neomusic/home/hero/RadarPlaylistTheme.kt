package com.niki914.neomusic.home.hero

import androidx.compose.ui.graphics.Color
import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.feature.home.HomePlaylistTitle

enum class RadarPlaylistTheme(private val paperArgb: Long) {
    PRIVATE_RADAR(0xFFF7532D),
    NEW_SONG_RADAR(0xFF2DC75C),
    TIME_RADAR(0xFFFF9D00),
    TREASURE_RADAR(0xFF1BC6B4),
    FAN_RADAR(0xFF3456C4),
    MYSTERY_RADAR(0xFF8A5CF5),
    HOT_RADAR(0xFFFF4F7B),
    NOSTALGIA_RADAR(0xFFFFBD00),
    VIP_RADAR(0xFF2E3240),
    MANDOPOP_RADAR(0xFFFF7A45),
    WESTERN_RADAR(0xFF5A5FE6),
    JPOP_RADAR(0xFFFF6EB6),
    KPOP_RADAR(0xFFB160F0),
    YOUTH_ECHO(0xFF40C5FC),
    HOT_COMMENTS(0xFF8CCB2E),
    HOT_FAVORITES(0xFFE055D2),
    PAST_FAVORITES(0xFF6C8EF5),
    WEEKLY_PICKS(0xFF2FD19B),
    GENERIC_RADAR(0xFF2E9BF2);

    val paperColor: Color get() = Color(paperArgb)

    val strokeColor: Color
        get() {
            if (this == VIP_RADAR) return Color(0xFFEDE0BC)
            val paper = paperColor
            return Color(
                red = (paper.red + 1f) / 2f,
                green = (paper.green + 1f) / 2f,
                blue = (paper.blue + 1f) / 2f,
                alpha = 1f,
            )
        }

    val brandColor: Color
        get() = if (this == VIP_RADAR) Color(0xFFF5E9C8) else Color.White

    val needsDarkTextScrim: Boolean
        get() {
            val paper = paperColor
            return 0.2126f * paper.red + 0.7152f * paper.green + 0.0722f * paper.blue > 0.55f
        }

    val isDerivativePlaylist: Boolean
        get() = when (this) {
            YOUTH_ECHO, HOT_COMMENTS, HOT_FAVORITES, PAST_FAVORITES, WEEKLY_PICKS -> true
            else -> false
        }

    val defaultHeroTitle: String
        get() = when (this) {
            PRIVATE_RADAR, GENERIC_RADAR -> "私人雷达"
            NEW_SONG_RADAR -> "新歌雷达"
            TIME_RADAR -> "时光雷达"
            TREASURE_RADAR -> "宝藏雷达"
            FAN_RADAR -> "乐迷雷达"
            MYSTERY_RADAR -> "神秘雷达"
            HOT_RADAR -> "热点雷达"
            NOSTALGIA_RADAR -> "怀旧雷达"
            VIP_RADAR -> "黑胶雷达"
            MANDOPOP_RADAR -> "华语私人雷达"
            WESTERN_RADAR -> "欧美私人雷达"
            JPOP_RADAR -> "日系私人雷达"
            KPOP_RADAR -> "韩系私人雷达"
            YOUTH_ECHO -> "青春回声"
            HOT_COMMENTS -> "热评好歌"
            HOT_FAVORITES -> "热门红心"
            PAST_FAVORITES -> "曾经听过"
            WEEKLY_PICKS -> "本周精选"
        }

    companion object {
        const val PRIMARY_PRIVATE_RADAR_ID: Long = 3_136_952_023L

        fun match(title: String, creator: String = "", category: HomeCategory? = null): RadarPlaylistTheme? {
            val display = HomePlaylistTitle.display(title, creator, category).trim()
            val isRadarCategory = category == HomeCategory.RADAR_PLAYLISTS
            if (!isRadarCategory && !display.contains("雷达")) return null

            if (display.contains("雷达")) {
                if (display.contains("华语") || display.contains("粤语")) return MANDOPOP_RADAR
                if (display.contains("欧美")) return WESTERN_RADAR
                if (display.contains("日系") || display.contains("日语")) return JPOP_RADAR
                if (display.contains("韩系") || display.contains("韩语")) return KPOP_RADAR
            }

            if (display.contains("新歌雷达")) return NEW_SONG_RADAR
            if (display.contains("时光雷达")) return TIME_RADAR
            if (display.contains("宝藏雷达")) return TREASURE_RADAR
            if (display.contains("乐迷雷达")) return FAN_RADAR
            if (display.contains("神秘雷达")) return MYSTERY_RADAR
            if (display.contains("热点雷达")) return HOT_RADAR
            if (display.contains("怀旧雷达")) return NOSTALGIA_RADAR
            if (display.contains("会员雷达") || display.contains("VIP雷达") || display.contains("黑胶雷达")) {
                return VIP_RADAR
            }
            if (display == "私人雷达" || display == "云音乐私人雷达" || display == "NeoMusic 私人雷达" || display == "你的私人雷达") {
                return PRIVATE_RADAR
            }

            if (isRadarCategory) {
                if (display.contains("怀旧") || display.contains("许久未听") || display.contains("重温")) {
                    return NOSTALGIA_RADAR
                }
                if (display.contains("反复爱听")) return PRIVATE_RADAR
                if (display.contains("青春回声")) return YOUTH_ECHO
                if (display.contains("热评好歌") || (display.contains("热评") && display.contains("推荐"))) {
                    return HOT_COMMENTS
                }
                if (display.contains("热门红心") || display.contains("红心好歌")) return HOT_FAVORITES
                if (display.contains("你曾经听过") || display.contains("曾经听过的好歌")) return PAST_FAVORITES
                if (display.contains("本周为你精选") || display.contains("每周精选")) return WEEKLY_PICKS
            }

            if (isRadarCategory) return GENERIC_RADAR
            return null
        }

        fun heroTheme(
            playlistId: Long,
            cardTitle: String,
            cardEyebrow: String,
            detailTitle: String?,
            detailCreator: String?,
            category: HomeCategory?,
        ): RadarPlaylistTheme? {
            val isRadarHero = playlistId == PRIMARY_PRIVATE_RADAR_ID || cardEyebrow.contains("雷达")
            val effectiveCategory = if (isRadarHero) HomeCategory.RADAR_PLAYLISTS else category
            val creator = detailCreator ?: if (isRadarHero) "云音乐私人雷达" else ""
            if (detailTitle != null) {
                val matched = match(detailTitle, creator, effectiveCategory)
                if (matched != null) {
                    if (matched == GENERIC_RADAR && isRadarHero) return PRIVATE_RADAR
                    return matched
                }
            }
            val cardMatched = match(cardTitle, creator, effectiveCategory)
            if (cardMatched != null && cardMatched != GENERIC_RADAR) return cardMatched
            if (isRadarHero) return PRIVATE_RADAR
            return match(cardEyebrow, creator, effectiveCategory)
        }
    }
}
