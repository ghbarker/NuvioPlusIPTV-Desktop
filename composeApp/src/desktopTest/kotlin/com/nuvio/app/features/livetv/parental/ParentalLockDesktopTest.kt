/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.parental

import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.record.LiveTvRecording
import com.nuvio.app.features.livetv.record.RecordingStatus
import com.nuvio.app.features.livetv.record.openRecordings
import kotlin.test.*

/** What stays behind the PIN: renamed groups and the recordings of locked groups. */
class ParentalLockDesktopTest {
    private val settings = LiveTvSettings(parentalPin = "1234", lockAdultContent = true)

    private fun recording(id: String, key: String, groupId: String? = null, group: String? = null) = LiveTvRecording(
        id = id, channelKey = key, channelName = "Fixture", channelLogo = null, title = "Show",
        programStartMs = 0, programStopMs = 1, startedAtMs = 0, stopAtMs = 1, dir = "none/$id",
        status = RecordingStatus.DONE, groupId = groupId, group = group)

    private fun channel(key: String, groupId: String, group: String) =
        LiveChannel(key, "p", "Provider", "Fixture", null, null, null, groupId, group, 1, "http://stream.example.invalid/$key")

    @Test fun aRenamedAdultGroupStaysLocked() {
        assertTrue(ParentalControls.isLocked("p::Adult", "Evenings", settings, emptySet()))
        assertFalse(ParentalControls.isLocked("p::Films", "Evenings", settings, emptySet()))
    }

    @Test fun recordingsOfALockedGroupAreLeftOut() {
        val channels = listOf(channel("open", "p::News", "News"), channel("locked", "p::Late", "Late"))
        val all = listOf(recording("a", "open"), recording("b", "locked"),
            recording("c", "gone", "p::News", "News"), recording("d", "gone2", "p::Late", "Late"), recording("e", "unknown"))
        assertEquals(listOf("a", "c"), openRecordings(all, channels, settings, setOf("p::Late"), unlocked = false).map { it.id })
        assertEquals(all, openRecordings(all, channels, settings, setOf("p::Late"), unlocked = true))
        assertEquals(all, openRecordings(all, channels, settings.copy(parentalPin = ""), setOf("p::Late"), unlocked = false))
    }

    @Test fun theGroupIsSavedWithTheRecording() {
        val saved = recording("a", "k", "p::Late", "Late")
        assertEquals(saved, LiveTvRecording.fromJson(saved.toJson(), saved.dir))
    }
}
