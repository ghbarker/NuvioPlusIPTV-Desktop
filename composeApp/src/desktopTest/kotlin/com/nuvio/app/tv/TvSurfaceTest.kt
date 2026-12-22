/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.tv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.*
import com.nuvio.app.navigation.*
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.livetv.model.ChannelGroup
import com.nuvio.app.features.livetv.record.LiveTvRecording
import com.nuvio.app.features.livetv.record.RecordingStatus
import com.nuvio.app.features.livetv.record.RecordedShow
import com.nuvio.app.features.livetv.ui.TvRecordedPane
import com.nuvio.app.features.livetv.ui.LiveGroupSection
import com.nuvio.app.features.livetv.ui.WindowsGuideGroups
import com.nuvio.app.features.livetv.ui.guideMouse
import kotlin.test.*
import kotlinx.coroutines.*

class TvSurfaceTest {
    @Test
    fun keepsSectionSelectedInDetailsButNeverOverVideo() {
        val pages = mapOf(
            LiveTvGuideRoute() to TvBrowsePage.Guide,
            LiveTvCalendarRoute() to TvBrowsePage.Calendar,
            LiveTvRecordingsRoute() to TvBrowsePage.Recordings,
            LiveTvRecordingSettingsRoute() to TvBrowsePage.Recordings,
            LiveTvSportsRoute() to TvBrowsePage.Sports,
            LiveTvSportsLeagueRoute("league") to TvBrowsePage.Sports,
            LiveTvSportsGameRoute("fixture") to TvBrowsePage.Sports,
            LiveTvOnDemandRoute() to TvBrowsePage.OnDemand,
            LiveTvOnDemandSeeAllRoute("MOVIE") to TvBrowsePage.OnDemand,
            DownloadsRoute() to TvBrowsePage.Downloads,
        )
        pages.forEach { (route, section) -> assertEquals(section, route.tvBrowsePage()) }
        assertNull(TabsRoute.tvBrowsePage())
        assertNull(PlayerRoute(12L).tvBrowsePage())
        assertNull(LiveTvMultiviewRoute().tvBrowsePage())
    }

    @Test
    fun sportsSettingsKeepsSportsSelectedAndBackReturnsToTheHub() {
        val hub = LiveTvSportsRoute()
        val settings = SettingsPageRoute("LiveTv", "Sports", guideSectionName = "Sports")
        val stack = NavBackStack<NavKey>().apply { add(TabsRoute); add(hub) }
        val nav = NuvioNavigator(stack)
        nav.navigate(settings) { launchSingleTop = true }
        nav.navigate(settings) { launchSingleTop = true }
        assertEquals(listOf(TabsRoute, hub, settings), nav.routes)
        assertEquals(TvBrowsePage.Sports, settings.tvBrowsePage())
        assertNull(SettingsPageRoute("LiveTv", "Live TV").tvBrowsePage())
        nav.popBackStack()
        assertEquals(hub, nav.currentRoute)
    }

    @Test
    fun switchingWindowsSidebarSectionsKeepsOneRootAndPreservesDetailBack() {
        val stack = NavBackStack<NavKey>().apply { add(TabsRoute) }
        val nav = NuvioNavigator(stack)
        repeat(8) {
            nav.openTvPage(LiveTvCalendarRoute(), wideTv = true)
            nav.openTvPage(LiveTvGuideRoute(), wideTv = true)
            nav.openTvPage(LiveTvOnDemandRoute(), wideTv = true)
            nav.openTvPage(LiveTvOnDemandRoute(), wideTv = true)
            assertEquals(2, stack.size)
            nav.navigate(LiveTvOnDemandSeeAllRoute("MOVIE"))
            assertTrue(nav.popBackStack())
            assertEquals(LiveTvOnDemandRoute(), nav.currentRoute)
        }
        assertTrue(nav.popBackStack())
        assertEquals(TabsRoute, nav.currentRoute)
        assertFalse(nav.popBackStack())
        nav.openTvPage(LiveTvCalendarRoute(), wideTv = false)
        nav.openTvPage(LiveTvGuideRoute(), wideTv = false)
        assertTrue(nav.popBackStack())
        assertEquals(LiveTvCalendarRoute(), nav.currentRoute)
    }

