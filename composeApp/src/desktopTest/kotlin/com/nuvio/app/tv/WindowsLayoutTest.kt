/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import com.nuvio.app.features.livetv.model.*
import com.nuvio.app.features.livetv.data.LiveTvPreferencesStore
import com.nuvio.app.features.livetv.data.PrefValue
import com.nuvio.app.features.livetv.data.LiveTvKeys
import com.nuvio.app.features.livetv.data.LiveTvBackup
import com.nuvio.app.features.livetv.ui.TvGuideTab
import com.nuvio.app.features.livetv.ui.modernGuideHalfHourWidth
import com.nuvio.app.features.livetv.ui.guideTickWidthPx
import com.nuvio.app.features.settings.tvSearchEntries
import kotlin.test.*

class WindowsLayoutTest {
    private val prefs = LiveTvSettings(showInSidebar = true)

    @Test fun reorderedPagesRetainHiddenDisabledAndFutureIds() {
        val order = "search,home,search,future,library"
        val pages = orderedPages(order)
        assertEquals(TvPage.entries.size, pages.distinct().size)
        assertTrue(pages.indexOf(TvPage.Search) < pages.indexOf(TvPage.Home))
        val next = order.movePage(TvPage.Home, -1, pages.toSet() - TvPage.Music)
        assertEquals("home", next.substringBefore(','))
        assertTrue("future" in next.split(','))
        assertEquals(next, next.movePage(TvPage.Home, -1, pages.toSet()))
        assertEquals(pages.indexOf(TvPage.Music), orderedPages(next).indexOf(TvPage.Music))
    }

    @Test fun hiddenStartAndDisabledServicesNeverStrandTheUser() {
        val sports = prefs.copy(openOn = "SPORTS", sideMenuHidden = "home,library,future")
        assertEquals(TvPage.Sports, TvMenu(sports, true).start)
        val offline = TvMenu(sports, false, downloads = false)
        assertEquals(TvPage.Home, offline.start)
        assertTrue(offline.visible(TvPage.Home))
        assertFalse(offline.visible(TvPage.Music))
        assertFalse(offline.visible(TvPage.Videos))
        assertFalse(offline.visible(TvPage.Library))
        assertFalse(TvPage.Downloads in offline.pages)
        assertEquals("home,future", sports.hidePage(TvPage.Library, false).sideMenuHidden)
        assertEquals(TvPage.Home, TvMenu(sports.copy(openOn = "LIBRARY"), true).start)
        assertEquals(TvPage.Guide, TvMenu(prefs.copy(openOn = "LIVE_TV"), false).start)
    }

    @Test fun discoverIsSeparateFromSearchAndEachDesktopSettingsTabCanBeFound() {
        for (choice in DiscoverPlace.entries) {
            val menu = TvMenu(prefs, false, discover = choice)
            assertEquals(choice == DiscoverPlace.Sidebar, menu.visible(TvPage.Discover))
            assertTrue(menu.visible(TvPage.Search))
        }
        val results = tvSearchEntries()
        for (option in TvOption.entries - TvOption.Downloads) {
            assertTrue(results.any { it.target == com.nuvio.app.features.settings.SettingsSearchTarget.Desktop(option) })
        }
    }

    @Test fun sidebarFitsWhilePreservingMinimumTarget() {
        assertEquals(43f, menuButtonHeight(768f, 15, true, true))
        assertEquals(32f, menuButtonHeight(480f, 15, true, true))
        assertEquals(44f, menuButtonHeight(480f, 15, false, true))
        assertEquals(44f, menuButtonHeight(1120f, 15, true, false))
        assertTrue(TvPage.Guide.liveFamily)
        assertFalse(TvPage.Calendar.liveFamily)
    }

    @Test fun savedGroupAndSizeRespectOldAndNewPreferences() {
        val old = prefs.copy(compactRows = true, rememberLastGroup = false)
        assertNull(old.startingGroup("mine"))
        assertEquals("COMPACT", old.effectiveGuideSize)
        assertEquals("XLARGE", old.copy(guideSize = "XLARGE").effectiveGuideSize)
        assertEquals("mine", old.copy(openGroup = "LAST").startingGroup("mine"))
        assertEquals(ChannelGroup.FAVORITES, prefs.copy(openGroup = "FAVORITES").startingGroup("mine"))
        assertNull(prefs.copy(openGroup = "DEFAULT").startingGroup("mine"))
        assertEquals("mine", prefs.copy(openGroup = "NEWER_MODE").startingGroup("mine"))
    }

