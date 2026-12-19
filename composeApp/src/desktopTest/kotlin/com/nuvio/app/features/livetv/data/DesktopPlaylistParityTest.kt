/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.model.*
import kotlin.test.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.SocketTimeoutException

class DesktopPlaylistParityTest {
    private val source = PlaylistSource(
        "events", "Events", "", xtreamServer = "https://primary.invalid",
        xtreamUsername = "demo", xtreamPassword = "test",
        xtreamBackupHosts = listOf("https://alternate.invalid"), sportsOnly = true,
    )

    @Test fun sportsOnlySurvivesRoundTripWithoutDisablingImports() {
        val saved = LiveTvCodec.decodePlaylists(LiveTvCodec.encodePlaylists(listOf(source))).single()
        assertTrue(saved.sportsOnly && saved.liveEnabled)
        assertEquals(source.xtreamBackupHosts, saved.xtreamBackupHosts)
        assertFalse(LiveTvCodec.decodePlaylists("""[{"id":"old","name":"Existing","url":""}]""").single().sportsOnly)
    }

    @Test fun providerFillerIsNotAListingEvenWithADescription() {
        val slot = LiveChannel("slot", "events", "Events", "ESPN+ 511", null, null, null, "e", "Events", 1, "")
        val filler = EpgProgram(0L, 60_000L, "No scheduled event", "Waiting for broadcast")
        assertEquals(GuideCoverage.PLACEHOLDER, guideCoverage(slot, listOf(filler), 1L, 500L))
        assertEquals(GuideCoverage.LISTINGS, guideCoverage(slot, listOf(filler.copy(title = "Pittsburgh at Buffalo")), 1L, 500L))
        assertEquals(GuideCoverage.MISSING, guideCoverage(slot, emptyList(), 1L, 500L))
    }

    @Test fun routingFollowsAccountAndStopsOnLoginFailure() {
        for (status in listOf(401, 403, 503, 0)) {
            val routes = XtreamEndpoints().apply { update(listOf(source)) }
            val hosts = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor(routes.interceptor).addInterceptor { chain ->
                val req = chain.request()
                hosts += req.url.host
                val code = if (req.url.host == "primary.invalid") status else 200
                if (code == 0) throw SocketTimeoutException()
                Response.Builder().request(req).code(code).protocol(Protocol.HTTP_1_1)
                    .message("test").body("".toResponseBody()).build()
            }.build()
            val request = Request.Builder().url("https://primary.invalid/live/demo/test/22.ts").build()
            val recoverable = status == 503 || status == 0
            client.newCall(request).execute().use { assertEquals(if (recoverable) 200 else status, it.code) }
            val expected = if (recoverable) listOf("primary.invalid", "alternate.invalid") else listOf("primary.invalid")
            assertEquals(expected, hosts)
            assertEquals(expected.last(), routes.attempts("https://primary.invalid/xmltv.php?username=demo&password=test").first().url.host)
            assertTrue(routes.attempts("https://primary.invalid/live/other/test/22.ts").isEmpty())
            routes.update(emptyList())
            assertTrue(routes.attempts(request.url.toString()).isEmpty())
        }
    }
}
