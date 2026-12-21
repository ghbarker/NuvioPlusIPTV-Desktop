/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.player

import kotlin.test.*

class WindowsLiveControlsTest {
    @Test fun onlyAdvertisedActionsReachTheCurrentOverlay() {
        val controls = WindowsLiveControls()
        var selected = ""
        controls.bind(mapOf("liveChannels" to { selected = "previous" }), null)
        assertFalse(controls.open)
        assertFalse(controls.press("liveStreams"))
        controls.bind(mapOf("liveChannels" to { selected = "current" }), null)
        assertEquals(listOf("liveChannels"), controls.buttons)
        assertTrue(controls.press("liveChannels"))
        assertEquals("current", selected)
        controls.clear()
        assertFalse(controls.press("liveChannels"))
        assertTrue(controls.buttons.isEmpty())
    }

    @Test fun backDismissesTheDrawerBeforePlaybackAndDoesNotSurviveDisposal() {
        val controls = WindowsLiveControls()
        var closed = 0
        controls.bind(emptyMap()) { closed++ }
        assertTrue(controls.open)
        assertTrue(controls.dismiss())
        controls.clear()
        assertFalse(controls.open)
        assertFalse(controls.dismiss())
        assertEquals(1, closed)
    }
}
