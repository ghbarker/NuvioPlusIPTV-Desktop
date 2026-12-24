/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.trailer.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/** A real libmpv playing a black clip with two silent audio tracks and white subtitles. */
class LivePreviewTracksTest {
    @Test fun choosesAudioAndSubtitlesWithoutReconnecting() = runBlocking {
        assumeTrue("needs libmpv", LibMpv.instance != null)
        val clip = javaClass.getResourceAsStream("/preview-tracks.mkv")!!.readBytes()
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(200, 0)
            runCatching { exchange.responseBody.use { it.write(clip) } }
        }
        server.start()
        val scope = CoroutineScope(Dispatchers.Default)
        var failed = false
        val player = NativeMpvSurfacePlayer(
            videoUrl = "http://127.0.0.1:${server.address.port}/clip.mkv", audioUrl = null, startPositionMillis = 0,
            playWhenReady = true, initialMuted = true, fillFrame = false, scope = scope,
            onReady = {}, onEnded = {}, onError = { failed = true }, live = true, mayOpenSource = { true },
        )
        suspend fun until(what: String, ready: () -> Boolean) {
            repeat(200) { if (ready()) return; delay(50) }
            error("never: $what (failed=$failed, tracks=${player.tracks.value})")
        }
        fun chosen(audio: Boolean) = player.tracks.value.filter { it.audio == audio && it.selected }.map { it.id }
        fun white(): Boolean {
            val frame = player.currentFrame?.asSkiaBitmap() ?: return false
            for (y in 0 until frame.height step 2) for (x in 0 until frame.width step 2)
                if (frame.getColor(x, y) and 0xFFFFFF > 0xE0E0E0) return true
            return false
        }
        try {
            player.setSize(640, 360)
            until("the tracks are listed") { player.tracks.value.size == 3 }
            assertEquals(listOf("eng", "spa"), player.tracks.value.filter { it.audio }.map { it.label })
            assertEquals(emptyList(), chosen(audio = false), "subtitles start off")
            assertTrue(!white())

            player.selectAudio(2)
            until("the second audio track plays") { chosen(audio = true) == listOf(2) }
            player.selectSubtitle(1)
            until("the subtitle is drawn") { chosen(audio = false) == listOf(1) && white() }
            player.selectSubtitle(0)
            until("the subtitle is gone") { chosen(audio = false).isEmpty() && !white() }
            assertEquals(1, requests.get(), "one connection throughout")
        } finally {
            player.dispose()
            player.awaitReleased()
            scope.cancel()
            server.stop(0)
        }
    }
}
