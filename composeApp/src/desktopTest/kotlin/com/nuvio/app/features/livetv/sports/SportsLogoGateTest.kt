/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.ui.sports.SportsLogoGate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SportsLogoGateTest {
    @Test fun renewedMovementCancelsPendingArtwork() = runTest {
        val gate = SportsLogoGate()
        assertFalse(gate.moving)
        gate.update(true)
        val pending = launch { gate.update(false) }
        advanceTimeBy(90)
        assertTrue(gate.moving)
        pending.cancel()
        gate.update(true)
        advanceTimeBy(100)
        assertTrue(gate.moving)
        launch { gate.update(false) }
        advanceTimeBy(99)
        assertTrue(gate.moving)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(gate.moving)
    }
}
