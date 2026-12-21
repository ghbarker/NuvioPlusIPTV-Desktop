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
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.*
import com.nuvio.app.core.ui.NuvioTheme
import kotlinx.coroutines.*

import kotlin.test.*

class MediaCatalogTest {
    private val video = MediaTile("/watch?v=abcdefghijk", "Demo")
    private val list = MediaTile("/playlist?list=PL123", "Concerts")
    private val feed = MediaPage(listOf(video, list))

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

    @Test fun providerAndQueryStaySeparate() {
        assertEquals("/search?q=Bj%C3%B6rk+%26+live", MediaLinks.search(true," Björk & live "))
        assertEquals("/results?search_query=A%2FB", MediaLinks.search(false,"A/B"))
        assertNull(MediaLinks.search(false,"  "))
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
