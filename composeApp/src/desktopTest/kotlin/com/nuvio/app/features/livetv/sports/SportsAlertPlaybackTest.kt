/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SportsAlertPlaybackTest {
    @Test fun selectionBridgesFeedGapsWithoutFollowingTheViewerToAnotherChannel() {
        val pick = "one" to "chosen"
        assertEquals("chosen", SportsAlertPlayback.watchedId("one", null, null, pick))
        assertEquals("new", SportsAlertPlayback.watchedId("one", "new", "old", pick))
        assertEquals("last", SportsAlertPlayback.watchedId("one", null, "last", pick))
        assertNull(SportsAlertPlayback.watchedId("two", null, null, pick))
        assertNull(SportsAlertPlayback.watchedId(null, "old", "last", pick))
    }

    @Test fun currentGameIsQuietEvenAtFullTimeAndOtherFinalsStillArrive() {
        val p = SportsAlertPlayback()
        val old = p.watch("game", true)
        assertFalse(p.allows("game", false))
        assertFalse(p.allows("game", true))
        assertTrue(p.allows("other", false))
        val release = p.watch("game", false)
        old()
        assertFalse(p.allows("game", true))
        assertFalse(p.allows("other", false))
        assertTrue(p.allows("other", true))
        release()
        assertTrue(p.allows("game", false))
    }

    @Test fun switchAppliesOnAnOrdinaryStationUntilPlaybackEnds() {
        val p = SportsAlertPlayback()
        val release = p.watch(null, false)
        assertFalse(p.allows("away", false))
        assertTrue(p.allows("away", true))
        release()
        assertTrue(p.allows("away", false))
    }
}
