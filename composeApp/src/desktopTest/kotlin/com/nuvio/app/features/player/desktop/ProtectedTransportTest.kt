/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.livetv.model.DrmInfo
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import kotlin.test.*

class ProtectedTransportTest {
    private val source = "https://example.invalid/item.mpd"

    @Test fun providerHeadersStayInProcessAndRevocationBlocksTheSession() {
        for ((scheme, id) in mapOf("playready" to "com.microsoft.playready.recommendation", "widevine" to "com.widevine.alpha")) {
            val drm = DrmInfo(scheme, "https://license.invalid/test", mapOf("X-Demo" to "private-license-value"))
            var allowed = true
            WindowsProtectedPlaybackTransport.open(source, mapOf("X-Test" to "private-session-value"), drm) { allowed }.use { server ->
                fun get(name: String, code: Int = 200): String {
                    val url = URI(server.pageUrl).resolve(name).toURL()
                    val connection = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                    connection.connectTimeout = 3000
                    connection.readTimeout = 3000
                    return try {
                        assertEquals(code, connection.responseCode)
                        if (code == 200) connection.inputStream.bufferedReader().use { it.readText() } else ""
                    } finally { connection.disconnect() }
                }
                val setup = get("bootstrap")
                assertTrue(id in setup)
                assertFalse("license.invalid" in setup || "private-" in setup)
                val html = get("index.html")
                assertTrue("id=\"audio\"" in html && "id=\"text\"" in html)
                get("license", 405)
                get("bootstrap?unexpected", 404)
                allowed = false
                get("bootstrap", 404)
            }
            assertFailsWith<IllegalStateException> {
                WindowsProtectedPlaybackTransport.open(source, emptyMap(), drm) { false }.close()
            }
        }
    }
}
