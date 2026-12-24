/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.features.livetv.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.runtime.DisposableEffect
import com.nuvio.app.TvExtensions
import com.nuvio.app.features.player.desktop.WithOverVideo
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingPanel
import com.nuvio.app.core.ui.PlatformKeyboardNavigationHost
import com.nuvio.app.features.player.LocalOverVideo
import com.nuvio.app.features.player.WindowsLiveControls
import com.nuvio.app.features.player.desktop.OverVideoWindow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.LocalTvDownloads
import com.nuvio.app.LocalTvSurface
import com.nuvio.app.TvSurface
import com.nuvio.app.tv.DeskSettings
import com.nuvio.app.tv.WindowsDownloads
import com.nuvio.app.tv.WindowsTv
import com.nuvio.app.tvExtensions
import com.nuvio.app.tvNavigation
import com.nuvio.app.core.ui.DesktopEscapeShortcut
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.composeKeyTarget
import com.nuvio.app.features.livetv.data.EpgStore
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.db.StoreContext
import com.nuvio.app.features.livetv.model.ChannelPlacement
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue
import org.jetbrains.skia.EncodedImageFormat

/** The guide itself, drawn off screen with a made-up playlist: hover, clicks, the wheel, keys and a guide update. */
class GuideScreenDesktopTest {
    private val hour = 3_600_000L
    // On for half an hour, so nothing here depends on the time of day.
    private val liveStart = System.currentTimeMillis() - hour / 2
    @Volatile private var liveName = "Live"

    private fun playlist(origin: String) = buildString {
        append("#EXTM3U url-tvg=\"$origin/guide.xml\"\n")
        for (i in 10..49) append("#EXTINF:-1 tvg-id=\"ch$i\" group-title=\"Test\",Station $i\n$origin/$i.ts\n")
    }

    private fun guide() = buildString {
        val time = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(ZoneOffset.UTC)
        append("<tv>")
        for (i in 10..49) append("<channel id=\"ch$i\"><display-name>Station $i</display-name></channel>")
        for (i in 10..49) for (h in -14..30) {
            val start = liveStart + h * hour
            val name = when (h) { 0 -> "$liveName $i"; else -> "Hour $h on $i" }
            append("<programme start=\"${time.format(Instant.ofEpochMilli(start))}\" stop=\"${time.format(Instant.ofEpochMilli(start + hour))}\" channel=\"ch$i\"><title>$name</title><desc>About $name.</desc></programme>")
        }
        append("</tv>")
    }

    @Test fun hoverClickWheelKeysAndAnUpdate() = withGuide { exercise() }

    @Test fun aClickPreviewsAChannelInAnyGroup() = withGuide { clickToPreview() }

    /** Right-click on a group: its menu, locking it from there, and the PIN a locked group asks for. */
    @Test fun theGroupMenuAndThePinPrompt() = withGuide { lockAGroup() }

