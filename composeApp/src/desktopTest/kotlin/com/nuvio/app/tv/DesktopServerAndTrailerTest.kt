/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.build.AppVersionPolicy
import com.nuvio.app.core.build.TrailerPlaybackMode
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.vpn.core.ProtectionMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.io.IOException

class DesktopServerAndTrailerTest {
    @Test
    fun windowsBuildExposesCustomSignInAndInAppTrailers() {
        assertTrue(AppFeaturePolicy.customServerConnectionsEnabled)
        assertEquals(TrailerPlaybackMode.IN_APP, AppFeaturePolicy.trailerPlaybackMode)
        assertTrue(AppFeaturePolicy.heroTrailerPlaybackSupported)
        assertTrue(AppFeaturePolicy.youTubeTrailerPlaybackEnabled)
        assertTrue(AppVersionPolicy.displayVersionName.matches(Regex("""\d+\.\d+\.\d+""")))
    }

    @Test
    fun rememberServerAcrossReadsAndSwitchBackToOfficial() {
        if (!java.lang.Boolean.getBoolean("nuvio.test.isolated")) return
        val before = ServerConfigurationStorage.loadCustom()
        val config = ServerConfiguration(
            backendUrl = "https://example.invalid",
            publishableKey = "sample",
            capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = true, watchParty = true),
            isCustom = true,
            discoveryUrl = "https://discovery.invalid",
        )
        try {
            assertTrue(ServerConfigurationStorage.saveCustom(config))
            assertEquals(config, ServerConfigurationStorage.loadCustom())
            assertTrue(ServerConfigurationStorage.useOfficial())
            assertNull(ServerConfigurationStorage.loadCustom())
        } finally {
            if (before != null) ServerConfigurationStorage.saveCustom(before) else ServerConfigurationStorage.useOfficial()
        }
    }

    @Test
    fun switchingOnProtectionInvalidatesOldPlaybackAndRequiresBothRemoteTracksToBeRelayed() {
        if (!java.lang.Boolean.getBoolean("nuvio.test.isolated")) return
        val mode = WindowsPlaybackVpn.current().mode
        try {
            WindowsPlaybackVpn.setMode(ProtectionMode.OFF)
            val direct = WindowsPlaybackVpn.current()
            WindowsPlaybackVpn.setMode(ProtectionMode.HTTP_HTTPS)
            val ticket = WindowsPlaybackVpn.current()
            assertFailsWith<IOException> { WindowsPlaybackVpn.requireCurrent(direct) }
            for (part in listOf("video", "audio")) {
                assertTrue(WindowsPlaybackVpn.requiresRelay(ticket, "https://example.invalid/$part"))
            }
        } finally {
            WindowsPlaybackVpn.setMode(mode)
        }
    }
}
