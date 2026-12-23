/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoHomeFeedTest {
    @Test fun labelsAndArtworkComeFromTheTvFeed() {
        val batch = assertNotNull(VideoHomeFeed.decode("""
            {"responseContext":{"visitorData":"fixture"},
             "contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{
                "sectionListRenderer":{"contents":[${row("Trending", "00000000001")},
                    {"searchBarRenderer":{}},${row("Recommended", "00000000002")}],
                    "continuations":[{"nextContinuationData":{"continuation":"next"}}]}
             }}}}}}
        """.trimIndent()))
        assertEquals(listOf("Trending", "Recommended"), batch.rows.map { it.title })
        assertEquals(VideoHomeFeed.Cursor("next", "fixture"), batch.next)
        val card = batch.rows.first().cards.single()
        assertEquals("Test video", card.title)
        assertEquals("Test channel", card.author)
        assertEquals("12:34", card.duration)
        assertEquals("https://i.ytimg.com/vi/00000000001/hqdefault.jpg", card.art)
    }

    @Test fun avatarLockupShelfTitlesOptimalThumbnailsAndCustomQueryArtArePreserved() {
        val customArt = "https://i.ytimg.com/vi/kNUMeRE0J-Y/hq720_custom_1.jpg?sqp=COSCrdkG&rs=AOn4CLC4rtCC"
        val batch = assertNotNull(VideoHomeFeed.decode("""
            {"responseContext":{"visitorData":"v1"},
             "contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{
                "sectionListRenderer":{"contents":[
                  {"shelfRenderer":{
                    "headerRenderer":{"shelfHeaderRenderer":{"avatarLockup":{"avatarLockupRenderer":{"title":{"runs":[{"text":"Live Now"}]}}}}},
                    "content":{"horizontalListRenderer":{
                      "items":[{"tileRenderer":{
                        "contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"kNUMeRE0J-Y",
                        "onSelectCommand":{"watchEndpoint":{"videoId":"kNUMeRE0J-Y"}},
                        "onLongPressCommand":{"showMenuCommand":{"menu":{"menuRenderer":{"items":[
                          {"menuNavigationItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"UC1234567890"}}}}
                        ]}}}},
                        "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Custom Thumb Video"},
                          "lines":[{"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"Creator"}}}]}},
                                   {"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"114K views"}}}]}}]}},
                        "header":{"tileHeaderRenderer":{
                          "thumbnail":{"thumbnails":[
                            {"url":"https://i.ytimg.com/vi/kNUMeRE0J-Y/default.jpg","width":120,"height":90},
                            {"url":"https://i.ytimg.com/vi/kNUMeRE0J-Y/mqdefault.jpg","width":320,"height":180},
                            {"url":"https://i.ytimg.com/vi/kNUMeRE0J-Y/hqdefault.jpg","width":480,"height":360},
                            {"url":"$customArt","width":640,"height":360}
                          ]},
                          "thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"text":{"runs":[{"text":"LIVE"}]},"style":"LIVE"}}]}}
                      }}],
                      "continuations":[{"nextContinuationData":{"continuation":"row-next-only"}}]
                    }}
                  }},
                  {"shelfRenderer":{
                    "headerRenderer":{"shelfHeaderRenderer":{"title":{"runs":[{"text":"Top Channels"}]}}},
                    "content":{"horizontalListRenderer":{"items":[{"tileRenderer":{
                      "contentType":"TILE_CONTENT_TYPE_CHANNEL","contentId":"UCabcdefghij",
                      "onSelectCommand":{"browseEndpoint":{"browseId":"UCabcdefghij"}},
                      "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Channel Name"}}},
                      "header":{"tileHeaderRenderer":{"thumbnail":{"thumbnails":[{"url":"//yt3.googleusercontent.com/avatar123"}]}}}
                    }}]}}
                  }}
                ]}
             }}}}}}
        """.trimIndent()))
        assertEquals(listOf("Live Now", "Top Channels"), batch.rows.map { it.title })
        // Horizontal shelf continuation must stay on the row and never leak into vertical section paging.
        assertNull(batch.next)
        assertEquals(VideoHomeFeed.Cursor("row-next-only", "v1"), batch.rows[0].next)
        val liveCard = batch.rows[0].cards.single()
        assertEquals(customArt, liveCard.art)
        assertTrue(liveCard.live)
        assertEquals("Creator", liveCard.author)
        assertEquals("114K views", liveCard.meta)
        assertEquals("/channel/UC1234567890", liveCard.channel)
        val channelCard = batch.rows[1].cards.single()
        assertEquals("https://yt3.googleusercontent.com/avatar123", channelCard.art)
        assertEquals("/channel/UCabcdefghij", channelCard.path)
    }

    @Test fun resumeProgressAndSecondaryMetadataLinesAreDecoded() {
        val batch = assertNotNull(VideoHomeFeed.decode("""
            {"responseContext":{"visitorData":"v3"},
             "contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{
                "sectionListRenderer":{"contents":[
                  {"shelfRenderer":{
                    "title":{"runs":[{"text":"Recommended"}]},
                    "content":{"horizontalListRenderer":{"items":[{"tileRenderer":{
                      "contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"00000000099",
                      "onSelectCommand":{"watchEndpoint":{"videoId":"00000000099"}},
                      "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Resumed Documentary"},
                        "lines":[
                          {"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"History Channel"}}}]}},
                          {"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"842K views"}}},{"lineItemRenderer":{"text":{"simpleText":"3 days ago"}}}]}}
                        ]}},
                      "header":{"tileHeaderRenderer":{
                        "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/00000000099/hqdefault.jpg"}]},
                        "thumbnailOverlays":[
                          {"thumbnailOverlayTimeStatusRenderer":{"text":{"simpleText":"42:10"}}},
                          {"thumbnailOverlayResumePlaybackRenderer":{"percentDurationWatched":64}}
                        ]}}
                    }}]}}
                  }}
                ]}
             }}}}}}
        """.trimIndent()))
        val card = batch.rows.single().cards.single()
        assertEquals("History Channel", card.author)
        assertEquals("842K views · 3 days ago", card.meta)
        assertEquals(64, card.percentWatched)
    }

    @Test fun horizontalRowContinuationAppendsInPlaceAndMarksShortsShelves() {
        val initial = assertNotNull(VideoHomeFeed.decode("""
            {"responseContext":{"visitorData":"v2"},
             "contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{
                "sectionListRenderer":{"contents":[
                  {"shelfRenderer":{
                    "tvhtml5ShelfRendererType":"TVHTML5_SHELF_RENDERER_TYPE_SHORTS",
                    "headerRenderer":{"shelfHeaderRenderer":{"avatarLockup":{"avatarLockupRenderer":{"title":{"runs":[{"text":"Shorts"}]}}}}},
                    "content":{"horizontalListRenderer":{
                      "items":[{"tileRenderer":{
                        "contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"00000000011",
                        "onSelectCommand":{"watchEndpoint":{"videoId":"00000000011"}},
                        "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"First Short"}}},
                        "header":{"tileHeaderRenderer":{"thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/00000000011/hqdefault.jpg"}]}}}
                      }}],
                      "continuations":[{"nextContinuationData":{"continuation":"shorts-row-2"}}]
                    }}
                  }},
                  ${row("Recommended", "00000000002")}
                ]}
             }}}}}}
        """.trimIndent()))
        val rowPage = assertNotNull(VideoHomeFeed.decodeRow("""
            {"continuationContents":{"horizontalListContinuation":{
              "items":[
                {"tileRenderer":{
                  "contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"00000000011",
                  "onSelectCommand":{"watchEndpoint":{"videoId":"00000000011"}},
                  "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"First Short"}}},
                  "header":{"tileHeaderRenderer":{"thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/00000000011/hqdefault.jpg"}]}}}
                }},
                {"tileRenderer":{
                  "contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"00000000012",
                  "onSelectCommand":{"watchEndpoint":{"videoId":"00000000012"}},
                  "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Second Short"}}},
                  "header":{"tileHeaderRenderer":{"thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/00000000012/hqdefault.jpg"}]}}}
                }}
              ]
            }}}
        """.trimIndent(), "v2", forceShorts = true))
        val catalog = MediaCatalog(music = false)
        val ticket = catalog.request
        catalog.beginVideoHome(ticket, "acct")
        assertTrue(catalog.receiveVideoHome(ticket, initial, finished = true))
        val shortsKey = catalog.current.cards.first { it.shelf == "Shorts" }.shelfKey
        assertEquals("/shorts/00000000011", catalog.current.cards.first { it.shelf == "Shorts" }.path)
        val pending = assertNotNull(catalog.beginVideoHomeRow(ticket, shortsKey))
        assertEquals(VideoHomeFeed.Cursor("shorts-row-2", "v2"), pending.first)
        assertTrue(pending.second)
        assertNull(catalog.beginVideoHomeRow(ticket, shortsKey))
        assertTrue(catalog.receiveVideoHomeRow(ticket, shortsKey, rowPage))
        assertEquals(listOf("Recommended", "Shorts", "Shorts"), catalog.current.cards.map { it.shelf })
        assertEquals(listOf("/shorts/00000000011", "/shorts/00000000012"),
            catalog.current.cards.filter { it.shelfKey == shortsKey }.map { it.path })
        assertNull(catalog.current.videoHomeRowNext[shortsKey])
    }

    @Test fun stableTvOrderAcrossPagesWithTheSameVideoInMultipleRows() {
        val first = assertNotNull(VideoHomeFeed.decode("""
            {"continuationContents":{"tvSurfaceContentContinuation":{"content":{"sectionListRenderer":{
                "contents":[${row("Live", "00000000001")},${row("For you", "00000000002")},
                    ${row("Trending", "00000000003")},${row("Recommended", "00000000001")}]
            }}}}}
        """.trimIndent()))
        val second = assertNotNull(VideoHomeFeed.decode("""
            {"continuationContents":{"sectionListContinuation":{
                "contents":[${row("Recently uploaded", "00000000004")},${row("From channels", "00000000005")}]
            }}}
        """.trimIndent()))
        val catalog = MediaCatalog(music = false)
        val ticket = catalog.request
        catalog.beginVideoHome(ticket, "account")
        assertTrue(catalog.receiveVideoHome(ticket, first, finished = false))
        assertTrue(catalog.receiveVideoHome(ticket, second, finished = true))
        assertEquals(listOf("Recommended", "Recently uploaded", "Trending", "Live", "For you", "From channels"),
            catalog.visibleCards.map { it.shelf })
        assertEquals(2, catalog.visibleCards.count { it.videoId == "00000000001" })
        assertEquals(6, catalog.visibleCards.map { it.catalogKey }.distinct().size)
    }

    @Test fun signedOutNudgeIsNotAnErrorAndBrowserCannotOverwriteHome() {
        val batch = assertNotNull(VideoHomeFeed.decode("""
            {"contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{
                "sectionListRenderer":{"contents":[{"feedNudgeRenderer":{}}]}
            }}}}}}
        """.trimIndent()))
        val catalog = MediaCatalog(music = false)
        val ticket = catalog.request
        catalog.beginVideoHome(ticket, "signed-out")
        catalog.receiveVideoHome(ticket, batch, finished = true)
        assertTrue(catalog.current.videoHomeSignIn)
        assertFalse(catalog.loading)
        assertFalse(catalog.apiProblem)
        assertFalse(catalog.receive(ticket, MediaPage(listOf(MediaTile("/watch?v=00000000001", "Other feed"))), false))
    }

    @Test fun backKeepsRowsAndAccountChangesDropThem() {
        val catalog = MediaCatalog(music = false)
        val original = catalog.request
        val card = MediaTile("/watch?v=00000000001", "Test video")
        val batch = VideoHomeFeed.Batch(listOf(VideoHomeFeed.Row("Live", listOf(card))))
        assertTrue(catalog.beginVideoHome(original, "a"))
        catalog.receiveVideoHome(original, batch, finished = true)
        catalog.select(catalog.current.cards.single())
        assertFalse(catalog.receiveVideoHome(original, batch, finished = true))
        assertTrue(catalog.back())
        assertFalse(catalog.beginVideoHome(catalog.request, "a"))
        assertEquals("Live", catalog.visibleCards.single().shelf)
        assertTrue(catalog.beginVideoHome(catalog.request, "b"))
        assertTrue(catalog.visibleCards.isEmpty())
    }

    @Test fun continuationFailureKeepsRowsAndRetryCursor() {
        val catalog = MediaCatalog(music = false)
        val ticket = catalog.request
        val cursor = VideoHomeFeed.Cursor("next", "fixture")
        val card = MediaTile("/watch?v=00000000001", "Test video")
        catalog.beginVideoHome(ticket, "a")
        catalog.receiveVideoHome(ticket, VideoHomeFeed.Batch(listOf(VideoHomeFeed.Row("Live", listOf(card))), cursor), finished = false)
        catalog.receiveVideoHome(ticket, null, finished = true)
        assertEquals("Live", catalog.visibleCards.single().shelf)
        assertTrue(catalog.apiProblem)
        catalog.retryApi()
        assertTrue(catalog.beginVideoHome(catalog.request, "a"))
        assertEquals(cursor, catalog.current.videoHomeNext)
    }

    @Test fun decodeSearchHandlesSectionListAndItemSectionRenderers() {
        val json = """
            {
              "responseContext": {"visitorData": "search-v1"},
              "contents": {
                "sectionListRenderer": {
                  "contents": [
                    {
                      "itemSectionRenderer": {
                        "contents": [
                          {
                            "videoRenderer": {
                              "videoId": "abc12345678",
                              "title": {"runs": [{"text": "Kotlin Coroutines Deep Dive"}]},
                              "ownerText": {"runs": [{"text": "JetBrains", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCjetbrains01"}}}]},
                              "lengthText": {"simpleText": "45:12"},
                              "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/abc12345678/hqdefault.jpg"}]}
                            }
                          }
                        ]
                      }
                    }
                  ],
                  "continuations": [{"nextContinuationData": {"continuation": "search-next"}}]
                }
              }
            }
        """.trimIndent()
        val batch = assertNotNull(VideoHomeFeed.decodeSearch(json))
        assertEquals(VideoHomeFeed.Cursor("search-next", "search-v1"), batch.next)
        val card = batch.rows.single().cards.single()
        assertEquals("/watch?v=abc12345678", card.path)
        assertEquals("Kotlin Coroutines Deep Dive", card.title)
        assertEquals("JetBrains", card.author)
        assertEquals("45:12", card.duration)
    }

    @Test fun decodeVideoMetadataExtractsLiveChatKeyAndChannelInfo() {
        val json = """
            {
              "contents": {
                "singleColumnWatchNextResults": {
                  "conversationBar": {
                    "liveChatRenderer": {
                      "continuations": [
                        {"reloadContinuationData": {"continuation": "live-chat-token-xyz"}}
                      ]
                    }
                  },
                  "results": {
                    "results": {
                      "contents": [{
                        "itemSectionRenderer": {
                          "contents": [{
                            "videoMetadataRenderer": {
                              "title": {"runs": [{"text": "24/7 Space Station Live"}]},
                              "owner": {
                                "videoOwnerRenderer": {
                                  "title": {"runs": [{"text": "NASA Live"}]},
                                  "navigationEndpoint": {"browseEndpoint": {"browseId": "UCNASA12345"}}
                                }
                              },
                              "viewCount": {
                                "videoViewCountRenderer": {"isLive": true}
                              }
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val meta = assertNotNull(VideoHomeFeed.decodeVideoMetadata("liv00000001", json))
        assertEquals("liv00000001", meta.videoId)
        assertEquals("24/7 Space Station Live", meta.title)
        assertEquals("NASA Live", meta.author)
        assertEquals("UCNASA12345", meta.channelId)
        assertEquals("live-chat-token-xyz", meta.liveChatKey)
        assertTrue(meta.isLive)
    }

    @Test fun decodeSupportsSecondaryNavAndPlaylistVideoListRenderers() {
        val json = """
            {
              "contents": {
                "tvBrowseRenderer": {
                  "content": {
                    "tvSecondaryNavRenderer": {
                      "sections": [{
                        "tvSecondaryNavSectionRenderer": {
                          "tabs": [{
                            "tabRenderer": {
                              "selected": true,
                              "content": {
                                "tvSurfaceContentRenderer": {
                                  "content": {
                                    "sectionListRenderer": {
                                      "contents": [{
                                        "playlistVideoListRenderer": {
                                          "contents": [{
                                            "playlistVideoRenderer": {
                                              "videoId": "plv00000001",
                                              "title": {"runs": [{"text": "Playlist Track 1"}]},
                                              "shortBylineText": {"runs": [{"text": "Channel One"}]},
                                              "lengthText": {"simpleText": "5:00"},
                                              "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/plv00000001/hqdefault.jpg"}]}
                                            }
                                          }]
                                        }
                                      }]
                                    }
                                  }
                                }
                              }
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val batch = assertNotNull(VideoHomeFeed.decode(json))
        val card = batch.rows.single().cards.single()
        assertEquals("/watch?v=plv00000001", card.path)
        assertEquals("Playlist Track 1", card.title)
        assertEquals("Channel One", card.author)
    }

    private fun row(title: String, id: String) = """
        {"shelfRenderer":{"title":{"runs":[{"text":"$title"}]},
          "content":{"horizontalListRenderer":{"items":[{"tileRenderer":{
            "contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"$id",
            "onSelectCommand":{"watchEndpoint":{"videoId":"$id"}},
            "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Test video"},
                "lines":[{"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"Test channel"}}}]}}]}},
            "header":{"tileHeaderRenderer":{"thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/$id/hqdefault.jpg"}]},
                "thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"text":{"simpleText":"12:34"}}}]}}
          }}]}}}}
    """.trimIndent()
}
