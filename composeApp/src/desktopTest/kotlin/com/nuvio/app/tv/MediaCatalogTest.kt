/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.tv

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

    @Test fun noResultsOrAccountPageRestoresOriginalAndLoadingMoreKeepsCards() {
        val page = MediaCatalog(false)
        page.receive(0, feed, false)
        page.more()
        assertFalse(page.receive(page.request,feed,true))
        page.expired(page.request,true)
        assertEquals(feed.cards,page.current.cards)
        assertTrue(page.end)
        page.tab("Subscriptions")
        page.expired(page.request,false)
        assertTrue(page.web)
        page.tab("Home")
        page.receive(page.request, MediaPage(web=true), false)
        assertTrue(page.web)
        assertTrue(page.back())
        assertFalse(page.web)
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

    @Test fun returningToCachedCardsKeepsTheSearchAndItsViewport() {
        val model = MediaCatalog(false)
        val home = model.current
        model.term = "concerts"
        model.submit()
        val results = model.current
        model.receive(model.request, feed, false)
        results.index = 1
        results.offset = 18
        model.original()
        assertTrue(model.canReturnToCards)
        model.returnToCards()
        assertFalse(model.web)
        assertSame(results, model.current)
        assertEquals(feed.cards, model.current.cards)
        assertEquals(1, model.current.index)
        assertEquals(18, model.current.offset)
        assertTrue(model.back())
        assertSame(home, model.current)

        model.tab("Subscriptions")
        model.expired(model.request, false)
        assertFalse(model.canReturnToCards)
        model.returnToCards()
        assertTrue(model.web)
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

    @Test fun cachedShortsAloneCannotOfferReturnToCardsWhileHidden() {
        val model = MediaCatalog(false)
        val short = MediaTile("/shorts/abcdefghijk", "Short")
        model.receive(model.request, MediaPage(listOf(short)), false)
        model.original()
        assertTrue(model.canReturnToCards)
        model.setHideShorts(true)
        assertTrue(model.visibleCards.isEmpty())
        assertFalse(model.canReturnToCards)
        model.returnToCards()
        assertTrue(model.web)
        model.setHideShorts(false)
        assertTrue(model.canReturnToCards)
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
        assertEquals(3, mediaGridColumns(800f, music = false, preferred = 0))
        assertEquals(5, mediaGridColumns(800f, music = false, preferred = 5))
        assertEquals(4, mediaGridColumns(600f, music = false, preferred = 5))
        assertEquals(4, mediaGridColumns(800f, music = true, preferred = 5))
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
