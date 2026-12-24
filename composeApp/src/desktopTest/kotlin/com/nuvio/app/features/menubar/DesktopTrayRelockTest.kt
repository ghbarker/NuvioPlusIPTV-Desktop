package com.nuvio.app.features.menubar

import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.parental.ParentalControls
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopTrayRelockTest {
    private val settings = LiveTvSettings(parentalPin = "1234")

    private fun locked() = ParentalControls.isLocked("p::Late", "Late", settings, setOf("p::Late"))

    @Test fun comingBackFromTheTrayLocksWhatThePinOpened() {
        try {
            DesktopMenuBarMode.windowOpen.value = true
            assertTrue(ParentalControls.unlock("p::Late", "1234", settings))
            DesktopMenuBarMode.openWindow(null)
            assertFalse(locked(), "a window that was already open stays unlocked")
            DesktopMenuBarMode.windowOpen.value = false
            DesktopMenuBarMode.openWindow(null)
            assertTrue(locked())
        } finally {
            DesktopMenuBarMode.windowOpen.value = true
            ParentalControls.relock()
        }
    }
}
