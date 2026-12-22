/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.player.desktop

import kotlin.test.*

class DesktopOutputGainTest {
    @Test fun neutralGainPreservesExistingVolumeRange() {
        assertEquals(1.7f, desktopOutputVolume(1.7f, 0))
        assertEquals(0f, desktopOutputVolume(0f, 6))
    }
    @Test fun gainIsBoundedAndReversible() {
        assertTrue(desktopOutputVolume(1f, -6) in 0.49f..0.51f)
        assertEquals(2f, desktopOutputVolume(2f, 6))
        assertEquals(desktopOutputVolume(1f, -12), desktopOutputVolume(1f, -50))
    }
}
