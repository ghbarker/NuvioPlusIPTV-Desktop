/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.usenet

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.player.ExternalPlayerPlaybackRequest
import com.nuvio.vpn.core.ProtectionMode
import com.nuvio.app.features.player.ExternalPlayerPlatform
import kotlin.test.*

class WindowsUsenetTest {
    @Test
    fun credentialsAreLocalProtectedAndScopedToOneProfile() {
        if (!DesktopUsenetEngineBinary.isAvailable) return
        val testId = -987611
        val store = DesktopStorage.store("nuvio_usenet_sources")
        assertNull(store.getString("profile_$testId"))
        val source = UsenetSourceConfiguration(providers = listOf(
            UsenetProvider(name = "Test", host = "news.example.invalid", username = "local-test", password = "test-credential")
        ))
        val storage = DesktopUsenetSourceStorage()
        try {
            storage.update(testId, source)
            val saved = assertNotNull(store.getString("profile_$testId"))
            assertFalse(saved.contains("test-credential"))
            assertEquals(source, DesktopUsenetSourceStorage().read(testId))
            assertTrue(DesktopUsenetSourceStorage().read(testId - 1).providers.isEmpty())
        } finally {
            storage.removeProfile(testId)
        }
        assertNull(store.getString("profile_$testId"))
    }

    @Test
    fun playbackProtectionPreventsNetworkHandoffAndEngineLaunch() {
        if (System.getProperty("nuvio.test.isolated") != "true") return
        val previous = WindowsPlaybackVpn.current().mode
        try {
            WindowsPlaybackVpn.setMode(ProtectionMode.HTTP_HTTPS)
            assertFalse(ExternalPlayerPlatform.canHandOff(
                ExternalPlayerPlaybackRequest("https://example.invalid/movie", "Test")
            ))
            val host = DesktopUsenetEngineHost()
            assertFailsWith<UsenetPreparationException> { host.start("{}") {} }
            assertFalse(host.isRunning())
        } finally {
            WindowsPlaybackVpn.setMode(previous)
        }
    }
}
