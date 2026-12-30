package com.niki914.neomusic.protocol.parser

import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeHeroCardKind
import com.niki914.neomusic.domain.model.HomeShelfKind
import com.niki914.neomusic.domain.model.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeteaseRecommendPageParserTest {
    private fun parse(raw: String): ParsedRecommendPage =
        NeteaseRecommendPageParser.parsePage(Json.parseToJsonElement(raw).jsonObject)

    @Test
    fun filtersPodcastsAdsShortcutKeepsDynamicSongTitleAndBuildsBadges() {
        val json = """
        {
          "code": 200,
          "data": {
            "hasMore": false,
            "cursor": 18,
            "blocks": [
              {
                "positionCode": "PAGE_RECOMMEND_DAILY_RECOMMEND",
                "dslData": {
                  "blockResource": {
                    "title": "每日推荐",
                    "resources": [
                      {"resourceType": "dailySongs", "resourceId": "1540959188", "title": "每日推荐", "singleLineTitle": "今日限定好歌推荐", "subTitle": "每日推荐"},
                      {"resourceType": "similarArtist", "resourceId": "[\"1\",\"2\"]", "title": "wotaku、syudou", "singleLineTitle": "从你喜欢的艺人听起", "subTitle": "相似艺人", "resourceExtInfo": {"artists": [{"id": 1, "name": "wotaku", "imgUrl": "http://p1.music.126.net/a1.jpg"}, {"id": 2, "name": "syudou", "imgUrl": "http://p1.music.126.net/a2.jpg"}]}},
                      {"resourceType": "fm", "resourceId": "2749390432", "title": "魔女(真)", "singleLineTitle": "多样频道无限畅听", "subTitle": "漫游"},
                      {"resourceType": "star", "resourceId": "7800125682", "title": "心动模式", "singleLineTitle": "红心歌曲和相似推荐", "subTitle": "心动模式"},
                      {"resourceType": "playList", "moduleType": "radar", "resourceId": "3136952023", "title": "今天从《暗闇》听起", "singleLineTitle": "反复聆听你爱的歌", "subTitle": "雷达歌单"},
                      {"resourceType": "similarSong", "moduleType": "song_fm", "resourceId": "[\"10\",\"11\"]", "title": "とめどなき白情、ARCADIA", "singleLineTitle": "从你喜欢的歌听起", "subTitle": "相似歌曲"},
                      {"resourceType": "ad_card", "moduleType": "home_ad", "resourceId": "888", "title": "活动推广", "subTitle": "推广"},
                      {"resourceType": "podcast", "resourceId": "999", "title": "每日播客", "subTitle": "每日播客", "moduleType": "daily_podcast"}
                    ]
                  }
                }
              },
              {
                "positionCode": "PAGE_RECOMMEND_BANNER_1",
                "nativeData": {"banners": [{"typeTitle": "活动", "showAdTag": true}]}
              },
              {
                "positionCode": "PAGE_RECOMMEND_PRIVATE_RCMD_SONG",
                "dslData": {
                  "home_common_rcmd_songs_module_in_test_a72pm4gprt": {
                    "header": {"title": "猜你喜欢的日文好歌"},
                    "content": {
                      "items": [
                        {"items": [
                          {"resourceType": "song", "resourceId": "2129586762", "title": "零和Zero-Sum", "artistName": "平行四界", "coverUrl": "http://p1.music.126.net/a.jpg?imageView=1&thumbnail=150y150"},
                          {"resourceType": "song", "resourceId": "2040000970", "title": "かたちなきもの", "artistName": "ヰ世界情緒", "coverUrl": "http://p1.music.126.net/b.jpg"}
                        ]}
                      ]
                    }
                  }
                }
              },
              {
                "positionCode": "PAGE_RECOMMEND_SHORTCUT",
                "dslData": {"data": {"title": "最近常听", "resources": [{"resourceType": "list", "resourceId": "405569177", "title": "肖邦"}]}}
              },
              {
                "positionCode": "PAGE_RECOMMEND_RADAR",
                "dslData": {
                  "home_radar_playlist_module_0ptbr73ni1": {
                    "blockResource": {
                      "title": "你的雷达歌单",
                      "resources": [
                        {"resourceType": "playList", "resourceId": "3136952023", "title": "今天从《暗闇》听起", "resourceExtInfo": {"coverText": ["私人", "雷达"]}}
                      ]
                    }
                  }
                }
              },
              {
                "positionCode": "PAGE_RECOMMEND_RANK",
                "dslData": {
                  "rcmd_rank_module_l0hao53bru": {
                    "title": "排行榜",
                    "resources": [
                      {"resourceType": "toplist", "resourceId": "71385702", "title": "ACG榜", "subTitle": "无中生有"}
                    ]
                  }
                }
              },
              {
                "positionCode": "PAGE_RECOMMEND_ARTIST_TREND",
                "dslData": {
                  "home_artist_new_trends_title_8lb5pwsdoe": {"blockTitle": "你关注的艺人新动向"},
                  "artist_new_trends_list_v2_zywcdj9tlh": {
                    "items": [
                      {"resourceType": "album", "resourceId": "413614581", "title": "r e v e l a t 1 0 n s", "subTitle": "STARSET", "tagText": "新专辑"},
                      {"resourceType": "song", "resourceId": "3465168506", "title": "ジェスチャ", "subTitle": "DECO*27", "tagText": "新单曲"}
                    ]
                  }
                }
              },
              {
                "positionCode": "PAGE_RECOMMEND_PODCAST_RADIO_PROGRAM",
                "dslData": {"title": "根据你听过的热门节目推荐", "items": []}
              }
            ]
          }
        }
        """.trimIndent()

        val parsed = parse(json)
        assertEquals(
            listOf(
                HomeHeroCardKind.DAILY_SONGS,
                HomeHeroCardKind.SIMILAR_ARTIST,
                HomeHeroCardKind.PRIVATE_ROAMING,
                HomeHeroCardKind.HEART_MODE,
                HomeHeroCardKind.PLAYLIST,
                HomeHeroCardKind.SIMILAR_SONG,
            ),
            parsed.heroCards.map { it.kind },
        )
        assertEquals("18", parsed.nextCursor)
        assertEquals(listOf("wotaku", "syudou"), parsed.heroCards[1].artists?.map { it.name })
        assertEquals("https://p1.music.126.net/a1.jpg", parsed.heroCards[1].artists?.first()?.artworkUrl)
        assertEquals(
            listOf("猜你喜欢的日文好歌", "你的雷达歌单", "排行榜", "你关注的艺人新动向"),
            parsed.blocks.map { it.title },
        )
        assertEquals(
            listOf(HomeShelfKind.SONGS, HomeShelfKind.COVERS, HomeShelfKind.COVERS, HomeShelfKind.COVERS),
            parsed.blocks.map { it.shelfKind },
        )
        assertEquals("https://p1.music.126.net/a.jpg", parsed.blocks[0].resources.first().track?.artworkUrl)
        assertEquals("私人雷达", parsed.blocks[1].resources.first().title)
        assertEquals("NeoMusic 私人雷达", parsed.blocks[1].resources.first().uiElement?.subTitle?.title)
        assertEquals("list", parsed.blocks[2].resources.first().resourceType)
        assertEquals(listOf("r e v e l a t 1 0 n s", "ジェスチャ"), parsed.blocks[3].resources.map { it.title })
        assertEquals("STARSET", parsed.blocks[3].resources.first().uiElement?.subTitle?.title)
        assertTrue(parsed.rawPositionCodes.contains("PAGE_RECOMMEND_BANNER_1"))
        assertTrue(parsed.rawPositionCodes.contains("PAGE_RECOMMEND_SHORTCUT"))
    }

    @Test
    fun parsesEmbeddedHeartSeedSongAndCapsStyleDailyHeroCard() {
        val json = """
        {
          "code": 200,
          "data": {
            "blocks": [
              {
                "positionCode": "PAGE_RECOMMEND_DAILY_RECOMMEND",
                "dslData": {
                  "blockResource": {
                    "resources": [
                      {"resourceType": "dailySongs", "resourceId": "1", "title": "每日推荐", "subTitle": "每日推荐"},
                      {"resourceType": "dailySongs", "resourceId": "2", "title": "风格日推", "subTitle": "风格推荐"},
                      {"resourceType": "dailySongs", "resourceId": "3", "title": "风格日推二", "subTitle": "风格推荐"},
                      {
                        "resourceType": "star",
                        "resourceId": "900",
                        "title": "心动模式",
                        "extInfo": {
                          "firstSongPlayInfo": {
                            "songData": {
                              "id": 4242,
                              "name": "Seed Song",
                              "duration": 185000,
                              "artists": [{"id": 7, "name": "Artist A"}],
                              "album": {"id": 88, "name": "Album A", "picUrl": "http://p1.music.126.net/seed.jpg?param=90y90"}
                            },
                            "songPrivilege": {"st": -200, "cs": true}
                          }
                        }
                      },
                      {"resourceType": "similarArtist", "resourceId": "[11,22]", "title": "甲、乙", "coverImg": "http://p1.music.126.net/ar.jpg"}
                    ]
                  }
                }
              }
            ]
          }
        }
        """.trimIndent()
        val parsed = parse(json)
        assertEquals(
            listOf(
                HomeHeroCardKind.DAILY_SONGS,
                HomeHeroCardKind.STYLE_DAILY_SONGS,
                HomeHeroCardKind.HEART_MODE,
                HomeHeroCardKind.SIMILAR_ARTIST,
            ),
            parsed.heroCards.map { it.kind },
        )
        assertEquals("dailySongs:1", parsed.heroCards[0].id)
        assertEquals("styleDailySongs:2", parsed.heroCards[1].id)
        val heart = parsed.heroCards[2]
        assertEquals(4242L, heart.seedTrackId)
        assertEquals("Seed Song", heart.seedTrack?.title)
        assertEquals(false, heart.seedTrack?.unavailable)
        assertEquals("https://p1.music.126.net/seed.jpg", heart.seedTrack?.artworkUrl)
        assertEquals(listOf("甲", "乙"), parsed.heroCards[3].artists?.map { it.name })
        assertEquals("https://p1.music.126.net/ar.jpg", parsed.heroCards[3].artists?.first()?.artworkUrl)
        assertNull(parsed.heroCards[3].artists?.get(1)?.artworkUrl)
    }

    @Test
    fun parsesMonthYearMemoryPlaylistsAndAnnualIgnoresEnglishMonths() {
        val json = """
        {
          "code": 200,
          "data": {
            "blocks": [
              {
                "positionCode": "PAGE_RECOMMEND_MONTH_YEAR_PLAYLIST",
                "dslData": {
                  "blockResource": {
                    "title": "回忆歌单",
                    "resources": [
                      {
                        "resourceType": "playList",
                        "resourceId": "8001",
                        "title": "你的足迹",
                        "subTitle": "nerdneko、ヰ世界情緒、V.A.",
                        "coverImg": "https://p1.music.126.net/memory-aug.jpg",
                        "extInfo": {"year": 2026, "month": 8}
                      },
                      {
                        "resourceType": "playList",
                        "resourceId": "8002",
                        "title": "你的足迹",
                        "subTitle": "ヰ世界情緒、ユリイ・カノン、Wonder-K",
                        "coverImg": "https://p1.music.126.net/memory-2024.jpg",
                        "extInfo": {"yearText": "2024", "specialText": "2024年度报告歌单"}
                      },
                      {
                        "resourceType": "playList",
                        "resourceId": "555001",
                        "title": "2024年度报告歌单",
                        "subTitle": "April、August、Jun",
                        "action": "orpheus://playlist/555001?tag=oct"
                      }
                    ]
                  }
                }
              }
            ],
            "hasMore": false,
            "cursor": "1"
          }
        }
        """.trimIndent()
        val parsed = parse(json)
        val block = assertNotNull(parsed.blocks.firstOrNull { it.blockCode == NeteaseMemoryPlaylist.BLOCK_CODE })
        assertEquals("回忆歌单", block.title)
        assertEquals(3, block.resources.size)
        assertEquals("八月歌单", block.resources[0].title)
        assertEquals(2026, block.resources[0].memoryMeta?.year)
        assertEquals(8, block.resources[0].memoryMeta?.month)
        assertEquals("nerdneko、ヰ世界情緒、V.A.", block.resources[0].memoryMeta?.artistsText)
        assertEquals("2024年度报告歌单", block.resources[1].title)
        assertEquals(true, block.resources[1].memoryMeta?.isAnnual)

        val annualMeta = assertNotNull(block.resources[2].memoryMeta)
        assertTrue(annualMeta.isAnnual)
        assertEquals(2024, annualMeta.year)
        assertNull(annualMeta.month)
        val descriptor = assertNotNull(
            NeteaseMemoryPlaylist.parseDescriptor(
                rawTitle = "2024年度报告歌单",
                creator = NeteaseMemoryPlaylist.CREATOR_NAME,
                blockCode = NeteaseMemoryPlaylist.BLOCK_CODE,
                meta = annualMeta,
                description = "记录你在 April、August、Jun 与 oct 的年度听歌回忆",
            ),
        )
        assertEquals(NeteaseMemoryPlaylist.Period.Annual(2024), descriptor.period)
        assertEquals("2024年度报告歌单", descriptor.title)
    }

    @Test
    fun retainsRadarPlaylistsInsideRealTimeInterestBlock() {
        val json = """
        {
          "code": 200,
          "data": {
            "blocks": [
              {
                "positionCode": "PAGE_RECOMMEND_RADAR",
                "dslData": {
                  "home_radar": {
                    "title": "你的雷达歌单",
                    "resources": [
                      {"resourceType": "playList", "resourceId": "9002", "title": "今天从《暗闇》听起", "resourceExtInfo": {"coverText": ["私人", "雷达"]}}
                    ]
                  }
                }
              },
              {
                "positionCode": "PAGE_RECOMMEND_REAL_TIME_INTEREST_RCMD",
                "dslData": {
                  "home_interest_rcmd": {
                    "title": "试试这些？你可能感兴趣的",
                    "content": {
                      "items": [
                        {
                          "items": [
                            {"resourceType": "playList", "resourceId": "9001", "title": "怀旧精选"},
                            {"resourceType": "playList", "resourceId": "9002", "title": "今天从《暗闇》听起", "moduleType": "radar"},
                            {"resourceType": "playList", "resourceId": "9003", "title": "反复聆听", "resourceExtInfo": {"coverText": ["怀旧", "雷达"]}},
                            {"resourceType": "playList", "resourceId": "9004", "title": "今天从《夜航星》听起"},
                            {"resourceType": "playList", "resourceId": "9005", "title": "80年代怀旧老歌精选"}
                          ]
                        }
                      ]
                    }
                  }
                }
              }
            ],
            "hasMore": false,
            "cursor": "1"
          }
        }
        """.trimIndent()
        val parsed = parse(json)
        val radar = assertNotNull(parsed.blocks.firstOrNull { it.blockCode == "PAGE_RECOMMEND_RADAR" })
        val interest = assertNotNull(parsed.blocks.firstOrNull { it.blockCode == "PAGE_RECOMMEND_REAL_TIME_INTEREST_RCMD" })
        assertEquals(listOf("私人雷达"), radar.resources.map { it.title })
        assertEquals(listOf(9001L, 9002L, 9003L, 9004L, 9005L), interest.resources.mapNotNull { it.numericId })
        assertEquals(
            listOf("怀旧精选", "今天从《暗闇》听起", "反复聆听", "今天从《夜航星》听起", "80年代怀旧老歌精选"),
            interest.resources.map { it.title },
        )
    }

    @Test
    fun musicFmListParsesCoverCardsPrioritizesSeedIdsAndEnrichesArtwork() {
        val json = """
        {
          "code": 200,
          "data": {
            "blocks": [
              {
                "positionCode": "PAGE_RECOMMEND_MUSIC_FM_LIST",
                "dslData": {
                  "blockResource": {
                    "title": "从你喜欢的歌曲开始漫游",
                    "resources": [
                      {"resourceType": "similarSong", "resourceId": "[\"101\",\"102\",\"103\"]", "title": "唤晚风", "subTitle": "唤晚风、花开距离、千金胧梦", "coverImg": "http://p1.music.126.net/huanwanfeng.jpg?param=300y300"},
                      {"resourceType": "song", "resourceId": "201", "title": "情绪未响应", "subTitle": "情绪未响应、丑橘、想和你"},
                      {"resourceType": "fm", "resourceId": "fm_custom", "title": "永久に", "subTitle": "永久に、星空", "action": "orpheus://radio?mode=SIMILAR&sourceIds=%5B301%2C302%5D"},
                      {"resourceType": "playList", "resourceId": "999999", "title": "漫游卡片A", "action": "orpheus://radio?mode=SIMILAR&sourceIds=%5B111%2C222%5D"},
                      {"resourceType": "playList", "resourceId": "888888", "title": "漫游卡片B", "action": "orpheus://fm/similar", "extInfo": {"songIds": [333, 444]}}
                    ]
                  }
                }
              }
            ],
            "hasMore": false,
            "cursor": "1"
          }
        }
        """.trimIndent()
        val parsed = parse(json)
        val rawBlock = parsed.blocks.single()
        assertEquals(HomeShelfKind.COVERS, rawBlock.shelfKind)
        assertEquals(listOf(101L, 102L, 103L), rawBlock.resources[0].resolvedSeedTrackIds)
        assertEquals("https://p1.music.126.net/huanwanfeng.jpg", rawBlock.resources[0].artworkUrl)
        assertEquals(listOf(201L), rawBlock.resources[1].resolvedSeedTrackIds)
        assertNull(rawBlock.resources[1].artworkUrl)
        assertEquals(listOf(301L, 302L), rawBlock.resources[2].resolvedSeedTrackIds)
        assertEquals(listOf(111L, 222L), rawBlock.resources[3].resolvedSeedTrackIds)
        assertEquals(listOf(333L, 444L), rawBlock.resources[4].resolvedSeedTrackIds)

        val enrichedTrack = Track(
            id = 201L,
            title = "情绪未响应",
            artist = "示例歌手",
            album = "示例专辑",
            artworkUrl = "https://p1.music.126.net/qingxu.jpg",
            durationSeconds = 210.0,
        )
        val enriched = NeteaseRecommendPageParser.enrichSongs(parsed.blocks, mapOf(201L to enrichedTrack))
        assertEquals("https://p1.music.126.net/qingxu.jpg", enriched[0].resources[1].artworkUrl)
        assertEquals(201L, enriched[0].resources[1].track?.id)
        assertEquals("情绪未响应", enriched[0].resources[1].uiElement?.mainTitle?.title)
        assertEquals(listOf(201L), enriched[0].resources[1].resolvedSeedTrackIds)
        assertEquals(listOf(101L, 102L, 103L), HomeFeed.parseNumericIdList("[\"101\",\"102\",\"103\"]"))
    }
}
