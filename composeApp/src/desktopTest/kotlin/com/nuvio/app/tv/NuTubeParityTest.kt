/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import java.nio.file.Files
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.*

class NuTubeParityTest {
    private val first = MediaTile("/watch?v=12345678901", "First")
    private val second = MediaTile("/watch?v=abcdefghijk", "Second")
    private val live = MediaTile("/watch?v=zyxwvutsrqp", "Live", live = true)

    @OptIn(ExperimentalPathApi::class)
    private fun withStores(test: (store: (String) -> DesktopStorage.Store) -> Unit) {
        val folder = Files.createTempDirectory("nutube-test")
        try {
            test { name -> DesktopStorage.Store(name, folder.resolve("$name.properties")) }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun reopeningHistoryRestoresProgressOnlyForTheOriginalProfile() = withStores { store ->
        val history = NuTubeHistory(store("one"))
        history.record(first, position = 60, duration = 120)
        history.record(second, position = 3, duration = 100)
        history.record(live, position = 40, duration = 300)

        val reopened = NuTubeHistory(store("one"))
        assertEquals(60, reopened.resume(first))
        assertEquals(3, reopened.resume(second))
        assertEquals(0, reopened.resume(live))
        val row = reopened.continueWatching.value.single()
        assertEquals(first, row.tile)
        assertEquals(50, row.percent)
        assertEquals("https://i.ytimg.com/vi/12345678901/hqdefault.jpg", row.artwork)
        assertEquals(0, NuTubeHistory(store("two")).resume(first))
        assertTrue(NuTubeHistory(store("two")).continueWatching.value.isEmpty())
    }

    @Test fun finishedAndRemovedItemsDoNotOfferResume() = withStores { store ->
        val history = NuTubeHistory(store("one"))
        history.record(first, position = 179, duration = 200)
        assertEquals(179, history.resume(first))
        history.record(first, position = 180, duration = 200)
        assertEquals(0, history.resume(first))
        assertTrue(history.continueWatching.value.isEmpty())
        assertEquals(90, history.entries.value.single().percent)
        history.record(second, position = 33, duration = 120)
        history.remove(second)
        assertEquals(0, NuTubeHistory(store("one")).resume(second))
    }

    @Test fun movingTabsUpdatesTheirDisplayedOrderWithoutChangingVisibility() = withStores { store ->
        val settings = NuTubeSettings(store("tabs"))
        val catalog = MediaCatalog(false)
        catalog.configureVideoTabs(settings, hideShorts = false)
        val initial = catalog.tabs.keys.toList()
        settings.moveTab("Subscriptions", -1)
        catalog.configureVideoTabs(settings, hideShorts = false)
        assertEquals(listOf("Subscriptions", "Home") + initial.drop(2), catalog.tabs.keys.toList())

        val reopened = MediaCatalog(false)
        reopened.configureVideoTabs(NuTubeSettings(store("tabs")), hideShorts = false)
        assertEquals(catalog.tabs.keys.toList(), reopened.tabs.keys.toList())
    }

    @Test fun tabVisibilityOrderAndLastChoicePersistWithAUsableFallback() = withStores { store ->
        val settings = NuTubeSettings(store("one"))
        settings.moveTab("Subscriptions", -1)
        settings.setTabVisible("Shorts", false, hideShorts = false)
        val catalog = MediaCatalog(false)
        catalog.configureVideoTabs(settings, hideShorts = false)
        assertEquals("Subscriptions", catalog.current.label)
        assertEquals("Subscriptions", catalog.tabs.keys.first())
        assertFalse("Shorts" in catalog.tabs)
        catalog.tab("History")

        val reopened = NuTubeSettings(store("one"))
        assertEquals("History", reopened.initialTab(false))
        assertEquals("Home", NuTubeSettings(store("two")).initialTab(false))
        reopened.setRememberLastTab(false)
        assertEquals("Subscriptions", reopened.initialTab(false))
        reopened.order.forEach { reopened.setTabVisible(it, false, hideShorts = true) }
        assertEquals(1, reopened.visibleTabs(true).size)
    }

    @Test fun historyPlaybackBuildsTheStartForTheCurrentRequestAndCanRestart() {
        val catalog = MediaCatalog(false)
        catalog.playFromHistory(first)
        val original = catalog.request
        assertEquals("/player/12345678901/$original/42", catalog.playbackPath(42))
        catalog.restart()
        assertNotEquals(original, catalog.request)
        assertEquals("/player/12345678901/${catalog.request}/0", catalog.playbackPath(42))
        assertTrue(catalog.back())
        assertEquals("Home", catalog.current.label)
    }

    @Test fun rememberedTabDoesNotOverrideAPendingHomeResume() = withStores { store ->
        val settings = NuTubeSettings(store("one"))
        settings.remember("Subscriptions")
        settings.setTabVisible("Home", false, hideShorts = false)
        val catalog = MediaCatalog(false)
        catalog.playFromHistory(first)
        catalog.configureVideoTabs(settings, hideShorts = false)
        assertEquals(first, catalog.playing)
        assertTrue(catalog.back())
        assertEquals("Subscriptions", catalog.current.label)
    }

    @Test fun officialMusicRepeatsOneOrWrapsTheLoadedQueue() {
        val catalog = MediaCatalog(true)
        catalog.receive(0, MediaPage(listOf(first, second)), false)
        catalog.select(second)
        val ticket = catalog.request
        catalog.finishMusic(ticket, autoplay = false)
        assertEquals(ticket, catalog.request)

        catalog.cycleMusicRepeat()
        catalog.finishMusic(ticket, autoplay = false)
        assertEquals(first, catalog.playing)
        catalog.cycleMusicRepeat()
        val repeat = catalog.request
        catalog.finishMusic(repeat, autoplay = false)
        assertEquals(first, catalog.playing)
        assertNotEquals(repeat, catalog.request)
        assertEquals("/player/12345678901/${catalog.request}/0", catalog.playbackPath(0))
    }

    @Test fun naturalEndAdvancesPastLiveAndIgnoresObsoleteOrDuplicateSamples() {
        val catalog = MediaCatalog(false)
        catalog.receive(0, MediaPage(listOf(first, live, second)), false)
        catalog.select(first)
        val ticket = catalog.request
        val playback = NuTubePlayback(first, ticket)
        val ended = OnlineStatus(first.videoId!!, true, 0, 120, 120, false, 0, ticket)
        assertFalse(playback.observe(ended))
        assertFalse(playback.observe(ended.copy(state = 1, position = 42, ticket = ticket - 1)))
        assertNull(playback.progress)
        assertFalse(playback.observe(ended.copy(state = 1, position = 42)))
        assertEquals(42 to 120, playback.progress)
        assertTrue(playback.observe(ended.copy(position = 119)))
        assertEquals(120 to 120, playback.progress)
        assertFalse(playback.observe(ended))
        catalog.finishVideo(ticket, autoplay = true)
        assertEquals(second, catalog.playing)
        catalog.finishVideo(ticket, autoplay = true)
        assertEquals(second, catalog.playing)
        catalog.finishVideo(catalog.request, autoplay = false)
        assertEquals("Home", catalog.current.label)
    }
}
