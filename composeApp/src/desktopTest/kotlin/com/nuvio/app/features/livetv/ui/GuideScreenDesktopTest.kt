/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.features.livetv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.LocalTvSurface
import com.nuvio.app.TvSurface
import com.nuvio.app.tvNavigation
import com.nuvio.app.core.ui.DesktopEscapeShortcut
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.livetv.data.EpgStore
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.db.StoreContext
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

    @Test fun hoverClickWheelKeysAndAnUpdate() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin = "http://127.0.0.1:${server.address.port}"
        server.createContext("/") { exchange ->
            exchange.use {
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
            withContext(Dispatchers.Main) { exercise() }
        } finally {
            LiveTvRepository.removePlaylist(playlistId)
            server.stop(0)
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
}
