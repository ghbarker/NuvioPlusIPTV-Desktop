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

    @Test fun nativeFiltersStayWithTheirProfileAndAlsoApplyToThePlaybackQueue() = withStores { store ->
        val upcoming = MediaTile("/watch?v=abcdefghij1", "Premiere", upcoming = true)
        val blockedWord = MediaTile("/watch?v=abcdefghij2", "The Trailer")
        val blockedChannel = MediaTile("/watch?v=abcdefghij3", "Different title", "New Name", channel = "/@Studio")
        val watched = MediaTile("/watch?v=abcdefghij4", "Already watched")
        val cards = listOf(first, live, upcoming, blockedWord, blockedChannel, watched, second)
        val history = NuTubeHistory(store("history"))
        history.record(watched, 90, 100)
        val settings = NuTubeSettings(store("one"))
        settings.setHideLive(true)
        settings.setHideUpcoming(true)
        settings.setHideWatched(true)
        settings.setHiddenWords("  TRAILER\n\n")
        settings.setHiddenChannels(" @studio\n")

        val catalog = MediaCatalog(false)
        catalog.configureVideoTabs(NuTubeSettings(store("one")), hideShorts = false, history)
        catalog.receive(0, MediaPage(cards), false)
        assertEquals(listOf(first, second), catalog.visibleCards)
        assertEquals(cards, catalog.current.cards)
        catalog.select(upcoming)
        assertNull(catalog.playing)
        catalog.select(first)
        assertEquals(second, catalog.neighbour(1))
        catalog.finishVideo(catalog.request, autoplay = true)
        assertEquals(second, catalog.playing)

        val otherProfile = MediaCatalog(false)
        NuTubeSettings(store("two")).setHideUpcoming(false)
        otherProfile.configureVideoTabs(NuTubeSettings(store("two")), hideShorts = false, NuTubeHistory(store("other-history")))
        otherProfile.receive(0, MediaPage(cards), false)
        assertEquals(cards, otherProfile.visibleCards)
    }

    @Test fun changingNativeSearchFiltersPreservesTheProviderRequestAndResults() {
        val short = MediaTile("/shorts/98765432101", "Short")
        val channel = MediaTile("/@Example", "Channel")
        val playlist = MediaTile("/playlist?list=PL123", "Playlist")
        val catalog = MediaCatalog(false)
        catalog.term = "music & news"
        catalog.submit()
        val ticket = catalog.request
        val all = listOf(first, live, short, channel, playlist)
        assertTrue(catalog.receive(ticket, MediaPage(all), false))
        catalog.setSearchFilter(NuTubeSearchFilter.Channels)
        assertEquals(listOf(channel), catalog.visibleCards)
        catalog.setSearchFilter(NuTubeSearchFilter.Live)
        assertEquals(listOf(live), catalog.visibleCards)
        catalog.setSearchFilter(NuTubeSearchFilter.Shorts)
        assertEquals(listOf(short), catalog.visibleCards)
        catalog.setSearchFilter(NuTubeSearchFilter.Videos)
        assertEquals(listOf(first), catalog.visibleCards)
        catalog.setSearchFilter(NuTubeSearchFilter.All)
        assertEquals(all, catalog.visibleCards)
        catalog.setSearchFilter(NuTubeSearchFilter.Shorts)
        catalog.setHideShorts(true)
        assertFalse(NuTubeSearchFilter.Shorts in catalog.searchFilters)
        catalog.setSearchFilter(NuTubeSearchFilter.Shorts)
        assertEquals(all - short, catalog.visibleCards)
        assertEquals(ticket, catalog.request)
        assertEquals("/results?search_query=music+%26+news", catalog.targetPath)
    }

    @Test fun captionPreferencesReachOnlyTheProfileVideoPlayer() = withStores { store ->
        val settings = NuTubeSettings(store("one"))
        settings.setCaptionsOn(true)
        assertTrue(settings.setCaptionLanguage(" fr-ca "))
        assertFalse(settings.setCaptionLanguage("fr/a"))
        val catalog = MediaCatalog(false)
        catalog.configureVideoTabs(NuTubeSettings(store("one")), hideShorts = false)
        catalog.playFromHistory(first)
        assertEquals("/player/12345678901/${catalog.request}/42/1/fr-CA", catalog.playbackPath(42))

        val other = MediaCatalog(false)
        NuTubeSettings(store("two")).setCaptionsOn(false)
        other.configureVideoTabs(NuTubeSettings(store("two")), hideShorts = false)
        other.playFromHistory(first)
        assertEquals("/player/12345678901/${other.request}/42", other.playbackPath(42))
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

    @Test fun contentRegionValidatesIsoCodesAndFormatsDisplayLabels() = withStores { store ->
        val settings = NuTubeSettings(store("region"))
        assertEquals("Automatic", nuTubeRegionLabel(settings.region))
        assertFalse(settings.setRegion("ZZ"))
        assertTrue(settings.setRegion(" us "))
        assertEquals("US", settings.region)
        assertTrue(nuTubeRegionLabel(settings.region).endsWith("(US)"))
        assertTrue(settings.setRegion(""))
        assertEquals("", settings.region)
    }

    @Test fun tvParityDefaultsSpeedCompatibilityPinnedPlaylistsAndChatPersist() = withStores { store ->
        val settings = NuTubeSettings(store("parity"))
        assertTrue(settings.deArrowTitles)
        assertTrue(settings.deArrowThumbnails)
        assertTrue(settings.sponsorEnabled)
        assertEquals(1.0f, settings.playbackSpeed)
        assertEquals("auto", settings.compatibilityMode)
        assertEquals(0 to "auto", settings.effectivePlaybackFormat())

        settings.updatePlaybackSpeed(1.5f)
        settings.updatePreferredHeight(2160)
        settings.updatePreferredCodec("av1")
        assertEquals(2160 to "av1", settings.effectivePlaybackFormat())

        settings.updateCompatibilityMode("on")
        assertEquals(1080 to "avc", settings.effectivePlaybackFormat())
        settings.updatePreferredHeight(720)
        assertEquals(720 to "avc", settings.effectivePlaybackFormat())

        val pl = PinnedPlaylist("PLtest123", "Favorites", "https://i.ytimg.com/vi/00000000001/hqdefault.jpg")
        assertFalse(settings.isPinnedPlaylist(pl.id))
        settings.togglePinnedPlaylist(pl)
        assertTrue(settings.isPinnedPlaylist(pl.id))
        assertEquals(listOf(pl), settings.pinnedPlaylists)

        val customChat = NuTubeChatAppearance(
            position = "bottom_start",
            size = "large",
            textColor = 0xFFFFE066.toInt(),
            nameColor = 0xFF7FE3FF.toInt(),
            backgroundOpacity = 75,
        )
        settings.updateChatAppearance(customChat)

        val reopened = NuTubeSettings(store("parity"))
        assertEquals(1.5f, reopened.playbackSpeed)
        assertEquals("on", reopened.compatibilityMode)
        assertEquals(listOf(pl), reopened.pinnedPlaylists)
        assertEquals(customChat, reopened.chatAppearance)

        reopened.removePinnedPlaylist(pl.id)
        assertTrue(NuTubeSettings(store("parity")).pinnedPlaylists.isEmpty())
    }
}
