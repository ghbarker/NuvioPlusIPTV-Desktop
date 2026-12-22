/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YouTubeAccountsRecoveryTest {
    @Test
    fun captionPreferencesRespectLanguageAndOff() {
        val tracks = listOf(
            com.nuvio.app.features.player.SubtitleTrack(2, "2", "English", "en", true),
            com.nuvio.app.features.player.SubtitleTrack(5, "5", "Spanish", "es-MX"),
        )
        assertEquals(-1, preferredNativeCaption(tracks, false, "es"))
        assertEquals(5, preferredNativeCaption(tracks, true, "es"))
        assertEquals(5, preferredNativeCaption(tracks, true, "es-MX"))
        assertEquals(2, preferredNativeCaption(tracks, true, "fr"))
        assertEquals(-1, preferredNativeCaption(emptyList(), true, "en"))
    }

    @Test
    fun recoveryIsBoundedAndPreservesTheLatestPosition() {
        val playing = PlayerPlaybackSnapshot(isLoading = false, isOpening = false, positionMs = 12_000)
        assertEquals(12_000L, nativeMediaRecoveryPosition(0, true, playing, 30_000))
        assertEquals(30_000L, nativeMediaRecoveryPosition(0, true, PlayerPlaybackSnapshot(), 30_000))
        assertNull(nativeMediaRecoveryPosition(1, true, playing, 0))
        assertNull(nativeMediaRecoveryPosition(0, false, playing, 0))
    }

    @Test
    fun switchingAwayAndBackRejectsAnOldRefreshAndAllowsAnother() = runBlocking {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val store = DesktopStorage.store("youtube-test-${UUID.randomUUID()}")
        val bytes = """{"clientId":"fixture","secret":"fixture","accounts":[{"id":"a","name":"A","refresh":"a"},{"id":"b","name":"B","refresh":"b"}],"selected":"a"}""".encodeToByteArray()
        val encrypted = try { Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes)) }
            finally { bytes.fill(0) }
        store.updateRaw { it["youtube_vault"] = encrypted }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                if (calls.incrementAndGet() == 1) {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                val body = """{"access_token":"fixture-access","expires_in":3600}""".encodeToByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            }
        }
        server.start()
        try {
            val accounts = YouTubeAccounts(store, OkHttpClient(), "http://127.0.0.1:${server.address.port}/".toHttpUrl())
            val pending = async(Dispatchers.IO) { accounts.access() }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            accounts.select("b")
            accounts.select("a")
            release.countDown()
            assertNull(pending.await())
            assertEquals("fixture-access", accounts.access())
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            server.stop(0)
            store.updateRaw { it.remove("youtube_vault") }
        }
    }
}
