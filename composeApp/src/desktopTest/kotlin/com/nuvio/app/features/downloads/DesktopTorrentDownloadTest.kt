package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.DesktopStorage
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopTorrentDownloadTest {
    @Test
    fun aTorrentDownloadReadsTheEnginesLocalStream() {
        val payload = "torrent video".encodeToByteArray()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/stream") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        val original = openTorrentDownload
        val opened = mutableListOf<String>()
        openTorrentDownload = { _, source, _, transfer ->
            opened += source.infoHash
            transfer("http://127.0.0.1:${server.address.port}/stream")
        }
        val fileName = "nuvio-torrent-test-${System.nanoTime()}.mkv"
        val completed = CountDownLatch(1)
        var successUri: String? = null
        var failureMessage: String? = null
        try {
            DownloadsPlatformDownloader.start(
                request = DownloadPlatformRequest(
                    DownloadItem(
                        id = "torrent-test",
                        contentType = "movie",
                        parentMetaId = "tt0000000",
                        parentMetaType = "movie",
                        videoId = "tt0000000",
                        title = "Torrent test",
                        streamTitle = "Torrent test",
                        providerName = "test",
                        sourceUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                        torrentSource = DownloadTorrentSource(infoHash = "0123456789abcdef0123456789abcdef01234567"),
                        fileName = fileName,
                        status = DownloadStatus.Downloading,
                        createdAtEpochMs = 0L,
                        updatedAtEpochMs = 0L,
                    ),
                ),
                onProgress = { _, _ -> },
                onSuccess = { uri, _ ->
                    successUri = uri
                    completed.countDown()
                },
                onFailure = { message ->
                    failureMessage = message
                    completed.countDown()
                },
                onPaused = { completed.countDown() },
            )

            assertTrue(completed.await(30, TimeUnit.SECONDS), "download did not finish")
            assertNull(failureMessage)
            assertContentEquals(payload, File(URI(successUri!!)).readBytes())
            assertEquals(1, opened.size)
        } finally {
            openTorrentDownload = original
            server.stop(0)
            File(DesktopStorage.rootDir.resolve("downloads").toFile(), fileName).delete()
        }
    }
}
