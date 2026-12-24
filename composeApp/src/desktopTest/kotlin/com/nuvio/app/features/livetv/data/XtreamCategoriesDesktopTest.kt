/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.model.PlaylistSource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.*

/** A failed group list never passes for "this provider has no groups". */
class XtreamCategoriesDesktopTest {
    private lateinit var server: HttpServer
    private lateinit var playlist: PlaylistSource

    @BeforeTest fun setUp() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            val query = exchange.requestURI.query.orEmpty()
            val body = when {
                "get_live_categories" in query -> null
                "get_live_streams" in query -> """[{"stream_id":1,"name":"One","category_id":"a"}]"""
                else -> """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
            }?.encodeToByteArray()
            exchange.sendResponseHeaders(if (body == null) 503 else 200, body?.size?.toLong() ?: -1)
            body?.let { exchange.responseBody.write(it) }
            exchange.close()
        }
        server.start()
        playlist = PlaylistSource("one", "One", "", xtreamServer = "http://127.0.0.1:${server.address.port}",
            xtreamUsername = "user", xtreamPassword = "pass")
    }

    @AfterTest fun tearDown() = server.stop(0)

    @Test fun aFailedGroupListStopsTheUpdate() {
        assertFailsWith<XtreamCategoriesError> { runBlocking { XtreamClient().livePlaylistM3u(playlist) } }
    }

    @Test fun aFirstLoadCanStillGoAheadWithoutGroups() = runBlocking {
        assertTrue("One" in XtreamClient().livePlaylistM3u(playlist, categoriesOptional = true).m3u)
    }
}
