package com.nuvio.app.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DesktopKeyboardShortcutHost
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.MenuOverVideo
import com.nuvio.app.features.player.OverVideoHere
import com.nuvio.app.features.player.desktop.WithOverVideo
import com.nuvio.app.features.trailer.TrailerPlaybackSource
import com.sun.net.httpserver.HttpServer
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue

/**
 * NuTube's chat and player menus over the real Windows video, which is a native window. Each case
 * runs twice: without a layer of its own, as before, and with one.
 */
class OverVideoRealWindowTest {
    private fun needsWindows() = assumeTrue("needs a Windows desktop",
        System.getProperty("os.name").startsWith("Windows") && !java.awt.GraphicsEnvironment.isHeadless())

    @Test fun nuTubeChatAndItsSettingsShowOverTheVideo() {
        needsWindows()
        for (layer in listOf(false, true)) inWindow(layer, { url ->
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                NativeNuTubePlayer(
                    videoId = "abcdefghijk", modifier = Modifier.weight(1f).fillMaxWidth(),
                    onProgress = { println("DIAG snapshot opening=${it.isOpening} playing=${it.isPlaying} at=${it.positionMs}") },
                    onEnded = {}, onUnavailable = { println("DIAG unavailable") }, onBack = {},
                    chatLines = (1..5).map { NuTubeChatLine("$it", "Viewer $it", "Made-up message $it") },
                    chatVisible = true, chatSettingsOpen = true,
                    resolve = { println("DIAG resolve"); TrailerPlaybackSource(videoUrl = url) },
                    onController = { println("DIAG controller ${it != null}") },
                )
                Box(Modifier.height(60.dp))
            }
        }) { desk ->
            desk.until("the video plays") { desk.green(120, 120) }
            delay(2_000)
            val shot = desk.shot()
            desk.picture(if (layer) "192-after" else "192-before", shot)
            // The settings panel sits at the right, half way down the picture.
            val hidden = green(shot.getRGB(shot.width - 120, (shot.height - 60) / 2))
            assertEquals(!layer, hidden, "chat settings ${if (layer) "over" else "behind"} the video")
            if (layer) assertTrue(desk.window.ownedWindows.none { it is ComposeDialog && it.isFocused },
                "the chat leaves the keyboard alone")
        }
    }

    @Test fun aButtonOverTheVideoTakesClicksAndLeavesTheKeyboard() {
        needsWindows()
        var pressed = 0
        inWindow(true, { url ->
            Box(Modifier.fillMaxSize()) {
                NativeNuTubePlayer(videoId = "abcdefghijk", modifier = Modifier.fillMaxSize(),
                    onProgress = { println("DIAG snapshot opening=${it.isOpening} playing=${it.isPlaying} at=${it.positionMs}") },
                    onEnded = {}, onUnavailable = { println("DIAG unavailable") }, onBack = {},
                    resolve = { println("DIAG resolve"); TrailerPlaybackSource(videoUrl = url) },
                    onController = { println("DIAG controller ${it != null}") })
                // As Music's "Back to Audio" is laid out.
                OverVideoHere(Modifier.matchParentSize()) {
                    Button({ pressed++ }, Modifier.align(Alignment.TopEnd).padding(16.dp)) { Text("Back to Audio") }
                }
            }
        }) { desk ->
            desk.until("the video plays") { desk.green(120, 300) }
            delay(1_500)
            desk.picture("192-button", desk.shot())
            desk.click(desk.width() - 80, 36)
            desk.until("the button is pressed") { pressed == 1 }
            assertTrue(desk.window.ownedWindows.none { it is ComposeDialog && it.isFocused })
        }
    }

    @Test fun aPlayerMenuOpensOverTheVideo() {
        needsWindows()
        for (layer in listOf(false, true)) {
            var open by mutableStateOf(false)
            var chosen = 0
            inWindow(layer, { url ->
                Column(Modifier.fillMaxSize().background(Color.Black)) {
                    NativeNuTubePlayer(videoId = "abcdefghijk", modifier = Modifier.weight(1f).fillMaxWidth(),
                        onProgress = { println("DIAG snapshot opening=${it.isOpening} playing=${it.isPlaying} at=${it.positionMs}") },
                    onEnded = {}, onUnavailable = { println("DIAG unavailable") }, onBack = {},
                        resolve = { println("DIAG resolve"); TrailerPlaybackSource(videoUrl = url) },
                    onController = { println("DIAG controller ${it != null}") })
                    Row(Modifier.fillMaxWidth().height(48.dp)) {
                        Box {
                            Button({ open = true }) { Text("Subtitles") }
                            MenuOverVideo(open, { open = false }) {
                                (1..5).forEach { n ->
                                    DropdownMenuItem(text = { Text("Made-up track $n") }, onClick = { chosen = n; open = false })
                                }
                            }
                        }
                    }
                }
            }) { desk ->
                desk.until("the video plays") { desk.green(400, 120) }
                delay(1_500)
                fun openMenu() = desk.click(50, desk.height() - 28)
                openMenu()
                delay(1_500)
                val shot = desk.shot()
                desk.picture(if (layer) "193-after" else "193-before", shot)
                // The menu opens upwards from the button, over the picture.
                val y = shot.height - 48 - 100
                assertEquals(!layer, green(shot.getRGB(60, y)), "menu ${if (layer) "over" else "behind"} the video")
                if (!layer) return@inWindow
                desk.click(60, y)
                desk.until("an entry is chosen") { chosen > 0 && !open }
                delay(500)
                openMenu()
                desk.until("it opens again") { open }
                delay(700)
                desk.click(500, 100)
                desk.until("a click beside the menu closes it") { !open }
                delay(500)
                openMenu()
                desk.until("it opens a third time") { open }
                delay(700)
                desk.robot.keyPress(KeyEvent.VK_ESCAPE); desk.robot.keyRelease(KeyEvent.VK_ESCAPE)
                desk.until("Escape closes it") { !open }
            }
        }
    }

    private class Desk(val window: ComposeWindow) {
        val robot = java.awt.Robot()
        private fun area() = java.awt.Rectangle(window.contentPane.locationOnScreen, window.contentPane.size)
        fun width() = area().width
        fun height() = area().height
        fun shot(): BufferedImage = robot.createScreenCapture(area())
        fun green(x: Int, y: Int) = OverVideoRealWindowTest.green(shot().getRGB(x, y))
        suspend fun until(what: String, ready: () -> Boolean) {
            repeat(300) { if (ready()) return; kotlinx.coroutines.delay(100) }
            picture("over-failed", shot())
            tree(window, "")
            error("never: $what")
        }
        private fun tree(c: java.awt.Component, indent: String) {
            println("DIAG $indent${c.javaClass.name} ${c.bounds} visible=${c.isVisible} displayable=${c.isDisplayable}")
            (c as? java.awt.Container)?.components?.forEach { tree(it, "$indent  ") }
        }
        fun click(x: Int, y: Int) {
            robot.mouseMove(area().x + x, area().y + y)
            delay(100)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        }
        private fun delay(ms: Int) = robot.delay(ms)
        /** Made-up content only, so the picture can go in a public build log. */
        fun picture(name: String, image: BufferedImage) {
            val out = java.io.ByteArrayOutputStream()
            javax.imageio.ImageIO.write(image, "jpg", out)
            java.util.Base64.getEncoder().encodeToString(out.toByteArray()).chunked(4000)
                .forEach { println("PICTURE $name $it") }
            println("PICTURE-END $name")
        }
    }

    private fun inWindow(
        layer: Boolean,
        content: @androidx.compose.runtime.Composable (url: String) -> Unit,
        check: suspend (Desk) -> Unit,
    ) = runBlocking {
        val video = javaClass.getResourceAsStream("/preview-green.ts")!!.readBytes()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/") { exchange ->
            runCatching {
                exchange.sendResponseHeaders(200, video.size.toLong())
                exchange.responseBody.use { it.write(video) }
            }
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/video.ts"
        // Windows are made and checked on the main thread, as in the app.
        withContext(Dispatchers.Main) {
            val window = ComposeWindow().apply { setSize(1000, 680); setLocation(0, 0) }
            try {
                window.setContent {
                    val body = @androidx.compose.runtime.Composable {
                        NuvioTheme(darkTheme = true) {
                            DesktopKeyboardShortcutHost()
                            content(url)
                        }
                    }
                    if (layer) WithOverVideo(window) { body() } else body()
                }
                window.isVisible = true
                window.toFront()
                check(Desk(window))
            } finally {
                window.dispose()
                server.stop(0)
            }
        }
    }

    companion object {
        fun green(rgb: Int): Boolean {
            val c = java.awt.Color(rgb)
            return c.green > 90 && c.red < 90 && c.blue < 90
        }
    }
}