    @Test fun guideRulerAndProgramCoordinatesStayAlignedWithFractionalSlotWidths() {
        val halfHourMs = 30 * 60_000L
        val pixelsPerMs = 428f / (6 * halfHourMs)
        val total = (0 until 48).sumOf { guideTickWidthPx(it * halfHourMs, pixelsPerMs) }
        assertEquals(3424, total)
    }

    @Test fun modernGuideSlotsUseTheVisibleTimelineAndKeepTheTvPreferenceKeys() {
        fun restored(data: Map<String, PrefValue>) = LiveTvPreferencesStore().apply {
            installPersistence(load = { data }, save = {})
        }
        val old = restored(emptyMap())
        assertEquals(0, old.currentSettings().guideTimeSlots)
        assertFalse(old.currentSettings().twoLineProgramTitles)
        assertEquals(102.dp, modernGuideHalfHourWidth(400.dp, 0))
        assertEquals(195.dp, modernGuideHalfHourWidth(1_600.dp, 0))
        assertEquals(100.dp, modernGuideHalfHourWidth(600.dp, 6))
        assertEquals(150.dp, modernGuideHalfHourWidth(600.dp, 4))
        assertEquals(200.dp, modernGuideHalfHourWidth(600.dp, 3))
        assertEquals(modernGuideHalfHourWidth(600.dp, 0), modernGuideHalfHourWidth(600.dp, 2))

        old.updateSettings { it.copy(guideTimeSlots = 3, twoLineProgramTitles = true) }
        assertEquals(PrefValue.Int(3), old.rawData.value["guide_time_slots"])
        assertEquals(PrefValue.Bool(true), old.rawData.value["two_line_program_titles"])
        val reopened = restored(old.rawData.value)
        reopened.copyProfileChoices(1, 2)
        reopened.onProfileChanged(2)
        assertEquals(3, reopened.currentSettings().guideTimeSlots)
        assertTrue(reopened.currentSettings().twoLineProgramTitles)
        assertEquals(0, restored(mapOf("guide_time_slots" to PrefValue.Int(20))).currentSettings().guideTimeSlots)
    }

    @Test fun reopeningAndCopyingMenuPreferencesDoesNotLeakLaterChanges() {
        fun restored(data: Map<String, PrefValue>) = LiveTvPreferencesStore().apply {
            installPersistence(load = { data }, save = {})
        }
        val store = restored(mapOf("remember_group" to PrefValue.Bool(false)))
        assertNull(store.currentSettings().startingGroup("old"))
        store.updateSettings {
            it.copy(openGroup = "FAVORITES", guideSize = "LARGE", sideMenuOrder = "search,home,future",
                sideMenuFit = false, sideMenuLine = false)
        }
        val reopened = restored(store.rawData.value)
        assertEquals(ChannelGroup.FAVORITES, reopened.currentSettings().startingGroup("old"))
        assertEquals("LARGE", reopened.currentSettings().effectiveGuideSize)
        assertEquals(PrefValue.Bool(false), reopened.rawData.value["remember_group"])
        reopened.copyProfileChoices(1, 2)
        reopened.onProfileChanged(2)
        assertFalse(reopened.currentSettings().sideMenuFit)
        assertFalse(reopened.currentSettings().sideMenuLine)
        assertEquals("search,home,future", reopened.currentSettings().sideMenuOrder)
        reopened.updateSettings { it.copy(sideMenuLine = true, sideMenuFit = true, sideMenuOrder = "home,search,future") }
        assertTrue(reopened.currentSettings().sideMenuLine)
        reopened.onProfileChanged(1)
        assertFalse(reopened.currentSettings().sideMenuFit)
        assertFalse(reopened.currentSettings().sideMenuLine)
        assertEquals("search,home,future", reopened.currentSettings().sideMenuOrder)
    }

