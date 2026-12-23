/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.*
import com.nuvio.app.core.ui.NuvioTheme
import kotlinx.coroutines.*

import kotlin.test.*

class MediaCatalogTest {
    @Test fun repeatedPlaylistTracksKeepTheirOccurrenceInTheMusicQueue() {
        val model = MediaCatalog(true)
        val first = video.copy(playlistItemId = "first")
        val second = video.copy(playlistItemId = "second")
        model.receiveApi(model.request, YouTubeCatalog.Result(listOf(first, second)), false)
        model.select(first)
        assertEquals(listOf(first, second), model.musicQueue)
        assertEquals(second, model.neighbour(1))
        model.move(1)
        assertEquals(second, model.playing)
        assertEquals(first, model.neighbour(-1))
    }
    @Test fun failedContinuationRetriesWithoutDiscardingCardsOrToken() {
        val model = MediaCatalog(false)
        model.receiveApi(model.request, YouTubeCatalog.Result(listOf(video), "next"), false)
        model.more()
        val failed = model.request
        model.receiveApi(failed, null, true)
        assertEquals(listOf(video), model.current.cards)
        assertEquals("next", model.apiNext)
        assertTrue(model.apiProblem)
        model.retryApi()
        assertTrue(model.append)
        assertTrue(model.loading)
        assertEquals(failed + 1, model.request)
        model.receiveApi(failed, YouTubeCatalog.Result(listOf(list)), true)
        assertEquals(listOf(video), model.current.cards)
        model.receiveApi(model.request, YouTubeCatalog.Result(listOf(list)), true)
        assertEquals(listOf(video, list), model.current.cards)
    }
    private val video = MediaTile("/watch?v=abcdefghijk", "Demo")
    private val list = MediaTile("/playlist?list=PL123", "Concerts")
    private val feed = MediaPage(listOf(video, list))

