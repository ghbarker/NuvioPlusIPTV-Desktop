/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.tv.music.BrowseType
import com.nuvio.app.tv.music.SearchResult
import com.nuvio.app.tv.music.ShelfLayout
import com.nuvio.app.tv.music.Song
import com.nuvio.app.tv.music.YtMusicParser
import com.nuvio.app.tv.music.artworkAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class YtMusicParserTest {

    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun parseHomeHandlesCarouselQuickPicksImmersiveTwoRowAndContinuation() {
        val raw = obj(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicCarouselShelfRenderer": {
                                "header": {
                                  "musicCarouselShelfBasicHeaderRenderer": {
                                    "title": {"runs": [{"text": "Quick picks"}]},
                                    "strapline": {"runs": [{"text": "START RADIO FROM A SONG"}]}
                                  }
                                },
                                "numItemsPerColumn": "4",
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": {"videoId": "vidQuick1"},
                                      "thumbnail": {
                                        "musicThumbnailRenderer": {
                                          "thumbnail": {
                                            "thumbnails": [{"url": "https://lh3.googleusercontent.com/art1=w120-h120-l90-rj", "width": 120, "height": 120}]
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Midnight Drive"}]}}},
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                                          {"text": "Neon Pulse", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCartist1", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ARTIST"}}}}},
                                          {"text": " • "},
                                          {"text": "Night City", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPREb_album1", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ALBUM"}}}}}
                                        ]}}}
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": {
                                  "musicCarouselShelfBasicHeaderRenderer": {
                                    "title": {"runs": [{"text": "Albums for you"}]}
                                  }
                                },
                                "numItemsPerColumn": "2",
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": {"runs": [{"text": "Starlight"}]},
                                      "subtitle": {"runs": [{"text": "Album • Aurora"}]},
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPREb_star",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ALBUM"}
                                          }
                                        }
                                      },
                                      "thumbnailRenderer": {
                                        "musicThumbnailRenderer": {
                                          "thumbnail": {
                                            "thumbnails": [{"url": "https://lh3.googleusercontent.com/star=w226-h226-l90-rj", "width": 226, "height": 226}]
                                          }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicImmersiveCarouselShelfRenderer": {
                                "header": {
                                  "musicCarouselShelfBasicHeaderRenderer": {
                                    "title": {"runs": [{"text": "Featured Mixes"}]}
                                  }
                                },
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": {"runs": [{"text": "Supermix"}]},
                                      "subtitle": {"runs": [{"text": "Playlist"}]},
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "VLRDCLAK5uy_super",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PLAYLIST"}
                                          }
                                        }
                                      },
                                      "thumbnailRenderer": {
                                        "musicThumbnailRenderer": {
                                          "thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/mix=w544-h544", "width": 544, "height": 544}]}
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            }
                          ],
                          "continuations": [
                            {"nextContinuationData": {"continuation": "home-page-2"}}
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent(),
        )

        val shelves = YtMusicParser.parseHome(raw)
        assertEquals(3, shelves.size)

        assertEquals("Quick picks", shelves[0].title)
        assertEquals(ShelfLayout.QUICK_PICKS, shelves[0].layout)
        val qpItem = shelves[0].items.single()
        assertEquals("vidQuick1", qpItem.videoId)
        assertEquals("Neon Pulse", qpItem.subtitle)
        assertEquals("UCartist1", qpItem.artistId)
        assertEquals("MPREb_album1", qpItem.albumId)
        assertEquals("Night City", qpItem.albumName)
        assertEquals(BrowseType.SONG, qpItem.type)

        assertEquals("Albums for you", shelves[1].title)
        assertEquals(ShelfLayout.TWO_ROW, shelves[1].layout)
        assertEquals(BrowseType.ALBUM, shelves[1].items.single().type)
        assertEquals("MPREb_star", shelves[1].items.single().browseId)

        assertEquals("Featured Mixes", shelves[2].title)
        assertEquals(ShelfLayout.CAROUSEL, shelves[2].layout)
        assertEquals(BrowseType.PLAYLIST, shelves[2].items.single().type)

        assertEquals("home-page-2", YtMusicParser.continuationToken(raw))

        val contRaw = obj(
            """
            {
              "continuationContents": {
                "sectionListContinuation": {
                  "contents": [
                    {
                      "musicShelfRenderer": {
                        "title": {"runs": [{"text": "More picks"}]},
                        "contents": [
                          {
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": {"videoId": "vidCont1"},
                              "flexColumns": [
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Echoes"}]}}},
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Vesper • 3:45"}]}}}
                              ]
                            }
                          }
                        ]
                      }
                    }
                  ],
                  "continuations": [
                    {"nextContinuationData": {"continuation": "home-page-3"}}
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        val moreShelves = YtMusicParser.parseHomeContinuation(contRaw)
        assertEquals(1, moreShelves.size)
        assertEquals("More picks", moreShelves.single().title)
        assertEquals(ShelfLayout.QUICK_PICKS, moreShelves.single().layout)
        assertEquals("vidCont1", moreShelves.single().items.single().videoId)
        assertEquals("3:45", moreShelves.single().items.single().durationText)
        assertEquals("home-page-3", YtMusicParser.continuationToken(contRaw))
    }

    @Test
    fun parseMoodAndGenresReadsStripeColorsParamsAndDropsDuplicateForYou() {
        val raw = obj(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "gridRenderer": {
                                "header": {"gridHeaderRenderer": {"title": {"runs": [{"text": "For you"}]}}},
                                "items": [
                                  {
                                    "musicNavigationButtonRenderer": {
                                      "buttonText": {"runs": [{"text": "Chill"}]},
                                      "solid": {"leftStripeColor": 4284795866},
                                      "clickCommand": {"browseEndpoint": {"browseId": "FEmusic_moods_and_genres_category", "params": "ggMPOg1uX1JOQWZFeDByc2Jm"}}
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "gridRenderer": {
                                "header": {"gridHeaderRenderer": {"title": {"runs": [{"text": "Moods & moments"}]}}},
                                "items": [
                                  {
                                    "musicNavigationButtonRenderer": {
                                      "buttonText": {"runs": [{"text": "Chill"}]},
                                      "solid": {"leftStripeColor": 4284795866},
                                      "clickCommand": {"browseEndpoint": {"browseId": "FEmusic_moods_and_genres_category", "params": "ggMPOg1uX1JOQWZFeDByc2Jm"}}
                                    }
                                  },
                                  {
                                    "musicNavigationButtonRenderer": {
                                      "buttonText": {"runs": [{"text": "Focus"}]},
                                      "solid": {"leftStripeColor": 4281572591},
                                      "clickCommand": {"browseEndpoint": {"browseId": "FEmusic_moods_and_genres_category", "params": "ggMPOg1uX0UzSGxMRlB3Z1E9"}}
                                    }
                                  }
                                ]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent(),
        )

        val sections = YtMusicParser.parseMoodAndGenres(raw)
        assertEquals(1, sections.size)
        assertEquals("Moods & moments", sections[0].title)
        assertEquals(2, sections[0].items.size)
        assertEquals("Chill", sections[0].items[0].title)
        assertEquals(4284795866L, sections[0].items[0].stripeColor)
        assertEquals("ggMPOg1uX1JOQWZFeDByc2Jm", sections[0].items[0].params)
        assertEquals("Focus", sections[0].items[1].title)
    }

    @Test
    fun parseSearchPageParsesTopTrackTrackBrowseAndVideoFiltering() {
        val raw = obj(
            """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicCardShelfRenderer": {
                                "title": {"runs": [{"text": "Solar Flare"}]},
                                "subtitle": {"runs": [
                                  {"text": "Song"},
                                  {"text": " • "},
                                  {"text": "Lumina", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_lumina", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ARTIST"}}}}},
                                  {"text": " • "},
                                  {"text": "3:20"}
                                ]},
                                "onTap": {"watchEndpoint": {"videoId": "vidTop1"}},
                                "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/top=w120-h120", "width": 120, "height": 120}]}}}
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": {"videoId": "vidSong2"},
                                      "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/s2=w120-h120", "width": 120, "height": 120}]}}},
                                      "flexColumns": [
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Orbit"}]}}},
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Song • Lumina • 4:10"}]}}}
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": {"videoId": "vidMv3"},
                                      "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/vidMv3/hqdefault.jpg", "width": 480, "height": 270}]}}},
                                      "flexColumns": [
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Orbit (Official Video)"}]}}},
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Video • Lumina • 4:15"}]}}}
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPREb_cosmos",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ALBUM"}
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Cosmos"}]}}},
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Album • Lumina • 2025"}]}}}
                                      ]
                                    }
                                  }
                                ]
                              }
                            }
                          ],
                          "continuations": [
                            {"nextContinuationData": {"continuation": "search-next-1"}}
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent(),
        )

        val audioPage = YtMusicParser.parseSearchPage(raw, includeVideos = false)
        assertEquals("search-next-1", audioPage.continuation)
        assertEquals(3, audioPage.rows.size)
        val top = assertIsTopTrack(audioPage.rows[0])
        assertEquals("vidTop1", top.song.videoId)
        assertEquals("Lumina", top.song.artist)
        assertEquals("UC_lumina", top.song.artistId)
        assertEquals(200, top.song.durationSeconds)
        assertFalse(top.song.isVideo)

        val track = audioPage.rows[1] as SearchResult.Track
        assertEquals("vidSong2", track.song.videoId)
        assertEquals(250, track.song.durationSeconds)

        val browse = audioPage.rows[2] as SearchResult.Browse
        assertEquals("MPREb_cosmos", browse.item.browseId)
        assertEquals(BrowseType.ALBUM, browse.item.type)

        val videoPage = YtMusicParser.parseSearchPage(raw, includeVideos = true)
        val videoTracks = videoPage.rows.filterIsInstance<SearchResult.Track>()
        assertEquals(1, videoTracks.size)
        assertEquals("vidMv3", videoTracks.single().song.videoId)
        assertTrue(videoTracks.single().song.isVideo)
    }

    @Test
    fun parseSearchSuggestionsPrefersEndpointQueryAndDeduplicates() {
        val raw = obj(
            """
            {
              "contents": [{
                "searchSuggestionsSectionRenderer": {
                  "contents": [
                    {
                      "searchSuggestionRenderer": {
                        "suggestion": {"runs": [{"text": "daft"}, {"text": " punk"}]},
                        "navigationEndpoint": {"searchEndpoint": {"query": "daft punk"}}
                      }
                    },
                    {
                      "searchSuggestionRenderer": {
                        "suggestion": {"runs": [{"text": "daft punk"}]},
                        "navigationEndpoint": {"searchEndpoint": {"query": "daft punk"}}
                      }
                    },
                    {
                      "searchSuggestionRenderer": {
                        "suggestion": {"runs": [{"text": "daft punk discovery"}]}
                      }
                    }
                  ]
                }
              }]
            }
            """.trimIndent(),
        )
        assertEquals(listOf("daft punk", "daft punk discovery"), YtMusicParser.parseSearchSuggestions(raw))
    }

    @Test
    fun parseDetailHandlesArtistAlbumAndPlaylistPages() {
        val artistRaw = obj(
            """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": {"runs": [{"text": "Nora Vance"}]},
                  "description": {"runs": [{"text": "Synthwave composer from Seattle."}]},
                  "monthlyListenerCount": {"runs": [{"text": "2.4M monthly listeners"}]},
                  "subscriptionButton2": {"subscribeButtonRenderer": {"subscriberCountWithSubscribeText": {"runs": [{"text": "410K subscribers"}]}}},
                  "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/nora=w544-h544"}]}}}
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicShelfRenderer": {
                                "title": {"runs": [{"text": "Top songs"}]},
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": {"videoId": "artSong1"},
                                      "flexColumns": [
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Afterglow"}]}}},
                                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "12M plays"}]}}}
                                      ],
                                      "fixedColumns": [
                                        {"musicResponsiveListItemFixedColumnRenderer": {"text": {"runs": [{"text": "3:30"}]}}}
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": {"musicCarouselShelfBasicHeaderRenderer": {"title": {"runs": [{"text": "Albums"}]}}},
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": {"runs": [{"text": "Horizon"}]},
                                      "subtitle": {"runs": [{"text": "Album • 2026"}]},
                                      "navigationEndpoint": {"browseEndpoint": {"browseId": "MPREb_horizon", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ALBUM"}}}}
                                    }
                                  }
                                ]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent(),
        )
        val artistDetail = YtMusicParser.parseDetail("UC_nora", artistRaw)
        assertEquals(BrowseType.ARTIST, artistDetail.type)
        assertEquals("Nora Vance", artistDetail.title)
        assertEquals("Synthwave composer from Seattle.", artistDetail.description)
        assertTrue(artistDetail.subtitle.contains("2.4M monthly listeners"))
        assertEquals(1, artistDetail.songs.size)
        assertEquals("Nora Vance", artistDetail.songs.single().artist)
        assertEquals("UC_nora", artistDetail.songs.single().artistId)
        assertEquals(210, artistDetail.songs.single().durationSeconds)
        assertEquals(1, artistDetail.sections.size)
        assertEquals("Albums", artistDetail.sections.single().title)

        val albumRaw = obj(
            """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicResponsiveHeaderRenderer": {
                              "title": {"runs": [{"text": "Horizon"}]},
                              "straplineTextOne": {"runs": [{"text": "Nora Vance", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_nora", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ARTIST"}}}}}]},
                              "subtitle": {"runs": [{"text": "Album • 2026"}]},
                              "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/horizon=w544-h544"}]}}}
                            }
                          }]
                        }
                      }
                    }
                  }],
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": {"videoId": "albTrack1"},
                              "flexColumns": [
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Dawn"}]}}},
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "5.1M plays"}]}}}
                              ],
                              "fixedColumns": [
                                {"musicResponsiveListItemFixedColumnRenderer": {"text": {"runs": [{"text": "4:02"}]}}}
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val albumDetail = YtMusicParser.parseDetail("MPREb_horizon", albumRaw)
        assertEquals(BrowseType.ALBUM, albumDetail.type)
        assertEquals("Horizon", albumDetail.title)
        assertEquals(1, albumDetail.songs.size)
        assertEquals("Nora Vance", albumDetail.songs.single().artist)
        assertEquals("UC_nora", albumDetail.songs.single().artistId)
        assertEquals("MPREb_horizon", albumDetail.songs.single().albumId)
        assertEquals("Horizon", albumDetail.songs.single().albumName)
        assertEquals(242, albumDetail.songs.single().durationSeconds)

        val playlistRaw = obj(
            """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicResponsiveHeaderRenderer": {
                              "title": {"runs": [{"text": "Late Night Coding"}]},
                              "subtitle": {"runs": [{"text": "Playlist • 2026"}]}
                            }
                          }]
                        }
                      }
                    }
                  }],
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicPlaylistShelfRenderer": {
                            "contents": [
                              {
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": {"videoId": "plSong1", "playlistSetVideoId": "set1"},
                                  "flexColumns": [
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Binary Rain"}]}}},
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Synth Lab • 3:12"}]}}}
                                  ]
                                }
                              },
                              {
                                "continuationItemRenderer": {
                                  "continuationEndpoint": {"continuationCommand": {"token": "pl-page-2"}}
                                }
                              }
                            ]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": {"runs": [{"text": "Suggestions"}]},
                            "contents": [
                              {
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": {"videoId": "suggested99"},
                                  "flexColumns": [
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Should Not Appear"}]}}},
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Other • 2:00"}]}}}
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val playlistDetail = YtMusicParser.parseDetail("VLPL_coding", playlistRaw)
        assertEquals(BrowseType.PLAYLIST, playlistDetail.type)
        assertEquals("Late Night Coding", playlistDetail.title)
        assertEquals(listOf("plSong1"), playlistDetail.songs.map { it.videoId })
        assertEquals("pl-page-2", playlistDetail.continuation)
    }

    @Test
    fun parseRadioAndTrackLinksExtractAudioCounterpartAndMetadata() {
        val raw = obj(
            """
            {
              "contents": {
                "singleColumnMusicWatchNextResultsRenderer": {
                  "tabbedRenderer": {
                    "watchNextTabbedResultsRenderer": {
                      "tabs": [{
                        "tabRenderer": {
                          "content": {
                            "musicQueueRenderer": {
                              "content": {
                                "playlistPanelRenderer": {
                                  "contents": [
                                    {
                                      "playlistPanelVideoWrapperRenderer": {
                                        "primaryRenderer": {
                                          "playlistPanelVideoRenderer": {
                                            "videoId": "vidVideo1",
                                            "title": {"runs": [{"text": "Pulse (Official Video)"}]},
                                            "longBylineText": {"runs": [{"text": "Kairo"}, {"text": " • 20M views"}]},
                                            "navigationEndpoint": {"watchEndpoint": {"watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_OMV"}}}}
                                          }
                                        },
                                        "counterpart": [{
                                          "counterpartRenderer": {
                                            "playlistPanelVideoRenderer": {
                                              "videoId": "vidAudio1",
                                              "title": {"runs": [{"text": "Pulse"}]},
                                              "lengthText": {"runs": [{"text": "3:40"}]},
                                              "longBylineText": {"runs": [
                                                {"text": "Kairo", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_kairo", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ARTIST"}}}}},
                                                {"text": " • "},
                                                {"text": "Voltage", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPREb_voltage", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ALBUM"}}}}}
                                              ]},
                                              "navigationEndpoint": {"watchEndpoint": {"watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_ATV"}}}}
                                            }
                                          }
                                        }]
                                      }
                                    },
                                    {
                                      "playlistPanelVideoRenderer": {
                                        "videoId": "vidNext2",
                                        "title": {"runs": [{"text": "Static"}]},
                                        "lengthText": {"runs": [{"text": "2:55"}]},
                                        "longBylineText": {"runs": [{"text": "Echo Drift"}]}
                                      }
                                    }
                                  ]
                                }
                              }
                            }
                          }
                        }
                      }]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )

        val radio = YtMusicParser.parseRadio(raw)
        assertEquals(listOf("vidAudio1", "vidNext2"), radio.map { it.videoId })
        assertEquals("Kairo", radio[0].artist)
        assertEquals(220, radio[0].durationSeconds)

        val links = assertNotNull(YtMusicParser.parseTrackLinks(raw, "vidAudio1"))
        assertEquals("MPREb_voltage", links.albumId)
        assertEquals("Voltage", links.albumName)
        assertEquals("UC_kairo", links.artistId)
        assertEquals("Kairo", links.artistName)
        assertNull(YtMusicParser.parseTrackLinks(raw, "missing"))
    }

    @Test
    fun parseTvAccountShelvesAndPlaylistSongsDecodeTvHtml5Responses() {
        val tvHome = obj(
            """
            {
              "contents": {
                "tvBrowseRenderer": {
                  "content": {
                    "tvSurfaceContentRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "shelfRenderer": {
                                "title": {"runs": [{"text": "Your Music Mixes"}]},
                                "content": {
                                  "horizontalListRenderer": {
                                    "items": [
                                      {
                                        "tileRenderer": {
                                          "contentType": "TILE_CONTENT_TYPE_PLAYLIST",
                                          "contentId": "PL_mix_1",
                                          "onSelectCommand": {"watchPlaylistEndpoint": {"playlistId": "PL_mix_1"}},
                                          "metadata": {
                                            "tileMetadataRenderer": {
                                              "title": {"simpleText": "My Mix 1"},
                                              "lines": [{"lineRenderer": {"items": [{"lineItemRenderer": {"text": {"simpleText": "50 songs"}}}]}}]
                                            }
                                          },
                                          "header": {
                                            "tileHeaderRenderer": {
                                              "thumbnail": {"thumbnails": [{"url": "//lh3.googleusercontent.com/mix1=w226-h226"}]}
                                            }
                                          }
                                        }
                                      },
                                      {
                                        "tvMusicVideoRenderer": {
                                          "primaryText": {"simpleText": "Velvet Sky"},
                                          "secondaryText": {"simpleText": "Aether"},
                                          "lengthText": {"simpleText": "3:15"},
                                          "navigationEndpoint": {"watchEndpoint": {"videoId": "tvVid1"}},
                                          "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/tvVid1/hqdefault.jpg"}]}
                                        }
                                      }
                                    ]
                                  }
                                }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )

        val shelves = YtMusicParser.parseTvAccountShelves(tvHome)
        assertEquals(1, shelves.size)
        assertEquals("Your Music Mixes", shelves[0].title)
        assertEquals(2, shelves[0].items.size)
        assertEquals("VLPL_mix_1", shelves[0].items[0].browseId)
        assertEquals(BrowseType.PLAYLIST, shelves[0].items[0].type)
        assertEquals("https://lh3.googleusercontent.com/mix1=w226-h226", shelves[0].items[0].thumbnailUrl)
        assertEquals("tvVid1", shelves[0].items[1].videoId)
        assertEquals(BrowseType.SONG, shelves[0].items[1].type)

        val tvPlaylist = obj(
            """
            {
              "contents": {
                "tvBrowseRenderer": {
                  "content": {
                    "tvSurfaceContentRenderer": {
                      "content": {
                        "gridRenderer": {
                          "items": [
                            {
                              "playlistVideoRenderer": {
                                "videoId": "liked1",
                                "title": {"simpleText": "Starfall"},
                                "shortBylineText": {"runs": [{"text": "Lyra", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_lyra"}}}]},
                                "lengthText": {"simpleText": "4:05"},
                                "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/liked1/hqdefault.jpg"}]}
                              }
                            }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val songs = YtMusicParser.parseTvPlaylistSongs(tvPlaylist)
        assertEquals(1, songs.size)
        assertEquals("liked1", songs.single().videoId)
        assertEquals("Lyra", songs.single().artist)
        assertEquals("UC_lyra", songs.single().artistId)
        assertEquals(245, songs.single().durationSeconds)
    }

    @Test
    fun artworkAtRewritesGoogleUrlsCleanly() {
        val song = Song(
            videoId = "abc12345678",
            title = "Test",
            artist = "Artist",
            thumbnailUrl = "https://lh3.googleusercontent.com/cover=w120-h120-l90-rj",
        )
        assertEquals(
            "https://lh3.googleusercontent.com/cover=w544-h544-l90-rj",
            song.artworkAt(544),
        )
        assertEquals(
            "https://yt3.ggpht.com/avatar=s320",
            "https://yt3.ggpht.com/avatar=s68".artworkAt(320),
        )
        assertEquals(
            "https://i.ytimg.com/vi/abc12345678/hqdefault.jpg",
            "https://i.ytimg.com/vi/abc12345678/hqdefault.jpg".artworkAt(544),
        )
    }

    private fun assertIsTopTrack(result: SearchResult): SearchResult.TopTrack {
        assertTrue(result is SearchResult.TopTrack, "Expected TopTrack, got $result")
        return result
    }
}