    private suspend fun lockAGroup() {
        val before = LiveTvPreferences.currentSettings().parentalPin
        LiveTvPreferences.updateSettings { it.copy(parentalPin = "1234") }
        var groupId: String? = null
        try {
            repeat(300) {
                groupId = LiveTvViewState.list.value.sections.firstOrNull { it.group.title == "Test" }?.group?.id
                if (groupId == null) delay(100)
            }
            val id = checkNotNull(groupId) { "no Test group" }
            val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            // As with the preview running on Windows: what isn't drawn above the video is hidden by it.
            var above = 0
            val overVideo: @Composable (@Composable () -> Unit) -> Unit = { popup ->
                DisposableEffect(Unit) { above++; onDispose { above-- } }
                popup()
            }
            com.nuvio.app.features.player.LivePane.launchId = 1L
            val scene = ImageComposeScene(1400, 850, Density(1f)) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTvSurface provides TvSurface(),
                    LocalOverVideo provides overVideo) {
                    NuvioTheme(darkTheme = true) {
                        Box(Modifier.fillMaxSize().tvNavigation(true)) {
                            LiveTvGuideScreen(onBack = {}, onPlayChannel = { _, _ -> })
                        }
                    }
                }
            }
            fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
            fun nodes(match: (String) -> Boolean) = scene.semanticsOwners.asSequence()
                .flatMap { it.unmergedRootSemanticsNode.walk() }
                .filter { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { match(it.text) } == true }
            fun boxes(match: (String) -> Boolean): List<Rect> = nodes(match)
                .map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }.toList()
            fun shows(text: String) = boxes { it == text }.isNotEmpty()
            /** The group's row in the column on the left (with its count while it isn't locked). */
            fun group() = boxes { it == "Test" || it.startsWith("Test · ") }.minByOrNull { it.left }?.center
            suspend fun settle(frames: Int = 30) = repeat(frames) { scene.render(System.nanoTime()).close(); delay(16) }
            suspend fun until(what: String, ready: () -> Boolean) {
                repeat(120) { if (ready()) return; settle(10) }
                error("never: $what")
            }
            fun click(at: Offset, button: PointerButton = PointerButton.Primary) {
                scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = button,
                    buttons = PointerButtons(isPrimaryPressed = button == PointerButton.Primary, isSecondaryPressed = button == PointerButton.Secondary))
                scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = button)
            }
            try {
                until("the group is listed") { group() != null }
                settle()
                click(group()!!, PointerButton.Secondary)
                until("its menu") { shows("Manage groups and channels") }
                settle()
                for (row in listOf("Rename group", "Hide group", "Lock with PIN")) assertTrue(shows(row), "no \"$row\" in the menu")
                assertTrue(above > 0, "the menu opens behind the preview")
                click(boxes { it == "Lock with PIN" }.first().center)
                until("the group is locked") { id in LiveTvPreferences.currentUserState().lockedGroups }
                until("the menu closes") { !shows("Manage groups and channels") }
                settle()

                until("a locked group stays listed") { group() != null }
                click(group()!!)
                until("it asks for the PIN") { shows("“Test” is locked. Enter your PIN") }
                settle()
                assertTrue(above > 0, "the PIN prompt opens behind the preview")
                click(boxes { it == "Cancel" }.first().center)
                until("the prompt closes") { above == 0 }

                // The keyboard's Menu key opens the same menu.
                val row = generateSequence(nodes { it == "Test" }.minBy { it.boundsInRoot.left }) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.RequestFocus) != null }
                row.config[SemanticsActions.RequestFocus].action!!.invoke()
                settle()
                scene.sendKeyEvent(KeyEvent(Key.Menu, KeyEventType.KeyDown))
                until("the Menu key's menu") { shows("Manage groups and channels") }
            } finally {
                scene.close()
            }
        } finally {
            com.nuvio.app.features.player.LivePane.launchId = null
            groupId?.let { LiveTvPreferences.setGroupLocked(it, false) }
            LiveTvPreferences.updateSettings { it.copy(parentalPin = before) }
        }
    }

    /** Full screen and back with a real player: one connection to the channel throughout. */
    @Test fun fullScreenEnlargesTheRunningPreview() {
        assumeTrue("needs libmpv", com.nuvio.app.features.trailer.desktop.LibMpv.instance != null)
        withGuide { enlargeThePreview() }
    }

    /**
     * The player's Channels panel over a native window standing in for the video, on a real Windows
     * desktop: the picture stays whole behind it, and the mouse and keyboard work it.
     */
    @Test fun aGroupPickedWithTheMouseTakesTheArrowKeys() = withGuide { groupByMouse() }

    private suspend fun groupByMouse() {
        val channels = run {
            repeat(300) {
                if (LiveTvViewState.list.value.visible.isNotEmpty()) return@run LiveTvViewState.list.value.visible
                delay(100)
            }
            error("no channels")
        }
        // Not the channel playing, and the only one in "Recently watched".
        val watched = channels[5]
        LiveTvPreferences.recordWatched(watched.key, sourceId = watched.sourceId)
        // As when the panel is opened from the preview filling the window.
        val before = tvExtensions
        tvExtensions = object : TvExtensions by WindowsTv {
            override val previewFillsWindow = true
        }
        try {
        for (command in List(4) { listOf("liveChannels", "liveGuide") }.flatten()) {
            val controls = WindowsLiveControls()
            val switched = mutableListOf<String>()
            val scene = ImageComposeScene(1200, 800, Density(1f)) {
                NuvioTheme(darkTheme = true) {
                    LiveTvPlayerOverlay(currentKey = channels.first().key, controlsVisible = false, enabled = true,
                        onPanelOpened = {}, onSwitch = { channel, _ -> switched += channel.name },
                        matchCenterEnabled = true, windows = controls)
                }
            }
            fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
            fun texts() = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
                .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text to node.boundsInRoot } }
                .filter { it.second.width > 0 }.toList()
            suspend fun settle(frames: Int = 40) = repeat(frames) { scene.render(System.nanoTime()).close(); delay(16) }
            suspend fun until(what: String, ready: () -> Boolean) {
                repeat(60) { if (ready()) return; settle(5) }
                error("never: $what, on screen: ${texts().map { it.first }.take(40)}")
            }
            try {
                fun key(k: Key) {
                    scene.sendKeyEvent(KeyEvent(k, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(k, KeyEventType.KeyUp))
                }
                until("$command is offered") { command in controls.buttons }
                assertTrue(controls.press(command))
                until("the panel") { texts().any { it.first.startsWith("Recent") } }
                settle()
                key(Key.DirectionDown)
                settle()
                key(Key.Enter)
                until("$command: down and Enter switch channel") { switched.isNotEmpty() }
                assertEquals(listOf(channels[1].name), switched, "$command, one press down")
                switched.clear()
                if (controls.open) controls.dismiss()
                until("the panel closes") { !controls.open }
                settle()
                assertTrue(controls.press(command))
                until("the Recently watched group") { texts().any { it.first.startsWith("Recent") } }
                settle()
                val pill = texts().first { it.first.startsWith("Recent") }.second.center
                scene.sendPointerEvent(PointerEventType.Move, pill, type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Press, pill, type = PointerType.Mouse, button = PointerButton.Primary,
                    buttons = PointerButtons(isPrimaryPressed = true))
                scene.sendPointerEvent(PointerEventType.Release, pill, type = PointerType.Mouse, button = PointerButton.Primary)
                settle()
                scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
                until("$command: Enter switches to the channel in the group picked") { switched.isNotEmpty() }
                assertEquals(listOf(watched.name), switched, command)
            } finally {
                scene.close()
            }
        }
        } finally {
            tvExtensions = before
        }
    }

    @Test fun channelsLieOverTheVideoOnWindows() {
        assumeTrue("needs a Windows desktop", System.getProperty("os.name").startsWith("Windows") &&
            !java.awt.GraphicsEnvironment.isHeadless())
        withGuide { overTheVideo() }
    }

    private suspend fun overTheVideo() {
        val controls = WindowsLiveControls()
        val switched = mutableListOf<String>()
        val window = ComposeWindow().apply { setSize(1000, 660); setLocation(0, 0) }
        val channels = run {
            repeat(300) {
                if (LiveTvViewState.list.value.visible.isNotEmpty()) return@run LiveTvViewState.list.value.visible
                delay(100)
            }
            error("no channels")
        }
        val video = Picture()
        // Once on, a pick starts a real native player, which takes the keyboard as the app's does.
        val playing = androidx.compose.runtime.mutableStateOf<com.nuvio.app.features.livetv.model.LiveChannel?>(null)
        var realPlayer = false
        window.setContent {
            val overVideo: @Composable (@Composable () -> Unit) -> Unit = { content -> OverVideoWindow(window, content) }
            CompositionLocalProvider(LocalOverVideo provides overVideo) {
                NuvioTheme(darkTheme = true) {
                    // The app's own key handling, which takes the arrows before any window sees them.
                    PlatformKeyboardNavigationHost()
                    Box(Modifier.fillMaxSize()) {
                        SwingPanel(factory = { video },
                            modifier = Modifier.fillMaxSize())
                        playing.value?.let { picked ->
                            com.nuvio.app.features.player.PlatformPlayerSurface(sourceUrl = picked.url,
                                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomStart).size(160.dp, 90.dp),
                                playWhenReady = true, resizeMode = com.nuvio.app.features.player.PlayerResizeMode.Fit,
                                onControllerReady = {}, onSnapshot = {}, onError = {})
                        }
                        LiveTvPlayerOverlay(currentKey = channels.first().key, controlsVisible = false, enabled = true,
                            onPanelOpened = {}, onSwitch = { channel, _ ->
                                switched += channel.name
                                if (realPlayer) playing.value = channel
                            },
                            matchCenterEnabled = true, windows = controls)
                    }
                }
            }
        }
        window.isVisible = true
        window.toFront()
        val robot = java.awt.Robot()
        suspend fun until(what: String, ready: () -> Boolean) {
            repeat(200) { if (ready()) return; delay(100) }
            picture("over-video-failed", robot.createScreenCapture(window.bounds))
            error("never: $what")
        }
        fun panel() = window.ownedWindows.firstOrNull { it is ComposeDialog && it.isShowing }
        fun area(): java.awt.Rectangle = java.awt.Rectangle(window.contentPane.locationOnScreen, window.contentPane.size)
        fun shot() = robot.createScreenCapture(area())
        fun rgb(image: java.awt.image.BufferedImage, x: Int, y: Int) = java.awt.Color(image.getRGB(x, y))
        fun video(c: java.awt.Color) = c.green > 200 && c.red < 60 && c.blue < 60
        suspend fun open(command: String) {
            assertTrue(controls.press(command), command)
            until("$command opens") { controls.open && panel()?.bounds == area() && !video(rgb(shot(), area().width - 4, area().height - 4)) }
            delay(1_500)
        }
        try {
            until("the buttons") { "liveChannels" in controls.buttons }
            until("the video") { video(rgb(shot(), 500, 300)) }

            open("liveChannels")
            var image = shot()
            picture("over-video-channels", image)
            assertTrue(video(rgb(image, 20, image.height / 2)), "the video beside the panel is untouched: ${rgb(image, 20, image.height / 2)}")
            val through = rgb(image, image.width - 4, image.height - 4)
            assertTrue(through.green in 25..120 && through.green > through.red + 15, "the video shows through the panel: $through")

            window.setSize(760, 540)
            until("the panel follows a smaller window") { panel()?.bounds == area() }
            delay(1_000)
            picture("over-video-small", shot())
            window.setSize(1000, 660)
            until("and a larger one") { panel()?.bounds == area() }
            // As F11 does: the window underneath takes the keyboard while it changes size.
            window.toFront(); window.requestFocus()
            window.setSize(980, 640)
            window.setSize(1000, 660)
            until("the panel has the keyboard again") { panel()?.isFocused == true && panel()?.bounds == area() }
            delay(1_000)
            // Focused isn't enough: an arrow has to move from the row, and Enter pick the next one.
            robot.keyPress(java.awt.event.KeyEvent.VK_DOWN); robot.keyRelease(java.awt.event.KeyEvent.VK_DOWN)
            delay(500)
            robot.keyPress(java.awt.event.KeyEvent.VK_ENTER); robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER)
            until("arrow and Enter after the size change") { switched.isNotEmpty() }
            assertEquals(listOf(channels[1].name), switched, "after the size change")
            switched.clear()
            if (controls.open) controls.dismiss()
            until("closed") { !controls.open && panel() == null }
            open("liveChannels")
            delay(500)

            // Picking a channel starts its player, which takes the keyboard for the window underneath.
            for (command in List(4) { listOf("liveChannels", "liveGuide") }.flatten()) {
                if (controls.open) controls.dismiss()
                until("closed") { !controls.open && panel() == null }
                open(command)
                switched.clear()
                realPlayer = true
                fun tap(key: Int) { robot.keyPress(key); robot.keyRelease(key) }
                tap(java.awt.event.KeyEvent.VK_DOWN); delay(500)
                tap(java.awt.event.KeyEvent.VK_ENTER)
                until("$command: a channel is picked") { switched.isNotEmpty() }
                delay(6_000)
                println("PICK $command: panel focused=${panel()?.isFocused}, window focused=${window.isFocused}")
                realPlayer = false
                val keys = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                fun name(c: Any?) = c?.let { it.javaClass.name.substringAfterLast('.') + "@" + System.identityHashCode(it) }
                fun state(at: String) = println("KEYS $at: focused=${name(keys.focusedWindow)} owner=${name(keys.focusOwner)} " +
                    "panel=${name(panel())} target=${name(panel()?.let { composeKeyTarget(it) })} switched=$switched")
                val log = java.awt.KeyEventDispatcher { e ->
                    println("KEYS event ${java.awt.event.KeyEvent.getKeyText(e.keyCode)} id=${e.id} to ${name(e.component)}")
                    false
                }
                keys.addKeyEventDispatcher(log)
                state("after pick")
                tap(java.awt.event.KeyEvent.VK_DOWN); delay(500)
                tap(java.awt.event.KeyEvent.VK_ENTER)
                delay(1_500)
                state("after Down, Enter")
                keys.removeKeyEventDispatcher(log)
                until("$command: arrows and Enter still work after the pick") { switched.size == 2 }
                assertEquals(listOf(channels[1].name, channels[2].name), switched, command)
                playing.value = null
                delay(1_000)
            }
            switched.clear()
            if (controls.open) controls.dismiss()
            until("closed") { !controls.open && panel() == null }

            // A click on the picture closes the panel.
            fun click(x: Int, y: Int) {
                robot.mouseMove(area().x + x, area().y + y)
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
            }
            click(60, 300)
            until("a click on the picture closes it") { !controls.open && panel() == null }
            until("the whole picture is back") { video(rgb(shot(), area().width - 4, area().height - 4)) }

            open("liveGuide")
            picture("over-video-guide", shot())
            fun press(key: Int) { robot.keyPress(key); robot.keyRelease(key) }
            press(java.awt.event.KeyEvent.VK_ESCAPE)
            until("Esc closes it") { !controls.open && panel() == null }

            open("liveChannels")
            press(java.awt.event.KeyEvent.VK_DOWN)
            delay(500)
            picture("over-video-keys", shot())
            press(java.awt.event.KeyEvent.VK_ENTER)
            until("Enter on a channel switches to it") { switched.isNotEmpty() }
            assertEquals(listOf(channels[1].name), switched, "one press down from the channel being watched")

            // The same in the Guide: one press down is the next channel.
            switched.clear()
            if (controls.open) controls.dismiss()
            until("closed") { !controls.open && panel() == null }
            open("liveGuide")
            press(java.awt.event.KeyEvent.VK_DOWN)
            delay(500)
            picture("over-video-guide-keys", shot())
            press(java.awt.event.KeyEvent.VK_ENTER)
            until("Enter on a Guide row switches to it") { switched.isNotEmpty() }
            assertEquals(listOf(channels[1].name), switched, "one press down in the Guide")

            // Pictures over something like a broadcast, bright areas and all.
            video.broadcast = true
            video.repaint()
            for ((command, name) in listOf("liveChannels" to "broadcast-channels", "liveGuide" to "broadcast-guide")) {
                if (controls.open) controls.dismiss()
                until("closed") { !controls.open && panel() == null }
                assertTrue(controls.press(command), command)
                until("$name opens") { controls.open && panel()?.bounds == area() }
                delay(1_500)
                // The pointer over a row further down, to show what hovering looks like.
                robot.mouseMove(area().x + area().width - if (command == "liveChannels") 500 else 250, area().y + 310)
                delay(500)
                picture(name, shot())
            }
        } finally {
            window.dispose()
        }
    }

    /** Stands in for the video: plain green to test against, or a busy bright frame for pictures. */
    private class Picture : java.awt.Canvas() {
        var broadcast = false
        override fun paint(g: java.awt.Graphics) {
            val g2 = g as java.awt.Graphics2D
            if (!broadcast) { g2.color = java.awt.Color(0, 255, 0); g2.fillRect(0, 0, width, height); return }
            g2.paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(120, 190, 250), 0f, height * 0.6f, java.awt.Color(245, 250, 255))
            g2.fillRect(0, 0, width, height)
            g2.color = java.awt.Color(70, 120, 60); g2.fillRect(0, height * 6 / 10, width, height * 4 / 10)
            g2.color = java.awt.Color(255, 214, 90); g2.fillOval(width * 7 / 10, height / 12, height / 4, height / 4)
            g2.color = java.awt.Color.WHITE
            for (i in 0..5) g2.fillOval(width * i / 6, height / 5 + (i % 2) * 40, width / 5, height / 7)
            g2.color = java.awt.Color(20, 40, 110); g2.fillRect(30, height - 130, width * 2 / 3, 64)
            g2.color = java.awt.Color(200, 30, 30); g2.fillRect(30, height - 66, width / 3, 30)
            g2.color = java.awt.Color.WHITE
            g2.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 30); g2.drawString("MORNING FORECAST", 48, height - 88)
            g2.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 16); g2.drawString("SUNNY, HIGH OF 41", 48, height - 45)
        }
    }

    /** Fixture pictures go into the job log: the only way out of CI for a cloud session. */
    private fun picture(name: String, image: java.awt.image.BufferedImage) {
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(image, "jpg", out)
        java.util.Base64.getEncoder().encodeToString(out.toByteArray()).chunked(4000)
            .forEach { println("PICTURE $name $it") }
    }

    private val streamRequests = java.util.concurrent.atomic.AtomicInteger()

    /** A plain green live channel, sent no faster than a little over real time so it doesn't end. */
    private fun stream(exchange: com.sun.net.httpserver.HttpExchange) {
        streamRequests.incrementAndGet()
        val video = javaClass.getResourceAsStream("/preview-green.ts")!!.readBytes()
        exchange.sendResponseHeaders(200, 0)
        val perTick = video.size / 60 / 4
        var sent = 0
        runCatching {
            while (sent < video.size) {
                val count = minOf(if (sent == 0) perTick * 16 else perTick, video.size - sent)
                exchange.responseBody.write(video, sent, count)
                exchange.responseBody.flush()
                sent += count
                Thread.sleep(200)
            }
        }
    }

    private fun withGuide(check: suspend () -> Unit) = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin = "http://127.0.0.1:${server.address.port}"
        val threads = java.util.concurrent.Executors.newCachedThreadPool()
        server.executor = threads
        server.createContext("/") { exchange ->
            exchange.use {
                if (exchange.requestURI.path.endsWith(".ts")) return@use stream(exchange)
                val body = when (exchange.requestURI.path) {
                    "/list.m3u" -> playlist(origin)
                    "/guide.xml" -> guide()
                    else -> null
                }?.encodeToByteArray()
                exchange.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
                body?.let(exchange.responseBody::write)
            }
        }
        server.start()
        val root = Files.createTempDirectory("guide-screen-test")
        resetStore()
        EpgStore.initialize(StoreContext(root))
        LiveTvRepository.ensureLoaded(0)
        val playlistId = LiveTvRepository.addPlaylist("Guide screen test", "$origin/list.m3u")
        try {
            withContext(Dispatchers.Main) { check() }
        } finally {
            LiveTvRepository.removePlaylist(playlistId)
            server.stop(0)
            threads.shutdownNow()
            resetStore()
            root.toFile().deleteRecursively()
        }
    }

    private fun resetStore() {
        val f = EpgStore::class.java.getDeclaredField("helper").apply { isAccessible = true }
        f.get(EpgStore)?.let { h -> runCatching { h.javaClass.getMethod("close").apply { isAccessible = true }.invoke(h) } }
        f.set(EpgStore, null)
    }

    private suspend fun exercise() {
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val played = mutableListOf<Pair<String, String?>>()
        val scene = ImageComposeScene(1400, 850, Density(1f)) {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTvSurface provides TvSurface()) {
                NuvioTheme(darkTheme = true) {
                    Box(Modifier.fillMaxSize().tvNavigation(true)) {
                        LiveTvGuideScreen(onBack = {}, onPlayChannel = { channel, title -> played += channel.name to title })
                    }
                }
            }
        }
        fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
        fun boxes(text: String): List<Rect> = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
            .filter { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
            .map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }.toList()
        suspend fun settle(frames: Int = 25) = repeat(frames) { scene.render(System.nanoTime()).close(); delay(16) }
        suspend fun until(what: String, ready: () -> Boolean) {
            repeat(120) { if (ready()) return; settle(10) }
            scene.render(System.nanoTime()).use { File("build/guide-screen-failed.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            error("never: $what")
        }
        /** The cell in the grid; the header above shows the same name in larger type. */
        fun cell(text: String) = assertNotNull(boxes(text).maxByOrNull { it.top }, "$text isn't on screen").center
        fun inHeader(text: String) = boxes(text).any { it.top < 200 && it.height > 24 }
        fun move(at: Offset) = scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        fun click(at: Offset, button: PointerButton = PointerButton.Primary) {
            move(at)
            scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = button,
                buttons = PointerButtons(isPrimaryPressed = button == PointerButton.Primary, isSecondaryPressed = button == PointerButton.Secondary))
            scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = button)
        }
        fun press(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        }
        try {
            until("the guide shows its listings") { boxes("Live 12").isNotEmpty() }
            settle()
            scene.render(System.nanoTime()).use { File("build/guide-screen.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }

            // Pointing at a show puts it in the header.
            move(cell("Live 12"))
            until("the header shows what's pointed at") { inHeader("Live 12") }

            // A click plays the station, with the show on now.
            click(cell("Live 12"))
            settle()
            assertEquals(listOf<Pair<String, String?>>("Station 12" to "Live 12"), played)

            // Pointing at the show above the clicked one moves the header there.
            move(cell("Live 11"))
            settle()
            assertTrue(inHeader("Live 11"), "the header stayed on the clicked show")
            move(cell("Live 12"))
            until("the header is back on the clicked show") { inHeader("Live 12") }

            // The guide is updated under the pointer: the header follows.
            liveName = "Final"
            LiveTvRepository.refreshEpgOnly()
            until("the grid shows the new listings") { boxes("Final 13").isNotEmpty() }
            until("the header shows the new listing") { inHeader("Final 12") }
            assertTrue(!inHeader("Live 12"))

            // Keys move the highlight and Enter plays it.
            press(Key.DirectionDown)
            settle()
            press(Key.Enter)
            settle()
            assertEquals("Station 13" to "Final 13", played.last(), "Enter plays the show the keys moved to")

            // A show's details open on a right click.
            click(cell("Final 14"), PointerButton.Secondary)
            until("the show's details open") { boxes("About Final 14.").isNotEmpty() }
            // Escape reaches the app through this, ahead of Compose.
            assertNotNull(DesktopEscapeShortcut.onBack).invoke()
            until("Back closes the details") { boxes("About Final 14.").none { it.top > 200 } }

            // The wheel scrolls the stations, sideways the time.
            val at = cell("Final 13")
            repeat(20) { scene.sendPointerEvent(PointerEventType.Scroll, at, type = PointerType.Mouse, scrollDelta = Offset(0f, 2f)); settle(1) }
            settle()
            assertNull(boxes("Final 11").firstOrNull(), "the first stations scrolled away")
            repeat(20) { scene.sendPointerEvent(PointerEventType.Scroll, at, type = PointerType.Mouse, scrollDelta = Offset(-3f, 0f)); settle(1) }
            until("earlier shows come in") { (10..49).any { i -> (-14..-2).any { boxes("Hour $it on $i").isNotEmpty() } } }
        } finally {
            scene.close()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }

    /** On a real Windows desktop the Guide's preview is the full player: one connection, small and large. */
    @Test fun thePreviewIsTheFullPlayerOnWindows() {
        assumeTrue("needs a Windows desktop", System.getProperty("os.name").startsWith("Windows") &&
            !java.awt.GraphicsEnvironment.isHeadless())
        withGuide { oneRealPlayer() }
    }

    private suspend fun oneRealPlayer() {
        val before = tvExtensions
        tvExtensions = WindowsTv
        val surface = TvSurface()
        val profile = LiveTvPreferences.activeProfile.value
        val downloads = WindowsDownloads(DeskSettings("guide-real-player-test", profile), null)
        val newPlayers = mutableListOf<String>()
        var leftGuide = 0
        val window = ComposeWindow().apply { setSize(1010, 670); setLocation(0, 0) }
        window.setContent {
            WithOverVideo(window) {
                CompositionLocalProvider(LocalTvSurface provides surface, LocalTvDownloads provides downloads) {
                    NuvioTheme(darkTheme = true) {
                        // Both, as in the app: this one has Escape.
                        com.nuvio.app.core.ui.DesktopKeyboardShortcutHost()
                        PlatformKeyboardNavigationHost()
                        Box(Modifier.fillMaxSize().tvNavigation(true)) {
                            LiveTvGuideScreen(onBack = { leftGuide++ }, onPlayChannel = { channel, _ -> WindowsTv.preview(channel) },
                                modifier = Modifier.padding(start = 64.dp))
                        }
                        WindowsTv.Toolbar("", profile, true, null, {}, {}, { newPlayers += it.key })
                    }
                }
            }
        }
        window.isVisible = true
        window.toFront()
        val robot = java.awt.Robot()
        fun area() = java.awt.Rectangle(window.contentPane.locationOnScreen, window.contentPane.size)
        fun shot() = robot.createScreenCapture(area())
        fun green(x: Int, y: Int): Boolean {
            val c = java.awt.Color(shot().getRGB(x, y))
            return c.green > 90 && c.red < 90 && c.blue < 90
        }
        suspend fun until(what: String, ready: () -> Boolean) {
            repeat(300) { if (ready()) return; delay(100) }
            picture("real-failed", shot())
            error("never: $what (requests=${streamRequests.get()}, full=${WindowsTv.previewFillsWindow}, slot=${surface.slot})")
        }
        fun click(x: Int, y: Int) {
            robot.mouseMove(area().x + x, area().y + y)
            robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
            robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
        }
        try {
            var channel: com.nuvio.app.features.livetv.model.LiveChannel? = null
            until("the channels load") {
                channel = LiveTvViewState.list.value.visible.firstOrNull { it.name == "Station 12" }
                channel != null
            }
            delay(3_000)
            picture("real-guide", shot())
            assertTrue(WindowsTv.preview(channel!!), "preview")
            fun slot() = surface.slot!!
            until("the preview shows the picture") {
                surface.slot?.let { it.width > 1 && green(it.center.x.toInt(), it.center.y.toInt()) } == true
            }
            delay(3_000)
            picture("real-preview", shot())
            assertEquals(1, streamRequests.get(), "one connection for the preview")

            // A popup of the Guide's must not be hidden behind the picture.
            click(408, 28)
            until("Guide filters open over the preview") {
                window.ownedWindows.any { it is ComposeDialog && it.isShowing } &&
                    !green(750, 100)
            }
            delay(1_000)
            picture("real-popup", shot())
            robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE)
            until("Esc closes the popup") { window.ownedWindows.none { it is ComposeDialog && it.isShowing } }
            until("the preview is back") { green(slot().center.x.toInt(), slot().center.y.toInt()) }
            assertEquals(0, leftGuide, "Escape closed the popup, not the Guide")

            // This is what the player's page calls on a click. The page itself doesn't load on a
            // build machine, so the click is checked on a PC.
            com.nuvio.app.features.player.LivePane.expand()
            // How long the growing picture leaves the rest of the window without video.
            val grown = System.currentTimeMillis()
            var bare = 0L
            while (System.currentTimeMillis() - grown < 3_000) {
                if (WindowsTv.previewFillsWindow && !green(area().width - 150, area().height - 100)) bare = System.currentTimeMillis() - grown
                delay(10)
            }
            println("GROWTH without video until ${bare} ms")
            until("a click fills the window") { WindowsTv.previewFillsWindow && green(150, area().height / 2) && green(area().width - 150, area().height / 2) }
            robot.mouseMove(area().x + 600, area().y + 400)
            delay(1_500)
            picture("real-full", shot())
            assertEquals(1, streamRequests.get(), "full screen keeps the same stream")

            robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE)
            until("Esc goes back to the preview") { !WindowsTv.previewFillsWindow && !green(150, area().height - 100) }
            until("and it is still playing") { green(slot().center.x.toInt(), slot().center.y.toInt()) }
            assertEquals(1, streamRequests.get(), "and back again")
            assertEquals(emptyList(), newPlayers, "no second player")

            WindowsTv.stopPreview()
            until("stopping removes the picture") { !green(slot().center.x.toInt(), slot().center.y.toInt()) }
        } finally {
            WindowsTv.stopPreview()
            delay(2_000)
            window.dispose()
            tvExtensions = before
        }
    }

    private suspend fun enlargeThePreview() {
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val before = tvExtensions
        tvExtensions = WindowsTv
        val newPlayers = mutableListOf<String>()
        // What MainAppContent does with a channel picked to watch.
        fun open(key: String, channel: com.nuvio.app.features.livetv.model.LiveChannel) {
            if (!WindowsTv.expandPreview(channel)) newPlayers += key
        }
        val surface = TvSurface()
        val profile = LiveTvPreferences.activeProfile.value
        val downloads = WindowsDownloads(DeskSettings("guide-preview-test", profile), null)
        val scene = ImageComposeScene(1400, 850, Density(1f)) {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalTvSurface provides surface,
                LocalTvDownloads provides downloads) {
                NuvioTheme(darkTheme = true) {
                    Box(Modifier.fillMaxSize().tvNavigation(true)) {
                        LiveTvGuideScreen(onBack = {}, onPlayChannel = { channel, _ ->
                            if (!WindowsTv.preview(channel)) open(channel.key, channel)
                        }, modifier = Modifier.padding(start = 64.dp))
                    }
                    WindowsTv.Toolbar("", profile, true, null, {}, {}, { open(it.key, it) })
                }
            }
        }
        fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
        fun nodes() = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
        fun boxes(text: String) = nodes()
            .filter { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
            .map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }.toList()
        fun picture(name: String) = scene.render(System.nanoTime()).use { image ->
            File("build/$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            org.jetbrains.skia.Bitmap.makeFromImage(image)
        }
        fun green(x: Int, y: Int): Boolean {
            val color = picture("preview-fullscreen").getColor(x, y)
            val r = color shr 16 and 255; val g = color shr 8 and 255; val b = color and 255
            return g > 120 && r < 90 && b < 90
        }
        suspend fun settle(frames: Int = 25) = repeat(frames) { scene.render(System.nanoTime()).close(); delay(16) }
        suspend fun until(what: String, ready: () -> Boolean) {
            repeat(60) { if (ready()) return; settle() }
            picture("preview-fullscreen-failed")
            error("never: $what")
        }
        fun click(at: Offset) {
            scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary,
                buttons = PointerButtons(isPrimaryPressed = true))
            scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
        }
        suspend fun clickChannel() {
            click(assertNotNull(boxes("Station 12").maxByOrNull { it.top }, "Station 12 isn't on screen").center)
            settle()
        }
        try {
            until("the guide shows its channels") { boxes("Station 12").isNotEmpty() }
            settle()
            clickChannel()
            until("the preview shows the picture") {
                surface.slot?.center?.let { green(it.x.toInt(), it.y.toInt()) } == true
            }
            assertEquals(1, streamRequests.get())

            clickChannel()
            until("the picture fills the window") { green(200, 700) && green(1200, 700) }
            assertTrue(WindowsTv.previewFillsWindow)
            assertEquals(emptyList(), newPlayers, "no second player")

            // Keys don't reach the guide underneath.
            scene.sendKeyEvent(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            settle()
            assertEquals(emptyList(), newPlayers)
            val channel = surface.previewChannel

            // Escape and Back.
            assertNotNull(DesktopEscapeShortcut.onBack).invoke()
            until("back to the preview") { !WindowsTv.previewFillsWindow && !green(200, 700) }
            assertEquals(channel, surface.previewChannel)

            // A click on the preview enlarges it too, and the X returns.
            click(assertNotNull(surface.slot).center)
            settle()
            assertTrue(WindowsTv.previewFillsWindow, "a click on the preview enlarges it")
            scene.sendPointerEvent(PointerEventType.Move, Offset(700f, 400f), type = PointerType.Mouse)
            settle()
            // Channel up and down step through the group, staying full screen.
            fun button(text: String) = assertNotNull(boxes(text).firstOrNull(), "$text isn't on screen").center
            click(button("Channel up"))
            until("the next channel is on") { surface.previewChannel != channel && green(200, 425) }
            assertTrue(WindowsTv.previewFillsWindow)
            scene.sendPointerEvent(PointerEventType.Move, Offset(710f, 400f), type = PointerType.Mouse)
            settle()
            click(button("Channel down"))
            until("back on the first channel") { surface.previewChannel == channel && green(200, 425) }
            scene.sendPointerEvent(PointerEventType.Move, Offset(700f, 400f), type = PointerType.Mouse)
            settle()
            val opened = streamRequests.get()
            val close = nodes().first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Back to preview") == true }
            click(close.boundsInRoot.center)
            until("the X returns to the preview") { !WindowsTv.previewFillsWindow }
            assertEquals(channel, surface.previewChannel)
            until("the preview still shows the picture") {
                surface.slot?.center?.let { green(it.x.toInt(), it.y.toInt()) } == true
            }
            assertEquals(opened, streamRequests.get(), "going back to the preview opens nothing")
            assertEquals(emptyList(), newPlayers)
        } finally {
            WindowsTv.stopPreview()
            settle()
            scene.close()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            tvExtensions = before
        }
    }

    /** The guide beside the real Windows toolbar, which decides whether a click previews or opens full screen. */
    private suspend fun clickToPreview() {
        fun owner(state: Lifecycle.State) = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
            .also { it.lifecycle.currentState = state }
        val guideOwner = owner(Lifecycle.State.RESUMED)
        // Not resumed: the preview is chosen and placed, but no player starts.
        val toolbarOwner = owner(Lifecycle.State.STARTED)
        val before = tvExtensions
        tvExtensions = WindowsTv
        val fullScreen = mutableListOf<String>()
        val surface = TvSurface()
        val profile = LiveTvPreferences.activeProfile.value
        val downloads = WindowsDownloads(DeskSettings("guide-preview-test", profile), null)
        val scene = ImageComposeScene(1400, 850, Density(1f)) {
            CompositionLocalProvider(LocalTvSurface provides surface, LocalTvDownloads provides downloads) {
                NuvioTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalLifecycleOwner provides guideOwner) {
                        LiveTvGuideScreen(onBack = {}, onPlayChannel = { channel, _ ->
                            if (tvExtensions?.preview(channel) != true) fullScreen += channel.key
                        }, modifier = Modifier.padding(start = 64.dp))
                    }
                    CompositionLocalProvider(LocalLifecycleOwner provides toolbarOwner) {
                        WindowsTv.Toolbar("", profile, true, null, {}, {}, { fullScreen += it.key })
                    }
                }
            }
        }
        fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
        fun boxes(text: String) = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
            .filter { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
            .map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }.toList()
        suspend fun settle() = repeat(25) { scene.render(System.nanoTime()).close(); delay(16) }
        suspend fun until(what: String, ready: () -> Boolean) {
            repeat(40) { if (ready()) return; settle() }
            scene.render(System.nanoTime()).use { File("build/guide-preview-failed.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            error("never: $what")
        }
        suspend fun click(text: String) {
            val at = assertNotNull(boxes(text).maxByOrNull { it.top }, "$text isn't on screen").center
            scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary,
                buttons = PointerButtons(isPrimaryPressed = true))
            scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
            settle()
        }
        var group: String? = null
        try {
            until("the guide shows its channels") { boxes("Station 13").isNotEmpty() }
            settle()
            val channel = LiveTvRepository.channels.value.single { it.name == "Station 12" }
            click("Station 12")
            assertEquals(channel.key, surface.previewChannel, "a click previews the channel")
            assertEquals(emptyList(), fullScreen)

            // The same channel in a group of your own is a copy with a key of its own.
            group = LiveTvPreferences.createCustomGroup("Mine").also { LiveTvPreferences.addToCustomGroup(it, channel.key) }
            until("the new group is listed") { boxes("Mine · 1").isNotEmpty() }
            click("Mine · 1")
            until("only that group shows") { boxes("Station 13").isEmpty() && boxes("Station 12").isNotEmpty() }
            click("Station 12")
            assertEquals(emptyList(), fullScreen, "one click doesn't open full screen")
            assertEquals(ChannelPlacement.keyFor(channel.key, group), surface.previewChannel, "a click previews the copy")

            // A second click opens what's previewed.
            click("Station 12")
            assertEquals(listOf(ChannelPlacement.keyFor(channel.key, group)), fullScreen)
        } finally {
            scene.close()
            listOf(guideOwner, toolbarOwner).forEach { it.lifecycle.currentState = Lifecycle.State.DESTROYED }
            group?.let(LiveTvPreferences::deleteCustomGroup)
            tvExtensions = before
        }
    }
}
