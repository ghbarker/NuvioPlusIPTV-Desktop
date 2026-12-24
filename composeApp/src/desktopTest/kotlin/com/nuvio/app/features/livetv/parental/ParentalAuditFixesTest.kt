package com.nuvio.app.features.livetv.parental

import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.ChannelPlacement
import com.nuvio.app.features.livetv.model.CustomGroup
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.model.LiveUserState
import com.nuvio.app.features.livetv.ui.LockedChannelGate
import kotlin.test.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The lock fixes that the recording tests don't reach. */
class ParentalAuditFixesTest {
    private val settings = LiveTvSettings(parentalPin = "1234")
    private fun channel(key: String) =
        LiveChannel(key, "p", "Provider", "Fixture", null, null, null, "p::News", "News", 1, "http://stream.example.invalid/c")

    @AfterTest fun relock() = ParentalControls.relock()

    @Test fun lockingAGroupAgainTakesBackWhatThePinOpened() {
        assertTrue(ParentalControls.unlock("p::Late", "1234", settings))
        LiveTvPreferences.setGroupLocked("p::Late", true)
        try {
            assertTrue(ParentalControls.isLocked("p::Late", "Late", settings, setOf("p::Late")))
        } finally {
            LiveTvPreferences.setGroupLocked("p::Late", false)
        }
    }

    @Test fun aNewProfileOrPinLocksAgain() = runBlocking {
        assertTrue(ParentalControls.unlock("p::Late", "1234", settings))
        ParentalControls.relockOnChange(flowOf(1 to "1234", 2 to "1234"))
        assertTrue(ParentalControls.isLocked("p::Late", "Late", settings, setOf("p::Late")))
    }

    @Test fun aCopyInALockedGroupNeedsThePin() {
        val copy = channel(ChannelPlacement.keyFor("p:1", "custom:x"))
        val user = LiveUserState(customGroups = listOf(CustomGroup("custom:x", "Mine", emptyList())), lockedGroups = setOf("custom:x"))
        assertTrue(ParentalControls.channelNeedsPin(copy, settings, user))
    }

    @Test fun aReminderForALockedChannelAsksFirst() {
        val before = LiveTvPreferences.currentSettings().parentalPin
        LiveTvPreferences.updateSettings { it.copy(parentalPin = "1234") }
        LiveTvPreferences.setGroupLocked("p::News", true)
        try {
            var played = false
            val gate = LockedChannelGate()
            gate.open(channel("p:2")) { played = true }
            assertFalse(played)
            assertNotNull(gate.pending)
        } finally {
            LiveTvPreferences.setGroupLocked("p::News", false)
            LiveTvPreferences.updateSettings { it.copy(parentalPin = before) }
        }
    }
}
