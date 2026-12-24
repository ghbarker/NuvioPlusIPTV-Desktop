/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.DesktopStorage
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.FileInputStream
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import com.nuvio.app.features.trailer.desktop.LibMpv
import org.junit.Assume.assumeTrue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopDownloadFilesTest {
    private val body = ByteArray(256 * 1024) { (it % 251).toByte() }
    private val half = body.size / 2
    private val release = CountDownLatch(1)
    private val requests = AtomicInteger()
    private val workers = Executors.newCachedThreadPool()
    private lateinit var server: HttpServer
    private lateinit var downloads: File

    /** The first request sends half the file and then stalls, like a provider that stops answering. */
    @BeforeTest
    fun setUp() {
        downloads = DesktopStorage.rootDir.resolve("downloads").toFile().apply { mkdirs() }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = workers
            createContext("/video.mp4") { exchange ->
                val first = requests.incrementAndGet() == 1
                val from = exchange.requestHeaders.getFirst("Range")
                    ?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                if (from > 0) exchange.responseHeaders.add("Content-Range", "bytes $from-${body.size - 1}/${body.size}")
                runCatching {
                    exchange.sendResponseHeaders(if (from > 0) 206 else 200, (body.size - from).toLong())
                    exchange.responseBody.use { out ->
                        if (first) {
                            out.write(body, 0, half)
                            out.flush()
                            release.await(20, TimeUnit.SECONDS)
                            out.write(body, half, body.size - half)
                        } else out.write(body, from, body.size - from)
                    }
                }
            }
            start()
        }
    }

    @AfterTest
    fun tearDown() {
        release.countDown()
        server.stop(0)
        workers.shutdownNow()
        DownloadsRepository.clearLocalState()
    }

    private fun item(name: String, status: DownloadStatus = DownloadStatus.Downloading, uri: String? = null) =
        DownloadItem(
            id = name, contentType = "movie", parentMetaId = name, parentMetaType = "movie", videoId = name,
            title = name, streamTitle = name, providerName = "test",
            sourceUrl = "http://127.0.0.1:${server.address.port}/video.mp4",
            localFileUri = uri, fileName = "$name.mp4", status = status,
            createdAtEpochMs = 1L, updatedAtEpochMs = 1L,
        )

    private class Run(item: DownloadItem) {
        val halfway = CountDownLatch(1)
        val done = CountDownLatch(1)
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val handle = DownloadsPlatformDownloader.start(
            DownloadPlatformRequest(item),
            onProgress = { bytes, _ -> if (bytes > 0) events.add("progress") },
            onSuccess = { _, _ -> events.add("success"); done.countDown() },
            onFailure = { events.add("failure"); done.countDown() },
            onPaused = { events.add("paused") },
        )

        fun awaitHalf(part: File, size: Int) {
            waitUntil { part.length() >= size }
        }
    }

    @Test
    fun cancellingAStalledDownloadLeavesNoPartialFileBehind() {
        val name = "cancelled-${System.nanoTime()}"
        val part = File(downloads, "$name.mp4.part")
        val run = Run(item(name))
        run.awaitHalf(part, 1)

        run.handle.cancel()
        assertTrue(DownloadsPlatformDownloader.removePartialFile("$name.mp4"))

        waitUntil { !part.exists() }
        assertFalse(part.exists(), "the unfinished file stayed on disk")
    }

    @Test
    fun aCancelledTransferReportsNothingMore() {
        val name = "paused-${System.nanoTime()}"
        val part = File(downloads, "$name.mp4.part")
        val run = Run(item(name))
        run.awaitHalf(part, 1)

        run.handle.cancel()
        val before = run.events.size
        release.countDown()
        Thread.sleep(1_000)

        assertEquals(emptyList(), run.events.drop(before))
    }

    @Test
    fun resumingAfterAPauseMidStallSavesTheWholeFileOnce() {
        val name = "resumed-${System.nanoTime()}"
        val part = File(downloads, "$name.mp4.part")
        val first = Run(item(name))
        first.awaitHalf(part, 1)

        first.handle.cancel()
        val second = Run(item(name))
        release.countDown()

        assertTrue(second.done.await(15, TimeUnit.SECONDS), "the resumed download never finished")
        Thread.sleep(500)
        assertContentEquals(body, File(downloads, "$name.mp4").readBytes())
        assertFalse(part.exists())
    }

    @Test
    fun deletingADownloadAnotherProgramHoldsOpenKeepsItListed() {
        if (!System.getProperty("os.name").startsWith("Windows")) return // Only Windows refuses the delete.
        val name = "playing-${System.nanoTime()}"
        val file = File(downloads, "$name.mp4").apply { writeBytes(body) }
        save(item(name, DownloadStatus.Completed, file.toURI().toString()))

        FileInputStream(file).use {
            assertFalse(DownloadsRepository.cancelDownload(name))
            assertTrue(DownloadsRepository.uiState.value.items.any { it.id == name })
        }
        assertTrue(DownloadsRepository.cancelDownload(name))
        assertFalse(file.exists())
    }

    /** The app's own player lets Windows delete the file it has open, so nothing is left behind, as on the TV. */
    @Test
    fun deletingADownloadTheAppIsPlayingRemovesTheEntryAndTheFile() {
        val mpv = LibMpv.instance
        assumeTrue("needs libmpv", mpv != null)
        checkNotNull(mpv)
        val name = "in-player-${System.nanoTime()}"
        val file = File(downloads, "$name.mp4")
        file.writeBytes(javaClass.getResourceAsStream("/preview-green.ts")!!.readBytes())
        save(item(name, DownloadStatus.Completed, file.toURI().toString()))
        val player = checkNotNull(mpv.mpv_create())
        try {
            // Paused and uncached, so the player still needs the file when it is deleted.
            for ((option, value) in listOf("vo" to "null", "ao" to "null", "pause" to "yes", "cache" to "no"))
                mpv.mpv_set_option_string(player, option, value)
            assertEquals(0, mpv.mpv_initialize(player))
            assertEquals(0, mpv.mpv_command(player, arrayOf("loadfile", file.absolutePath)))
            var loaded = false
            waitUntil { loaded = loaded || mpv.mpv_wait_event(player, 0.1)?.getInt(0) == LibMpv.EVENT_FILE_LOADED; loaded }
            assertTrue(loaded, "the player did not open the file")

            assertTrue(DownloadsRepository.cancelDownload(name))
            assertTrue(DownloadsRepository.uiState.value.items.none { it.id == name })
            assertTrue(downloads.list().orEmpty().none { it == file.name }, "the file was left on disk")
        } finally {
            mpv.mpv_terminate_destroy(player)
        }
    }

    @Test
    fun deletingADownloadWhoseFileIsAlreadyGoneRemovesIt() {
        val name = "gone-${System.nanoTime()}"
        save(item(name, DownloadStatus.Completed, File(downloads, "$name.mp4").toURI().toString()))

        assertTrue(DownloadsRepository.cancelDownload(name))
        assertTrue(DownloadsRepository.uiState.value.items.none { it.id == name })
    }

    private fun save(item: DownloadItem) {
        DownloadsRepository.clearLocalState()
        DownloadsStorage.savePayload(
            """{"items":[${kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(DownloadItem.serializer(), item)}]}""",
        )
    }
}

private fun waitUntil(millis: Long = 10_000, done: () -> Boolean) {
    val deadline = System.currentTimeMillis() + millis
    while (!done() && System.currentTimeMillis() < deadline) Thread.sleep(20)
}
