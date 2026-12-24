/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.trailer.AudioFormatCandidate
import com.nuvio.app.features.trailer.AudioStreamResult
import com.nuvio.app.features.trailer.selectAudioFormat
import com.nuvio.app.tv.music.isMeteredNetworkCost
import com.nuvio.app.tv.music.readWindowsNetworkCost
import com.nuvio.app.tv.music.MusicAudioQuality
import com.nuvio.app.tv.music.OnlineMusicDownloadStatus
import com.nuvio.app.tv.music.Song
import com.nuvio.app.tv.music.WindowsOnlineMusicDownloads
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class WindowsOnlineMusicDownloadsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun selectAudioFormatRespectsQualityCapsFallbackAndCodecPreference() {
        val formats = listOf(
            AudioFormatCandidate("https://cdn/64-m4a", "audio/mp4; codecs=\"mp4a.40.2\"", "m4a", 64),
            AudioFormatCandidate("https://cdn/96-opus", "audio/webm; codecs=\"opus\"", "webm", 96),
            AudioFormatCandidate("https://cdn/128-m4a", "audio/mp4; codecs=\"mp4a.40.2\"", "m4a", 128),
            AudioFormatCandidate("https://cdn/192-opus", "audio/webm; codecs=\"opus\"", "webm", 192),
            AudioFormatCandidate("https://cdn/256-m4a", "audio/mp4; codecs=\"mp4a.40.2\"", "m4a", 256),
            AudioFormatCandidate(
                "https://cdn/320-dub",
                "audio/mp4; codecs=\"mp4a.40.2\"",
                "m4a",
                320,
                isDefaultAudioTrack = false,
            ),
        )

        val low = assertNotNull(selectAudioFormat(formats, MusicAudioQuality.LOW.maxBitrateKbps))
        assertEquals(96, low.bitrateKbps)
        assertEquals("https://cdn/96-opus", low.url)

        val medium = assertNotNull(selectAudioFormat(formats, MusicAudioQuality.MEDIUM.maxBitrateKbps))
        assertEquals(192, medium.bitrateKbps)
        assertEquals("https://cdn/192-opus", medium.url)

        val high = assertNotNull(selectAudioFormat(formats, MusicAudioQuality.HIGH.maxBitrateKbps))
        assertEquals(256, high.bitrateKbps)
        assertEquals("https://cdn/256-m4a", high.url)

        // When every stream exceeds cap, fall back to the lowest available bitrate.
        val highOnly = listOf(
            AudioFormatCandidate("https://cdn/160", "audio/webm; codecs=\"opus\"", "webm", 160),
            AudioFormatCandidate("https://cdn/256", "audio/mp4; codecs=\"mp4a.40.2\"", "m4a", 256),
        )
        val fallback = assertNotNull(selectAudioFormat(highOnly, MusicAudioQuality.LOW.maxBitrateKbps))
        assertEquals(160, fallback.bitrateKbps)
    }

    @Test
    fun downloadsFromLocalHttpServerWithProgressAndPersistence() = runBlocking {
        val payload = ByteArray(128 * 1024) { (it % 251).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/audio") { exchange ->
            exchange.use {
                exchange.responseHeaders.add("Content-Type", "audio/mp4")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { out ->
                    var offset = 0
                    while (offset < payload.size) {
                        val chunk = minOf(16 * 1024, payload.size - offset)
                        out.write(payload, offset, chunk)
                        out.flush()
                        offset += chunk
                    }
                }
            }
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/audio"
        val folder = temp.newFolder("downloads")
        val backingStore = DesktopStorage.Store("dl-persist", temp.root.toPath().resolve("dl-persist.properties"))
        val song = Song("dlSong00001", "Starlight", "Aurora")

        try {
            WindowsOnlineMusicDownloads(
                owner = "profile1",
                folderProvider = { folder },
                qualityProvider = { MusicAudioQuality.MEDIUM },
                wifiOnlyProvider = { false },
                store = backingStore,
                extractAudio = { _, _ -> AudioStreamResult(url, "audio/mp4", "m4a", 192) },
                meteredCheck = { false },
                httpClient = OkHttpClient(),
            ).use { downloader ->
                downloader.download(song)
                withTimeout(8_000) {
                    downloader.state.first {
                        it.items[song.videoId]?.status == OnlineMusicDownloadStatus.COMPLETE
                    }
                }

                val entry = assertNotNull(downloader.entry(song.videoId))
                assertEquals(OnlineMusicDownloadStatus.COMPLETE, entry.status)
                assertEquals(1f, entry.progress)
                assertEquals(payload.size.toLong(), entry.bytes)

                val file = assertNotNull(downloader.localFileFor(song.videoId))
                assertTrue(file.isFile)
                assertContentEquals(payload, file.readBytes())
                assertTrue(folder.listFiles().orEmpty().none { it.name.endsWith(".part") })
            }

            // Re-open with same store and verify completed download persisted.
            WindowsOnlineMusicDownloads(
                owner = "profile1",
                folderProvider = { folder },
                store = backingStore,
                extractAudio = { _, _ -> error("Should not re-extract completed download") },
                meteredCheck = { false },
                httpClient = OkHttpClient(),
            ).use { reloaded ->
                val persisted = assertNotNull(reloaded.localFileFor(song.videoId))
                assertTrue(persisted.isFile)
                assertEquals(OnlineMusicDownloadStatus.COMPLETE, reloaded.entry(song.videoId)?.status)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun cancelDeletesPartFileAndLeavesNoFinalOutput() = runBlocking {
        val firstChunkWritten = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/slow") { exchange ->
            exchange.use {
                val total = 256 * 1024L
                exchange.responseHeaders.add("Content-Type", "audio/mp4")
                exchange.sendResponseHeaders(200, total)
                runCatching {
                    exchange.responseBody.use { out ->
                        out.write(ByteArray(32 * 1024) { 7 })
                        out.flush()
                        firstChunkWritten.countDown()
                        releaseServer.await(5, TimeUnit.SECONDS)
                    }
                }
            }
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/slow"
        val folder = temp.newFolder("cancel-dir")
        val backingStore = DesktopStorage.Store("dl-cancel", temp.root.toPath().resolve("dl-cancel.properties"))
        val song = Song("dlCancel001", "Slow Stream", "Vesper")

        try {
            WindowsOnlineMusicDownloads(
                owner = "profile1",
                folderProvider = { folder },
                store = backingStore,
                extractAudio = { _, _ -> AudioStreamResult(url, "audio/mp4", "m4a", 128) },
                meteredCheck = { false },
                httpClient = OkHttpClient(),
            ).use { downloader ->
                downloader.download(song)
                withContext(Dispatchers.IO) {
                    assertTrue(firstChunkWritten.await(5, TimeUnit.SECONDS))
                }
                withTimeout(5_000) {
                    while (folder.listFiles().orEmpty().none { it.name.endsWith(".part") }) {
                        delay(20)
                    }
                }

                downloader.cancel(song.videoId)
                releaseServer.countDown()

                withTimeout(5_000) {
                    while (folder.listFiles().orEmpty().isNotEmpty()) {
                        delay(25)
                    }
                }
                assertNull(downloader.entry(song.videoId))
                assertNull(downloader.localFileFor(song.videoId))
                assertEquals(0, folder.listFiles().orEmpty().size)
            }
        } finally {
            releaseServer.countDown()
            server.stop(0)
        }
    }

    @Test
    fun meteredConnectionPausesWhenWifiOnlyAndResumesWhenUnmetered() = runBlocking {
        val payload = ByteArray(16 * 1024) { 42 }
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/metered") { exchange ->
            exchange.use {
                hits.incrementAndGet()
                exchange.responseHeaders.add("Content-Type", "audio/webm")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/metered"
        val folder = temp.newFolder("metered-dir")
        val backingStore = DesktopStorage.Store("dl-metered", temp.root.toPath().resolve("dl-metered.properties"))
        val metered = AtomicBoolean(true)
        val song = Song("dlMetered01", "Cloudline", "Kairo")

        try {
            WindowsOnlineMusicDownloads(
                owner = "profile1",
                folderProvider = { folder },
                wifiOnlyProvider = { true },
                store = backingStore,
                extractAudio = { _, _ -> AudioStreamResult(url, "audio/webm; codecs=\"opus\"", "webm", 160) },
                meteredCheck = { metered.get() },
                httpClient = OkHttpClient(),
            ).use { downloader ->
                downloader.download(song)
                val pausedState = downloader.state.value
                assertTrue(pausedState.waitingForUnmetered)
                assertEquals(OnlineMusicDownloadStatus.PAUSED, pausedState.items[song.videoId]?.status)
                assertEquals(0, hits.get())

                metered.set(false)
                downloader.resumeAllIfUnmetered()

                withTimeout(8_000) {
                    downloader.state.first {
                        it.items[song.videoId]?.status == OnlineMusicDownloadStatus.COMPLETE
                    }
                }
                assertFalse(downloader.state.value.waitingForUnmetered)
                assertEquals(1, hits.get())
                val file: File = assertNotNull(downloader.localFileFor(song.videoId))
                assertTrue(file.name.endsWith(".webm"))
                assertContentEquals(payload, file.readBytes())
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a waiting download starts by itself once the connection is no longer metered`() = runBlocking {
        val metered = AtomicBoolean(true)
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val song = Song("dlMetered02", "Cloudline", "Kairo")

        WindowsOnlineMusicDownloads(
            owner = "profile1",
            folderProvider = { temp.newFolder("watched-dir") },
            wifiOnlyProvider = { true },
            store = DesktopStorage.Store("dl-watched", temp.root.toPath().resolve("dl-watched.properties")),
            extractAudio = { _, _ -> asked.incrementAndGet(); null },
            meteredCheck = { metered.get() },
            httpClient = OkHttpClient(),
            meteredRecheckMillis = 50L,
        ).use { downloader ->
            downloader.download(song)
            Thread.sleep(200)
            assertEquals(0, asked.get())
            assertEquals(OnlineMusicDownloadStatus.PAUSED, downloader.entry(song.videoId)?.status)

            metered.set(false)

            withTimeout(8_000) {
                downloader.state.first { it.items[song.videoId]?.status == OnlineMusicDownloadStatus.FAILED }
            }
            assertEquals(1, asked.get())
            assertFalse(downloader.state.value.waitingForUnmetered)
        }
    }

    @Test
    fun `only connections Windows calls costly count as metered`() {
        assertFalse(isMeteredNetworkCost(0x0)) // unknown
        assertFalse(isMeteredNetworkCost(0x1)) // unrestricted
        assertTrue(isMeteredNetworkCost(0x2)) // set to metered
        assertTrue(isMeteredNetworkCost(0x4))
        assertTrue(isMeteredNetworkCost(0x10001)) // over the data limit
        assertTrue(isMeteredNetworkCost(0x40001)) // roaming
    }

    @Test
    fun `Windows answers when asked what the connection costs`() {
        val os = System.getProperty("os.name")
        // Windows Server, which CI runs on, has the network list but not its cost interface.
        org.junit.Assume.assumeTrue("needs desktop Windows", os.startsWith("Windows") && "Server" !in os)
        kotlin.test.assertNotNull(readWindowsNetworkCost())
    }
}
