/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.livetv.model.DrmInfo
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Opt-in tests against public DRM test assets using a hidden WebView2 host. */
class ProtectedPlaybackIntegrationTest {
    @Test fun widevinePublicSample() = verify(
        "widevine",
        "https://storage.googleapis.com/shaka-demo-assets/sintel-widevine/dash.mpd",
        "https://cwip-shaka-proxy.appspot.com/no_auth",
    )

    @Test fun playReadyPublicSample() = verify(
        "playready",
        "https://test.playready.microsoft.com/media/profficialsite/tearsofsteel_4k.ism/manifest.mpd",
        "https://test.playready.microsoft.com/service/rightsmanager.asmx?cfg=(persist:false,sl:150)",
    )

    private fun verify(scheme: String, manifest: String, license: String) {
        val probe = System.getenv("NUVIO_DRM_PROBE")
        assumeTrue("Set NUVIO_DRM_PROBE to the hidden WebView2 test host", !probe.isNullOrBlank())
        WindowsProtectedPlaybackTransport.open(manifest, emptyMap(), DrmInfo(scheme, license, emptyMap())) { true }.use { transport ->
            val process = ProcessBuilder(probe!!, transport.pageUrl).redirectErrorStream(true).start()
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                error("Protected playback probe timed out for $scheme")
            }
            val result = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.exitValue(), "$scheme: $result")
            assertTrue("DRM key usable" in result, "No usable DRM key observed for $scheme")
            assertTrue("advanced after seek" in result)
        }
    }
}
