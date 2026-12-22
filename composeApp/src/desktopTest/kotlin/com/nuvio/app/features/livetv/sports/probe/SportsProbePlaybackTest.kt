/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports.probe

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SportsProbePlaybackTest {
    @Test fun decoderReceivesRequiredPublicHeaders() = runBlocking {
        assumeTrue("Native player is not available", sportsProbeSupported)
        val fixture = listOf(
            Path.of("testFixtures/subtitles/video.mp4"),
            Path.of("../testFixtures/subtitles/video.mp4"),
        ).first { Files.isRegularFile(it) }
        val bytes = Files.readAllBytes(fixture)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 4)
        server.createContext("/video.mp4") { exchange ->
            val headers = exchange.requestHeaders
            if (headers.getFirst("Referer") != "https://example.test/" ||
                headers.getFirst("Origin") != "https://example.test" ||
                headers.getFirst("User-Agent") != "ProbeFixture") {
                exchange.sendResponseHeaders(403, -1)
            } else {
                exchange.responseHeaders.set("Content-Type", "video/mp4")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            exchange.close()
        }
        server.start()
        try {
            val result = probeSportsSource(SportsProbeSource(
                "http://127.0.0.1:${server.address.port}/video.mp4",
                mapOf("Referer" to "https://example.test/", "Origin" to "https://example.test",
                    "User-Agent" to "ProbeFixture"),
                "mp4", checkTimeoutMs = 5000,
            ))
            assertEquals(SportsProbeStatus.WORKING, result.status, result.detail)
            assertTrue(result.playbackVerified && result.width > 0 && result.height > 0)
        } finally {
            server.stop(0)
        }
    }
}
