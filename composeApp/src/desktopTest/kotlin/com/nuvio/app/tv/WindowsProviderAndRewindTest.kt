/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.player.desktop.WindowsLiveBuffer
import com.nuvio.app.features.player.desktop.WindowsLiveBufferPolicy
import com.nuvio.app.features.player.desktop.WindowsRewindDisk
import com.nuvio.app.features.vpn.ProviderRoute
import com.nuvio.app.features.vpn.ProviderVpnInterceptor
import java.io.IOException
import kotlin.test.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody

class WindowsProviderAndRewindTest {
    private val request = Request.Builder().url("https://one.invalid/guide")
        .header("Authorization", "fixture").header("Cookie", "test").build()

    private fun reply(request: Request, location: String? = null) = Response.Builder()
        .request(request).message("Test").protocol(Protocol.HTTP_1_1).code(if (location == null) 200 else 302)
        .body("guide".toResponseBody()).apply { if (location != null) header("Location", location) }.build()

    private fun outer(route: () -> ProviderRoute?) = OkHttpClient.Builder()
        .addInterceptor(ProviderVpnInterceptor(redirects = true, route))
        .addInterceptor { error("Attempted direct access") }.build()

    @Test fun protectedRedirectKeepsTunnelAndStripsCredentials() {
        var count = 0
        var closed = 0
        val inner = OkHttpClient.Builder().addInterceptor {
            val req = it.request()
            if (count++ == 0) {
                assertEquals("fixture", req.header("Authorization"))
                reply(req, "https://two.invalid/file")
            } else {
                assertNull(req.header("Authorization"))
                assertNull(req.header("Cookie"))
                assertEquals("two.invalid", req.url.host)
                reply(req)
            }
        }.build()
        outer { ProviderRoute(inner, {}, { closed++ }) }.newCall(request).execute().use {
            assertEquals(0, closed)
            assertEquals("guide", it.body.string())
        }
        assertEquals(1, closed)
        assertEquals(2, count)
    }

    @Test fun tunnelFailureNeverUsesRegularConnection() {
        assertFailsWith<IOException> { outer { throw IOException("Unavailable") }.newCall(request).execute() }
        var closed = false
        val inner = OkHttpClient.Builder().addInterceptor { throw IOException("Disconnected") }.build()
        assertFailsWith<IOException> {
            outer { ProviderRoute(inner, {}, { closed = true }) }.newCall(request).execute()
        }
        assertTrue(closed)
    }

    @Test fun changingProfilesStopsAStreamingGuide() {
        var current = true
        var closed = false
        val inner = OkHttpClient.Builder().addInterceptor { reply(it.request()) }.build()
        outer { ProviderRoute(inner, { if (!current) throw IOException() }, { closed = true }) }
            .newCall(request).execute().use {
                current = false
                assertFailsWith<IOException> { it.body.string() }
            }
        assertTrue(closed)
    }

    @Test fun directScopeRetainsOriginalClient() {
        OkHttpClient.Builder().addInterceptor(ProviderVpnInterceptor { null })
            .addInterceptor { reply(it.request()) }.build().newCall(request).execute().use {
                assertEquals("guide", it.body.string())
            }
    }

    @Test fun diskWritesRequireExplicitConsentAndHeadroom() {
        val policy = WindowsLiveBufferPolicy(true, true, 30, false)
        val free = 4L shl 30
        assertFalse(WindowsRewindDisk.canStart(policy, free))
        val disk = policy.copy(disk = true)
        assertTrue(WindowsRewindDisk.canStart(disk, free))
        assertFalse(WindowsRewindDisk.canStart(disk.copy(enabled = false), free))
        assertFalse(WindowsRewindDisk.canStart(disk.copy(rewindAlways = false), free))
        assertFalse(WindowsRewindDisk.canStart(disk, free - 1))
        assertTrue(WindowsRewindDisk.needsMemory(1L shl 30, ""))
        assertTrue(WindowsRewindDisk.needsMemory(free, """{"file-cache-bytes":8589934592}"""))
        assertFalse(WindowsRewindDisk.needsMemory(free, """{"file-cache-bytes":8589934591}"""))
    }

    @Test fun cacheWindowUsesActualRangesAndConfiguredMinutes() {
        val buffer = WindowsLiveBuffer(WindowsLiveBufferPolicy(true, true, 1, false, true), false)
        val state = """{"seekable-ranges":[{"start":1,"end":5},{"start":10,"end":100}]}"""
        assertEquals(40000L..99900L, buffer.seekRange(95000L) { state })
        assertNull(buffer.seekRange(7000L) { state })
        buffer.discard()
        assertNull(buffer.seekRange(95000L) { state })
    }
}
