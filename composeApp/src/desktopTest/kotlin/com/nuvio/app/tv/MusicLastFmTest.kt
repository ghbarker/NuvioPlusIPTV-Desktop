/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicLastFmTest {
    @Test
    fun listensCountOnlyActualPlaybackAndEmitAtMostOnce() {
        val song = LastFmTrack("A track", "An artist", "An album")
        val tracker = LastFmListen(1_700_000_000)
        assertNull(tracker.sample(song, 0, 60_000, 0, eligible = true))
        assertNull(tracker.sample(song, 25_000, 60_000, 1_000, eligible = false))
        assertNull(tracker.sample(song, 25_000, 60_000, 2_000, eligible = true))
        assertNull(tracker.sample(song, 25_000, 60_000, 3_000, eligible = true))
        assertNull(tracker.sample(song, 26_000, 60_000, 14_000, eligible = true))
        for (second in 1..28) {
            assertNull(tracker.sample(song, 26_000L + second * 1000, 60_000, 14_000L + second * 1000, eligible = true))
        }
        assertEquals(LastFmPlay(song, 1_700_000_000, 60),
            tracker.sample(song, 55_000, 60_000, 43_000, eligible = true))
        assertNull(tracker.sample(song, 56_000, 60_000, 44_000, eligible = true))
    }

    @Test
    fun apiUsesTheDesktopAuthorizationFlowAndPostsOnlyScrobbleMetadata() = runBlocking {
        val sent = mutableListOf<Pair<String, Map<String, String>>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { request ->
            request.use {
                val raw = request.requestURI.rawQuery ?: request.requestBody.reader().readText()
                val fields = raw.split('&').associate { field ->
                    URLDecoder.decode(field.substringBefore('='), Charsets.UTF_8) to
                        URLDecoder.decode(field.substringAfter('='), Charsets.UTF_8)
                }
                synchronized(sent) { sent += request.requestMethod to fields }
                val body = when (fields.getValue("method")) {
                    "auth.getToken" -> """{"token":"aTestToken"}"""
                    "auth.getSession" -> """{"session":{"name":"fixture","key":"fixture-session"}}"""
                    "track.scrobble" -> """{"scrobbles":{"@attr":{"accepted":1}}}"""
                    else -> error("Unexpected method")
                }.encodeToByteArray()
                request.sendResponseHeaders(200, body.size.toLong())
                request.responseBody.write(body)
            }
        }
        server.start()
        try {
            val api = MusicLastFmApi("fixture-key", "fixture-secret",
                "http://127.0.0.1:${server.address.port}/".toHttpUrl(), OkHttpClient())
            val token = assertNotNull(api.token())
            assertEquals("www.last.fm", api.approvalUrl(token).host)
            assertEquals("aTestToken", api.approvalUrl(token).queryParameter("token"))
            val account = assertNotNull(api.session(token))
            assertEquals("fixture", account.user)
            assertTrue(api.scrobble(account, LastFmPlay(LastFmTrack("A & B", "アーティスト", "Album"), 42, 90)))
            val recorded = synchronized(sent) { sent.toList() }
            assertEquals(listOf("GET", "GET", "POST"), recorded.map { it.first })
            val post = recorded.last().second
            assertEquals("A & B", post["track"])
            assertEquals("アーティスト", post["artist"])
            assertEquals("42", post["timestamp"])
            assertEquals("fixture-session", post["sk"])
            assertEquals("94cbc6010d16ec5bea8445363e5f908e", post["api_sig"])
            assertTrue(recorded.none { (_, fields) -> fields.values.contains("fixture-secret") })
        } finally {
            server.stop(0)
        }
    }
    @Test
    fun expiredSessionsAndOfflineEndpointsDoNotReportSuccessfulScrobbles() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val body = """{"error":9,"message":"Invalid session key"}""".encodeToByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            }
        }
        server.start()
        val endpoint = "http://127.0.0.1:${server.address.port}/".toHttpUrl()
        val api = MusicLastFmApi("fixture-key", "fixture-secret", endpoint, OkHttpClient())
        val play = LastFmPlay(LastFmTrack("Track", "Artist", ""), 42, 60)
        val account = LastFmSession("fixture", "expired")
        try {
            assertEquals(false, api.scrobble(account, play))
        } finally {
            server.stop(0)
        }
        assertEquals(false, api.scrobble(account, play))
    }

}
