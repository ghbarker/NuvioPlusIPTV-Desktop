/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class MusicRadioTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun stationUrlsStayLocalAndRestoreForPlayback() {
        if (!com.nuvio.app.isWindows) return // Windows protects the stored URL with DPAPI.
        val store = DesktopStorage.Store("radio-test", temporary.root.toPath().resolve("radio.properties"))
        val radio = MusicRadio(store)
        assertFalse(radio.add("Bad", "file:///private"))
        assertFalse(radio.add("Bad", "https://user:pass@example.test/stream"))
        assertTrue(radio.add("Station", "https://example.test/stream?token=fixture"))
        assertFalse(store.rawGet("radio_stations").orEmpty().contains("fixture"))
        val restored = MusicRadio(store)
        val station = restored.stations.single()
        assertEquals("fixture", restored.playback(restored.track(station)).url.queryParameter("token"))
        restored.remove(station.id)
        assertTrue(MusicRadio(store).stations.isEmpty())
    }
}