    @Test
    fun folderSelectionMovesFocusToEpisodesAndLeftReturnsToTheSameShow() = runBlocking {
        withContext(Dispatchers.Main) {
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            val surface = TvSurface()
            // Empty titles keep poster lookup offline. The two folders have distinct episode IDs.
            val entries = listOf("one", "two").map { folder ->
                RecordedShow(folder, "", (1..3).map { number ->
                    LiveTvRecording("$folder-$number", "station", "Channel", null, "", "S01E0$number",
                        "", 1000L, 61000L, 1000L, 61000L, 61000L, RecordingStatus.DONE, 60.0, 128L, dir = "")
                })
            }
            var selection by mutableStateOf("one")
            val played = mutableListOf<String>()
            val scene = ImageComposeScene(width = 900, height = 450, density = Density(1f)) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTvSurface provides surface) {
                    NuvioTheme(darkTheme = true) {
                        Box(Modifier.fillMaxSize().tvNavigation(true)) {
                            TvRecordedPane(entries, selection, { selection = it }, { fail() }, { fail() }, { fail() }) {
                                rec, _, _, target ->
                                Box(target.fillMaxWidth().height(72.dp).clickable { played += rec.id })
                            }
                        }
                    }
                }
            }
            try {
                suspend fun render() = repeat(6) { scene.render(System.nanoTime()).close(); delay(12) }
                suspend fun press(key: Key) {
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                    render()
                }
                render()
                val second = Offset(130f, 170f)
                scene.sendPointerEvent(PointerEventType.Press, second)
                scene.sendPointerEvent(PointerEventType.Release, second)
                render()
                assertEquals("two", selection)
                assertTrue(played.isEmpty())
                press(Key.DirectionDown)
                press(Key.Enter)
                assertEquals(listOf("two-2"), played)
                press(Key.DirectionLeft)
                assertFalse(surface.menu)
                press(Key.Enter)
                assertEquals("two", selection)
                assertEquals(1, played.size)
                press(Key.Enter)
                assertEquals(listOf("two-2", "two-1"), played)
            } finally {
                scene.close()
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    @Test
    fun guidePinsAllAboveScrolledGroupsAndRespectsTheVisibilitySetting() = runBlocking {
        withContext(Dispatchers.Main) {
            val groups = (1..20).map { LiveGroupSection(ChannelGroup("g$it", "Group $it", 1), emptyList()) }
            val choices = mutableListOf<String>()
            var allowAll by mutableStateOf(true)
            val scene = ImageComposeScene(width = 182, height = 400, density = Density(1f)) {
                NuvioTheme(darkTheme = true) {
                    WindowsGuideGroups(groups, "g18", allowAll, counts = true, icons = true,
                        time = remember { ScrollState(0) }, stepPx = 96, day = "Today", rowHeight = 52.dp) { choices += it }
                }
            }
            try {
                suspend fun render() = repeat(5) {
                    scene.render(System.nanoTime()).close()
                    yield()
                }
                suspend fun pickTop() {
                    val point = Offset(60f, 65f)
                    scene.sendPointerEvent(PointerEventType.Press, point)
                    scene.sendPointerEvent(PointerEventType.Release, point)
                    render()
                }
                render()
                scene.sendPointerEvent(PointerEventType.Scroll, Offset(75f, 240f),
                    scrollDelta = Offset(0f, -3f), type = PointerType.Mouse)
                render()
                pickTop()
                assertEquals(listOf(ChannelGroup.ALL), choices)
                allowAll = false
                render()
                pickTop()
                assertEquals(2, choices.size)
                assertTrue(groups.any { it.group.id == choices.last() })
            } finally { scene.close() }
        }
    }

    @Test
    fun guideUsesOneAxisPerGestureAndNeverTunesWhenDragging() = runBlocking {
        withContext(Dispatchers.Main) {
            val rows = ScrollState(0)
            val time = ScrollState(0)
            var clicks = 0
            val scene = ImageComposeScene(width = 800, height = 400, density = Density(1f)) {
                Row(Modifier.fillMaxSize().guideMouse(rows, time).verticalScroll(rows)) {
                    Box(Modifier.width(160.dp).height(1100.dp).clickable { clicks++ })
                    Box(Modifier.weight(1f).height(1100.dp).horizontalScroll(time)) {
                        Box(Modifier.width(2400.dp).fillMaxHeight().clickable { clicks++ })
                    }
                }
            }
            try {
                fun render() = repeat(3) { scene.render(System.nanoTime()).close() }
                fun wheel(x: Float, dx: Float, dy: Float, shift: Boolean = false) {
                    scene.sendPointerEvent(PointerEventType.Scroll, Offset(x, 170f), scrollDelta = Offset(dx, dy),
                        type = PointerType.Mouse, keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = shift))
                    render()
                }
                fun drag(start: Offset, end: Offset) {
                    val down = PointerButtons(isPrimaryPressed = true)
                    scene.sendPointerEvent(PointerEventType.Press, start, type = PointerType.Mouse, buttons = down)
                    scene.sendPointerEvent(PointerEventType.Move, end, type = PointerType.Mouse, buttons = down)
                    scene.sendPointerEvent(PointerEventType.Release, end, type = PointerType.Mouse, buttons = PointerButtons())
                    render()
                }
                render()
                wheel(80f, 0f, 2f)
                assertEquals(96, rows.value)
                wheel(460f, 0f, -1f)
                assertEquals(48, rows.value)
                assertEquals(0, time.value)
                wheel(430f, 0f, 2f, shift = true)
                assertEquals(96, time.value)
                wheel(430f, -1f, 0f)
                assertEquals(48, time.value)
                drag(Offset(70f, 300f), Offset(79f, 180f))
                assertEquals(168, rows.value)
                drag(Offset(600f, 100f), Offset(440f, 109f))
                assertEquals(208, time.value)
                assertEquals(168, rows.value)
                assertEquals(0, clicks)
                drag(Offset(90f, 100f), Offset(91f, 100f))
                assertEquals(1, clicks)
            } finally { scene.close() }
        }
    }