    @Test fun tvGuideAndPlayerChoicesAreReadAndSaved() {
        fun restore(data: Map<String, PrefValue>) = LiveTvPreferencesStore().apply {
            installPersistence(load = { data }, save = {})
        }

        val fresh = restore(emptyMap())
        assertTrue(fresh.currentSettings().keepLiveOnHome)
        fresh.updateSettings { it.copy(simpleLiveTv = true) }
        // The TV app starts with this off, so Windows must not write its own default into a backup.
        assertFalse("keep_live_on_home" in fresh.rawData.value)
        assertTrue(restore(fresh.rawData.value).currentSettings().simpleLiveTv)

        val tv = restore(mapOf(
            "modern_guide_favorite_badge" to PrefValue.Bool(false),
            "modern_guide_catchup_badge" to PrefValue.Bool(true),
            "keep_live_on_home" to PrefValue.Bool(false),
            "overlay_show_details" to PrefValue.Bool(false),
        ))
        val settings = tv.currentSettings()
        assertFalse(settings.showGuideFavoriteBadge)
        assertTrue(settings.showGuideCatchupBadge)
        assertTrue(settings.showGuideChannelBadges)
        assertFalse(settings.keepLiveOnHome)
        assertFalse(settings.overlayShowDetails)
        tv.updateSettings { it.copy(keepLiveOnHome = true) }
        assertTrue(restore(tv.rawData.value).currentSettings().keepLiveOnHome)
    }

    @Test fun sportsRowChoicesSurviveSaving() {
        val saved = com.nuvio.app.features.livetv.sports.SportsSettings(plainGameRows = true, jumpBetweenCards = true)
        val read = com.nuvio.app.features.livetv.sports.SportsSettings.fromJson(saved.toJson())
        assertTrue(read.plainGameRows)
        assertTrue(read.jumpBetweenCards)
        assertFalse(com.nuvio.app.features.livetv.sports.SportsSettings.fromJson("{}").plainGameRows)
    }

    @Test fun guideTabsReadTheTvChoiceAndRememberTheLastTabOnThisProfile() {
        fun restore(data: Map<String, PrefValue>) = LiveTvPreferencesStore().apply {
            installPersistence(load = { data }, save = {})
        }

        val store = restore(mapOf("open_live_tv_tab" to PrefValue.Str("channels"), "modern_guide_badges" to PrefValue.Bool(false)))
        assertEquals(TvGuideTab.Channels, TvGuideTab.opening(store.currentSettings().openLiveTvTab, null))
        assertFalse(store.currentSettings().showGuideChannelBadges)
        store.updateSettings { it.copy(openLiveTvTab = "last", showGuideChannelBadges = true) }
        store.setLastLiveTvTab("channels", profile = 1)

        val reopened = restore(store.rawData.value)
        assertTrue(reopened.currentSettings().showGuideChannelBadges)
        assertEquals(TvGuideTab.Channels,
            TvGuideTab.opening(reopened.currentSettings().openLiveTvTab, reopened.lastLiveTvTab(1)))
        reopened.onProfileChanged(2)
        assertNull(reopened.lastLiveTvTab(2))
        reopened.setLastLiveTvTab("channels", profile = 1)
        assertNull(reopened.lastLiveTvTab(2))
        reopened.setLastLiveTvTab("guide", profile = 2)
        assertEquals("guide", reopened.lastLiveTvTab(2))
        assertTrue(LiveTvKeys.isDeviceLocalSettingKey("desktop_last_live_tv_tab_p2"))
        val sync = LiveTvBackup.exportForSync(reopened.rawData.value)
        assertFalse("desktop_last_live_tv_tab" in sync)
        assertFalse("desktop_last_live_tv_tab_p2" in sync)
        assertTrue("open_live_tv_tab" in sync)
        assertTrue("modern_guide_badges" in sync)
        reopened.onProfileChanged(1)
        assertEquals("channels", reopened.lastLiveTvTab(1))
        assertEquals(TvGuideTab.Guide, TvGuideTab.opening("newer-value", "channels"))
    }

    @Test fun musicAndVideoShortcutsRemainSeparate() {
        val songs = MediaCatalog(true)
        val videos = MediaCatalog(false)
        songs.tab("Liked")
        videos.tab("Liked")
        assertEquals("/playlist?list=LM", songs.current.path)
        assertEquals("/playlist?list=LL", videos.current.path)
        songs.tab("Playlists")
        videos.tab("Playlists")
        assertEquals("/library/playlists", songs.current.path)
        assertEquals("/feed/playlists", videos.current.path)
        videos.tab("Watch later")
        songs.tab("Watch later")
        assertEquals("/playlist?list=WL", videos.current.path)
        assertEquals("/library/playlists", songs.current.path)
    }
}