    @Test fun videoGridLoadsNearTheEndOnceAndKeepsItsPosition() = runBlocking {
        withContext(Dispatchers.Main) {
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            val room = MediaDesk.Room("paging-fixture", false, false)
            val model = room.catalog
            fun batch(start: Int) = List(40) {
                val id = (start + it).toString().padStart(11, '0')
                MediaTile("/watch?v=$id", "Video $id")
            }
            model.receive(0, MediaPage(batch(0)), false)
            val scene = ImageComposeScene(900, 500, Density(1f)) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTvSurface provides TvSurface()) {
                    NuvioTheme(darkTheme = true) { MediaGrid(room) }
                }
            }
            fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
            suspend fun settle() = repeat(10) { scene.render(System.nanoTime()).close(); delay(16) }
            try {
                settle()
                assertEquals(0, model.request)
                val grid = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
                    .first { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null }
                assertTrue(grid.config[SemanticsActions.ScrollToIndex].action?.invoke(36) == true)
                settle()
                assertEquals(1, model.request)
                settle()
                assertEquals(1, model.request)
                assertTrue(model.receive(1, MediaPage(batch(40)), true))
                settle()
                assertEquals(80, model.current.cards.size)
                assertEquals(1, model.request)
            } finally {
                scene.close()
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    @Test fun safeLinksAndArtworkOnly() {
        val response = """{"cards":[
            {"path":"/watch?v=abcdefghijk","title":"Demo","art":"https://i.ytimg.com/vi/abcdefghijk/default.jpg"},
            {"path":"/watch?v=abcdefghijk","title":"Duplicate"},
            {"path":"/browse/MPRE123","title":"Album","art":"https://i.ytimg.com.example.org/image"},
            {"path":"//example.org/","title":"External"},
            {"path":"/watch?v=abcdefghijk&token=hidden","title":"Extra parameters"},
            {"path":"file:///private","title":"Local"}]}"""
        val tiles = assertNotNull(MediaLinks.decode(response)).cards
        assertEquals(listOf("Demo", "Album"), tiles.map { it.title })
        assertTrue(tiles.first().art.isNotEmpty())
        assertTrue(tiles.last().art.isEmpty())
        assertNull(MediaLinks.decode("{"))
        assertTrue(assertNotNull(MediaLinks.decode("""{"web":true}""")).web)
    }

    @Test fun shelfLabelsAreBoundedAndSafe() {
        val tile = assertNotNull(MediaLinks.safeTile(MediaTile(
            "/watch?v=abcdefghijk", "Video", shelf = "\u202e" + "A".repeat(120)
        )))
        assertEquals("A".repeat(100), tile.shelf)
    }

    @Test fun providerAndQueryStaySeparate() {
        assertEquals("/search?q=Bj%C3%B6rk+%26+live", MediaLinks.search(true," Björk & live "))
        assertEquals("/results?search_query=A%2FB", MediaLinks.search(false,"A/B"))
        assertNull(MediaLinks.search(false,"  "))
    }

    @Test fun upcomingMetadataUsesOnlySafeChannelIdentities() {
        val response = """{"cards":[
            {"path":"/watch?v=abcdefghijk","title":"Premiere","upcoming":true,"channel":"/@Example"},
            {"path":"/watch?v=zyxwvutsrqp","title":"Other","channel":"https://example.org/@Example"}]}
        """.trim()
        val cards = assertNotNull(MediaLinks.decode(response)).cards
        assertTrue(cards.first().upcoming)
        assertEquals("/@Example", cards.first().channel)
        assertEquals("", cards.last().channel)
    }

    @Test fun folderToVideoAndBackKeepsOrderAndRejectsObsoleteResults() {
        val page = MediaCatalog(true)
        page.receive(0, feed, false)
        page.current.index = 4
        page.select(list)
        assertFalse(page.web)
        assertFalse(page.receive(0,feed,false))
        page.receive(1, feed, false)
        page.select(video)
        assertTrue(page.web)
        assertTrue(page.back())
        assertEquals(list.path, page.current.path)
        assertEquals(video.path, page.current.selected)
        assertTrue(page.back())
        assertEquals(4, page.current.index)
        assertFalse(page.back())
        page.expired(1,false)
        assertFalse(page.web)
    }

    @Test fun unavailablePagesKeepNativeRetryAndAnEmptyAppendKeepsCards() {
        val page = MediaCatalog(false)
        page.receive(0, feed, false)
        page.more()
        assertFalse(page.receive(page.request,feed,true))
        page.expired(page.request,true)
        assertEquals(feed.cards,page.current.cards)
        assertTrue(page.end)
        page.tab("Subscriptions")
        page.expired(page.request,false)
        assertFalse(page.web)
        assertTrue(page.apiProblem)
        page.tab("Home")
        page.receive(page.request, MediaPage(web=true), false)
        assertFalse(page.web)
        assertTrue(page.apiProblem)
        page.retryApi()
        assertTrue(page.loading)
        assertFalse(page.apiProblem)
    }

    @Test fun aShortHomeRefreshCannotDropASelectionFromTheSecondPage() {
        val model = MediaCatalog(false)
        model.receive(0, MediaPage(listOf(list)), false)
        model.more()
        assertTrue(model.receive(model.request, feed, true))
        model.select(video)
        assertTrue(model.back())
        assertTrue(model.receive(model.request, MediaPage(listOf(list)), false))
        assertEquals(listOf(list, video), model.current.cards)
    }

    @Test fun aFailedRefreshKeepsTheSearchAndItsViewport() {
        val model = MediaCatalog(false)
        val home = model.current
        model.term = "concerts"
        model.submit()
        val results = model.current
        model.receive(model.request, feed, false)
        results.index = 1
        results.offset = 18
        model.expired(model.request, false)
        assertTrue(model.apiProblem)
        assertFalse(model.web)
        assertSame(results, model.current)
        assertEquals(feed.cards, model.current.cards)
        assertEquals(1, model.current.index)
        assertEquals(18, model.current.offset)
        assertTrue(model.back())
        assertSame(home, model.current)

        model.tab("Subscriptions")
        model.expired(model.request, false)
        assertFalse(model.web)
        assertTrue(model.apiProblem)
    }

    @Test fun hidingShortsFiltersOnlyNativeVideoBrowsingWithoutDroppingCachedCards() {
        val short = MediaTile("/shorts/abcdefghijk", "Short")
        val cards = listOf(short, video)
        val model = MediaCatalog(false)
        model.receive(model.request, MediaPage(cards), false)
        model.setHideShorts(true)
        assertFalse("Shorts" in model.tabs)
        assertEquals(listOf(video), model.visibleCards)
        model.select(short)
        assertFalse(model.web)
        model.setHideShorts(false)
        assertEquals(cards, model.visibleCards)
        model.tab("Shorts")
        model.setHideShorts(true)
        assertEquals("Home", model.current.label)

        val music = MediaCatalog(true)
        music.receive(music.request, MediaPage(cards), false)
        music.setHideShorts(true)
        assertEquals(cards, music.visibleCards)
    }

    @Test fun videoNavigationSkipsHiddenShortsInBothDirections() {
        val first = MediaTile("/watch?v=aaaaaaaaaaa", "First")
        val short = MediaTile("/shorts/bbbbbbbbbbb", "Short")
        val last = MediaTile("/watch?v=ccccccccccc", "Last")
        val model = MediaCatalog(false)
        model.receive(model.request, MediaPage(listOf(first, short, last)), false)
        model.select(first)
        assertEquals(short, model.neighbour(1))

        model.setHideShorts(true)
        model.move(1)
        assertEquals(last, model.playing)
        model.move(-1)
        assertEquals(first, model.playing)

        model.setHideShorts(false)
        assertEquals(short, model.neighbour(1))
    }

    @Test fun videoColumnPreferenceFitsTheWindowAndDoesNotAffectMusic() {
        assertEquals(listOf(3, 4, 5), nuTubeColumnChoices)
        assertEquals(5, NuTubeBrowseOptions().columns)
        assertEquals(3, mediaGridColumns(800f, music = false, preferred = 0))
        assertEquals(5, mediaGridColumns(800f, music = false, preferred = 5))
        assertEquals(4, mediaGridColumns(600f, music = false, preferred = 5))
        assertEquals(4, mediaGridColumns(800f, music = true, preferred = 5))
    }

    @Test fun videoTabsMatchTheTenTvInnertubeTabs() {
        assertEquals(
            listOf("Home", "Subscriptions", "History", "Playlists", "Live", "Music", "Gaming", "News", "Sports", "Shorts"),
            MediaLinks.videos.keys.toList(),
        )
        MediaLinks.videos.values.forEach { path ->
            assertNotNull(MediaLinks.tvBrowseIdFor(path), "Missing TV browseId for $path")
        }
        assertEquals("FEplaylist_aggregation", MediaLinks.tvBrowseIdFor("/feed/playlists"))
        assertEquals("FEtopics_live", MediaLinks.tvBrowseIdFor("/live"))
    }

    @Test fun homeRowCardWidthRespectsColumnsAndInfoLineDeduplicatesChannel() {
        val three = mediaHomeRowCardWidth(1172f, 648f, music = false, preferred = 3)
        val four = mediaHomeRowCardWidth(1172f, 648f, music = false, preferred = 4)
        val five = mediaHomeRowCardWidth(1172f, 648f, music = false, preferred = 5)
        assertTrue(three > four && four > five, "Expected 3 > 4 > 5 cols: $three, $four, $five")
        val auto = mediaHomeRowCardWidth(1172f, 648f, music = false, preferred = 0)
        assertTrue(auto.value in 280f..340f, "Expected auto row width in 280..340dp, got $auto")
        assertEquals(
            mediaHomeRowCardWidth(1172f, 648f, music = true, preferred = 0),
            mediaHomeRowCardWidth(1172f, 648f, music = true, preferred = 3),
        )
        val info = buildCardInfoLine("Veritasium · @veritasium", "Veritasium · 2.4M views · 2 days ago").text
        assertEquals("Veritasium   2.4M views  ·  2 days ago", info)
    }

    @Test fun captureNuTubeHomeLayoutScreenshot() = runBlocking {
        val outPath = System.getenv("NUVIO_NUTUBE_LAYOUT_SCREENSHOT")?.takeIf(String::isNotBlank) ?: return@runBlocking
        withContext(Dispatchers.Main) {
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            val surface = TvSurface()
            val room = MediaDesk.Room("nutube-layout-capture", music = false, background = false)
            val model = room.catalog

            fun thumbDataUrl(w: Int, h: Int, topArgb: Int, bottomArgb: Int, accentArgb: Int): String {
                val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                val g = img.createGraphics()
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                g.paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(topArgb, true), w.toFloat(), h.toFloat(), java.awt.Color(bottomArgb, true))
                g.fillRect(0, 0, w, h)
                g.color = java.awt.Color(accentArgb, true)
                val r = (minOf(w, h) * 0.24f).toInt()
                g.fillOval((w * 0.72f - r).toInt(), (h * 0.36f - r).toInt(), r * 2, r * 2)
                g.color = java.awt.Color(0x33FFFFFF, true)
                g.fillRect((w * 0.08f).toInt(), (h * 0.72f).toInt(), (w * 0.45f).toInt(), (h * 0.06f).toInt())
                g.dispose()
                val out = java.io.ByteArrayOutputStream()
                javax.imageio.ImageIO.write(img, "png", out)
                return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(out.toByteArray())
            }

            val recRow = VideoHomeFeed.Row(
                title = "Recommended",
                cards = listOf(
                    MediaTile("/watch?v=rec00000001", "Inside the Largest Fusion Reactor Ever Built", "Veritasium", "24:18",
                        thumbDataUrl(320, 180, 0xFF1A2A44.toInt(), 0xFF0D1422.toInt(), 0xFF38BDF8.toInt()),
                        meta = "2.4M views · 2 days ago", percentWatched = 42),
                    MediaTile("/watch?v=rec00000002", "Building a Quiet Mini-ITX Linux Workstation", "Optimum", "16:45",
                        thumbDataUrl(320, 180, 0xFF282036.toInt(), 0xFF14101C.toInt(), 0xFFA78BFA.toInt()),
                        meta = "618K views · 5 days ago"),
                    MediaTile("/watch?v=rec00000003", "Why Modern Displays Look So Good at 240Hz", "Monitor Unboxed", "19:02",
                        thumbDataUrl(320, 180, 0xFF1A342B.toInt(), 0xFF0E1D18.toInt(), 0xFF34D399.toInt()),
                        meta = "390K views · 1 week ago", percentWatched = 78),
                    MediaTile("/watch?v=rec00000004", "48 Hours Crossing the Alps by Sleeper Train", "DownieLive", "31:50",
                        thumbDataUrl(320, 180, 0xFF3A2418.toInt(), 0xFF1E130D.toInt(), 0xFFFB923C.toInt()),
                        meta = "1.1M views · 3 days ago"),
                    MediaTile("/watch?v=rec00000005", "Restoring a 1978 Analog Synthesizer From Scratch", "Hainbach", "27:11",
                        thumbDataUrl(320, 180, 0xFF35192A.toInt(), 0xFF1C0E17.toInt(), 0xFFF472B6.toInt()),
                        meta = "215K views · 4 days ago"),
                ),
            )
            val liveRow = VideoHomeFeed.Row(
                title = "Live Now",
                cards = listOf(
                    MediaTile("/watch?v=liv00000001", "Earth From Space — ISS Live HD Feed", "NASA Live", "",
                        thumbDataUrl(320, 180, 0xFF0F243D.toInt(), 0xFF08101C.toInt(), 0xFF60A5FA.toInt()),
                        live = true, meta = "18.2K watching"),
                    MediaTile("/watch?v=liv00000002", "lofi hip hop radio — beats to study/relax to", "Lofi Girl", "",
                        thumbDataUrl(320, 180, 0xFF3B1F2B.toInt(), 0xFF1C0F16.toInt(), 0xFFF59E0B.toInt()),
                        live = true, meta = "34K watching"),
                    MediaTile("/watch?v=liv00000003", "24/7 World News & Weather Desk", "Sky News", "",
                        thumbDataUrl(320, 180, 0xFF2B181A.toInt(), 0xFF150B0D.toInt(), 0xFFEF4444.toInt()),
                        live = true, meta = "11.4K watching"),
                    MediaTile("/watch?v=liv00000004", "Tokyo Shibuya Crossing Live 4K Camera", "ANNnewsCH", "",
                        thumbDataUrl(320, 180, 0xFF162C34.toInt(), 0xFF0A161B.toInt(), 0xFF2DD4BF.toInt()),
                        live = true, meta = "6.8K watching"),
                    MediaTile("/watch?v=liv00000005", "Classical Piano Concert Hall Stream", "Stage+", "",
                        thumbDataUrl(320, 180, 0xFF2D2418.toInt(), 0xFF17120C.toInt(), 0xFFFBBF24.toInt()),
                        live = true, meta = "2.9K watching"),
                ),
            )
            val shortsRow = VideoHomeFeed.Row(
                title = "Shorts",
                shorts = true,
                cards = listOf(
                    MediaTile("/shorts/sht00000001", "This Acoustic Mirror Trick Is Unreal", "Physics Girl", "0:58",
                        thumbDataUrl(180, 320, 0xFF233554.toInt(), 0xFF10192A.toInt(), 0xFF38BDF8.toInt()),
                        meta = "4.2M views"),
                    MediaTile("/shorts/sht00000002", "1-Minute Espresso Dial-In Guide", "James Hoffmann", "0:49",
                        thumbDataUrl(180, 320, 0xFF3D2518.toInt(), 0xFF1E110B.toInt(), 0xFFF59E0B.toInt()),
                        meta = "1.7M views"),
                    MediaTile("/shorts/sht00000003", "How Mechanical Watches Keep Time", "Teddy Baldassarre", "0:54",
                        thumbDataUrl(180, 320, 0xFF1D3628.toInt(), 0xFF0E1B14.toInt(), 0xFF34D399.toInt()),
                        meta = "980K views"),
                    MediaTile("/shorts/sht00000004", "Machining Titanium at 12,000 RPM", "Titans of CNC", "0:44",
                        thumbDataUrl(180, 320, 0xFF33203C.toInt(), 0xFF19101E.toInt(), 0xFFC084FC.toInt()),
                        meta = "2.1M views"),
                    MediaTile("/shorts/sht00000005", "Macro Shot of a Snowflake Forming", "Slow Mo Guys", "0:59",
                        thumbDataUrl(180, 320, 0xFF15303F.toInt(), 0xFF091820.toInt(), 0xFF67E8F9.toInt()),
                        meta = "3.5M views"),
                ),
            )
            val trendingRow = VideoHomeFeed.Row(
                title = "Trending",
                cards = listOf(
                    MediaTile("/watch?v=trn00000001", "First Look: Next-Gen Handheld Console Teardown", "Dave2D", "14:08",
                        thumbDataUrl(320, 180, 0xFF1D2238.toInt(), 0xFF0D101C.toInt(), 0xFF818CF8.toInt()),
                        meta = "1.9M views · 14 hours ago"),
                    MediaTile("/watch?v=trn00000002", "Chef Attempts Classic French Omelette", "J. Kenji López-Alt", "11:22",
                        thumbDataUrl(320, 180, 0xFF3B2C16.toInt(), 0xFF1D160A.toInt(), 0xFFFACC15.toInt()),
                        meta = "870K views · 1 day ago"),
                    MediaTile("/watch?v=trn00000003", "Full Race Highlights — Monaco Night GP", "Motorsport", "18:35",
                        thumbDataUrl(320, 180, 0xFF3B151D.toInt(), 0xFF1B090D.toInt(), 0xFFF43F5E.toInt()),
                        meta = "3.1M views · 18 hours ago"),
                    MediaTile("/watch?v=trn00000004", "Inside a Floating Solar Farm in Japan", "B1M", "15:40",
                        thumbDataUrl(320, 180, 0xFF143238.toInt(), 0xFF0A191C.toInt(), 0xFF22D3EE.toInt()),
                        meta = "540K views · 2 days ago"),
                ),
            )

            assertTrue(model.beginVideoHome(model.request, "capture"))
            assertTrue(model.receiveVideoHome(model.request, VideoHomeFeed.Batch(listOf(recRow, liveRow, shortsRow, trendingRow)), finished = true))

            val scene = ImageComposeScene(width = 1280, height = 720, density = Density(1f)) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTvSurface provides surface) {
                    NuvioTheme(darkTheme = true) {
                        Column(
                            Modifier.fillMaxSize()
                                .background(androidx.compose.ui.graphics.Color(0xff0c0c0e))
                                .tvNavigation(true),
                        ) {
                            MediaToolbar(room, showClock = true) {}
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                MediaGrid(room, preferredColumns = 0)
                            }
                        }
                    }
                }
            }
            try {
                repeat(20) { scene.render(System.nanoTime()).close(); delay(20) }
                scene.sendPointerEvent(PointerEventType.Move, Offset(180f, 180f), type = androidx.compose.ui.input.pointer.PointerType.Mouse)
                repeat(15) { scene.render(System.nanoTime()).close(); delay(20) }
                val outFile = java.io.File(outPath)
                outFile.parentFile?.mkdirs()
                scene.render(System.nanoTime()).use { frame ->
                    frame.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.use { data ->
                        outFile.writeBytes(data.bytes)
                    } ?: error("Failed to encode PNG")
                }
                assertTrue(outFile.length() > 10_000L, "Screenshot too small: ${outFile.length()}")
            } finally {
                scene.close()
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    @Test fun nativeGridsSelectAndReturnInBothRooms() = runBlocking {
        withContext(Dispatchers.Main) {
            for (music in listOf(false, true)) {
                val owner = object : LifecycleOwner {
                    override val lifecycle = LifecycleRegistry.createUnsafe(this)
                }
                owner.lifecycle.currentState = Lifecycle.State.RESUMED
                val surface = TvSurface()
                val commands = mutableListOf<Int>()
                val room = MediaDesk.Room("isolated", music, false)
                val model = room.catalog
                val list = List(18) {
                    MediaTile("/watch?v=" + it.toString().padStart(11, '0'), "Video ${it + 1}", "Artist", "4:12")
                }
                assertTrue(model.receive(0, MediaPage(list), false))
                val scene = ImageComposeScene(width = 1100, height = 640, density = Density(1f)) {
                    CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTvSurface provides surface) {
                        NuvioTheme(darkTheme = true) {
                            Column(Modifier.fillMaxSize().tvNavigation(true)) {
                                val tile = model.playing
                                if (tile == null) {
                                    MediaToolbar(room) {}
                                    if (!model.web) MediaGrid(room)
                                } else {
                                    NowPlayingHeader(room, tile)
                                    Spacer(Modifier.weight(1f))
                                    PlaybackBar(OnlineStatus(tile.videoId!!, true, 1, 45, 252, false, 0),
                                        false, model.neighbour(-1) != null, model.neighbour(1) != null,
                                        model::move) { commands.add(it) }
                                }
                            }
                        }
                    }
                }
                try {
                    suspend fun settle() = repeat(8) { scene.render(System.nanoTime()).close(); delay(16) }
                    settle()
                    val point = Offset(115f, 184f)
                    scene.sendPointerEvent(PointerEventType.Press, point)
                    scene.sendPointerEvent(PointerEventType.Release, point)
                    settle()
                    assertTrue(model.web)
                    assertEquals(list.first().path, model.current.path)
                    suspend fun click(x: Float) {
                        val target = Offset(x, 608f)
                        scene.sendPointerEvent(PointerEventType.Press, target)
                        scene.sendPointerEvent(PointerEventType.Release, target)
                        settle()
                    }
                    click(132f)
                    click(84f)
                    click(180f)
                    click(1064f)
                    assertEquals(listOf(121, 122, 123, 124), commands)
                    click(228f)
                    assertEquals(list[1], model.playing)
                    room.goBack()
                    settle()
                    assertFalse(model.web)
                    assertFalse(model.canReturn)
                    assertEquals(list[1].path, model.current.selected)
                    assertEquals(list, model.current.cards)
                } finally {
                    scene.close()
                    owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                }
            }
        }
    }
}