    @Test
    fun settingsStaysPinnedBelowOverflowingDestinations() = runBlocking {
        withContext(Dispatchers.Main) {
            val surface = TvSurface()
            val visits = mutableListOf<AppScreenTab>()
            val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            val scene = ImageComposeScene(width = 860, height = 480, density = Density(1f)) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    TvRail(surface, AppScreenTab.Home, false, { visits.add(it) },
                        {}, {}, {}, {}, {}, false, {})
                }
            }
            try {
                fun render() = repeat(3) { scene.render(System.nanoTime()).close() }
                render()
                val p = Offset(32f, 445f)
                scene.sendPointerEvent(PointerEventType.Move, p, type = PointerType.Mouse)
                render()
                assertTrue(surface.railHovered)
                scene.sendPointerEvent(PointerEventType.Press, p)
                scene.sendPointerEvent(PointerEventType.Release, p)
                render()
                assertEquals(listOf(AppScreenTab.Settings), visits)
                assertFalse(surface.menu)
            } finally {
                scene.close()
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    @Test
    fun hoverExpandsTheWholeRailWithoutPinningOrNavigating() = runBlocking {
        withContext(Dispatchers.Main) {
            val surface = TvSurface()
            val lifecycleOwner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
            lifecycleOwner.lifecycle.currentState = Lifecycle.State.RESUMED
            var pageLeft = -1f
            val scene = ImageComposeScene(width = 1080, height = 640, density = Density(1f)) {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().padding(start = 64.dp)
                            .onGloballyPositioned { pageLeft = it.positionInRoot().x })
                        TvRail(surface, AppScreenTab.Home, false, { fail("hover navigated") },
                            {}, {}, null, null, null, false, null)
                    }
                }
            }
            try {
                var frame = System.nanoTime()
                fun animate() {
                    repeat(20) {
                        frame += 16_666_667L
                        scene.render(frame).close()
                    }
                }
                fun move(x: Float) {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(x, 122f), type = PointerType.Mouse)
                    animate()
                }
                animate()
                val initialPageLeft = pageLeft
                move(400f)
                assertFalse(surface.expanded)
                move(28f)
                assertTrue(surface.expanded)
                assertEquals(initialPageLeft, pageLeft)
                assertFalse(surface.menu)
                move(208f)
                assertTrue(surface.expanded)
                move(400f)
                assertFalse(surface.expanded)
                assertEquals(initialPageLeft, pageLeft)
                // Reverse the hover animation before it finishes, as when crossing
                // the sidebar boundary repeatedly with a mouse.
                repeat(4) {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(28f, 122f), type = PointerType.Mouse)
                    repeat(3) { frame += 16_666_667L; scene.render(frame).close() }
                    scene.sendPointerEvent(PointerEventType.Move, Offset(400f, 122f), type = PointerType.Mouse)
                    repeat(3) { frame += 16_666_667L; scene.render(frame).close() }
                }
                animate()
                assertFalse(surface.expanded)
                assertFalse(surface.menu)
                assertEquals(initialPageLeft, pageLeft)
                surface.menu = true
                move(28f)
                move(400f)
                assertTrue(surface.menu)
            } finally {
                scene.close()
                lifecycleOwner.lifecycle.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    @Test
    fun rowEndsAndMenuRestore() = runBlocking {
        withContext(Dispatchers.Main) {
            val surface = TvSurface()
            val start = FocusRequester()
            var invoked = -1
            val scene = ImageComposeScene(width = 640, height = 360, density = Density(1f)) {
                CompositionLocalProvider(LocalTvSurface provides surface) {
                    Row(Modifier.fillMaxSize().tvNavigation(true)) {
                        repeat(3) { index ->
                            Box(Modifier.size(96.dp)
                                .then(if (index == 0) Modifier.focusRequester(start) else Modifier)
                                .tvTarget(index, first = index == 0, last = index == 2)
                                .clickable { invoked = index })
                        }
                    }
                }
            }
            try {
                fun frame() { scene.render(System.nanoTime()).close() }
                fun press(key: Key) {
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                    frame()
                }
                frame()
                assertTrue(start.requestFocus())
                press(Key.DirectionLeft)
                assertTrue(surface.menu)
                surface.menu = false
                assertTrue(surface.previous!!.requestFocus())
                press(Key.DirectionRight)
                press(Key.Enter)
                assertEquals(1, invoked)
                repeat(3) { press(Key.DirectionRight) }
                press(Key.Enter)
                assertEquals(2, invoked)
                assertFalse(surface.menu)
            } finally { scene.close() }
        }
    }

    @Test
    fun previewAnchorClearsOnExit() = runBlocking {
        withContext(Dispatchers.Main) {
            val surface = TvSurface()
            var visible by mutableStateOf(true)
            val scene = ImageComposeScene(width = 640, height = 360, density = Density(1f)) {
                CompositionLocalProvider(LocalTvSurface provides surface) {
                    if (visible) TvPreviewSlot(Modifier.width(320.dp).height(180.dp))
                }
            }
            try {
                scene.render(System.nanoTime()).close()
                assertEquals(320f, surface.slot?.width)
                assertEquals(180f, surface.slot?.height)
                visible = false
                repeat(3) { scene.render(System.nanoTime()).close() }
                assertNull(surface.slot)
            } finally { scene.close() }
        }
    }
}
