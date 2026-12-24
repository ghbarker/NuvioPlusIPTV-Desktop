/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.livetv.ui.guidePage
import com.nuvio.app.features.livetv.ui.guideTick
import com.nuvio.app.features.p2p.P2pStreamRequest
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.p2p.P2pStreamingException
import com.nuvio.app.features.updater.AppUpdaterPlatform
import com.nuvio.app.features.updater.AppUpdaterRepository
import com.nuvio.app.features.updater.UpdateChannel
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.vpn.core.ProtectionMode
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class WindowsReleaseAndGuideTest {
    private val file = "Nuvio-Plus-IPTV-1.1.6-Windows-x64.msi"
    private val url = "https://github.com/ghbarker/NuvioPlusIPTV-Desktop/releases/download/v1.1.6/$file"
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val release = """{"tag_name":"v1.1.6","assets":[{"name":"app.apk","browser_download_url":"ignored"},
        {"name":"$file","browser_download_url":"$url","digest":"sha256:$digest"}]}"""

    @Test fun windowsSelectsMatchingChecksumOnly() {
        fun select(json: String) = AppUpdaterRepository.selectUpdate(json, UpdateChannel.STABLE, emptyList(), windows = true)
        val update = assertNotNull(select(release))
        assertEquals(url, update.assetUrl)
        assertEquals(digest, update.sha256)
        assertNull(select(release.replace(digest, "invalid")))
        assertNull(select(release.replace("v1.1.6", "v1.1.7")))
        assertNull(select(release.replace(".msi", ".exe")))
        assertNull(select(release.replace("/download/v1.1.6", "/download/v1.1.5")))
    }

    @Test fun installerSourceIsRestrictedToDesktopReleases() {
        assertEquals(url, AppUpdaterPlatform.installerUri(url, file).toString())
        for (invalid in listOf(url.replace("https:", "http:"), url.replace("ghbarker", "other"),
            url.replace("github.com", "github.com.invalid"), "$url?other", url.replace("v1.1.6/", "../"))) {
            assertFails { AppUpdaterPlatform.installerUri(invalid, file) }
        }
    }

    @Test fun changedFileAndUnknownInstallerAreRefused() {
        val temp = Files.createTempFile("nuvio-test", ".txt")
        try {
            Files.writeString(temp, "abc")
            AppUpdaterPlatform.verifyInstaller(temp, digest)
            Files.writeString(temp, "changed")
            assertFails { AppUpdaterPlatform.verifyInstaller(temp, digest) }
            assertTrue(AppUpdaterPlatform.installDownloadedUpdate(temp.toString()).isFailure)
        } finally { Files.deleteIfExists(temp) }
    }

    @Test fun protectedPlaybackRejectsDirectPeers() = runBlocking {
        if (!java.lang.Boolean.getBoolean("nuvio.test.isolated")) return@runBlocking
        val prior = WindowsPlaybackVpn.current().mode
        try {
            WindowsPlaybackVpn.setMode(ProtectionMode.HTTP_HTTPS)
            val source = P2pStreamRequest("0".repeat(40), null)
            assertFailsWith<P2pStreamingException> { P2pStreamingEngine.startStream(source) }
            assertFailsWith<P2pStreamingException> { P2pStreamingEngine.openDownloadStream(source) }
            Unit
        } finally { WindowsPlaybackVpn.setMode(prior) }
    }

    @Test fun guidePageHasBoundedOverlap() {
        assertTrue(guidePage(0, 0, 0).isEmpty())
        assertEquals(0..5, guidePage(30, 7, 6))
        val prior = guidePage(47, 10, 10000)
        val next = guidePage(48, 10, 10000)
        assertEquals(48, prior.intersect(next).size)
        assertEquals(24, (next - prior.toSet()).size)
        for (first in 0 until 10000) {
            val window = guidePage(first, 12, 10000)
            assertTrue(first in window && minOf(first + 11, 9999) in window)
            assertTrue(window.first >= 0 && window.last < 10000 && window.last - window.first < 72)
        }
    }

    @Test fun dayLabelsFollowTheDeviceRatherThanEasternTime() {
        val original = java.util.TimeZone.getDefault()
        try {
            for (zone in listOf("Europe/London", "Asia/Tokyo", "America/Los_Angeles")) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone))
                val midnight = LocalDate.of(2026, 12, 20).atStartOfDay(ZoneId.of(zone)).toInstant().toEpochMilli()
                assertTrue(guideTick(midnight, midnight - 1, "00:00").endsWith(" 00:00"), zone)
                assertEquals("01:00", guideTick(midnight + 3_600_000, midnight, "01:00"), zone)
                assertEquals("23:00", guideTick(midnight - 3_600_000, midnight - 1, "23:00"), zone)
            }
        } finally {
            java.util.TimeZone.setDefault(original)
        }
    }

    @Test fun midnightGetsNewLocalDayLabel() {
        val midnight = LocalDate.of(2026, 12, 20).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("11:59", guideTick(midnight - 1, midnight - 1000, "11:59"))
        assertTrue(guideTick(midnight, midnight - 1, "00:00").endsWith(" 00:00"))
        assertTrue(guideTick(midnight - 1, midnight, "23:59").endsWith(" 23:59"))
    }
}
