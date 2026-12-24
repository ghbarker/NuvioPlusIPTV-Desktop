// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/features/menubar/DesktopMenuBarPolicyTest.kt
package com.nuvio.app.features.menubar

import com.nuvio.app.features.menubar.DesktopMenuBarPolicy.CloseAction
import kotlin.test.*

class DesktopMenuBarPolicyTest {
    @Test fun keepRecordingThroughDispatchSaveAndUploadButNeverStopCompletedFiles() {
        val timer = DesktopMenuBarPolicy.AutoQuit(graceMs = 10)
        val steps = listOf(PendingWork(starting = 1), PendingWork(writers = 1),
            PendingWork(converting = true), PendingWork(scanning = true), PendingWork(uploading = true))
        steps.forEachIndexed { i, work ->
            assertEquals(DesktopMenuBarPolicy.CloseAction.HIDE, DesktopMenuBarPolicy.closeAction(work, true, false))
            assertTrue(work.quitWarning)
            assertFalse(timer.update(true, false, work, i * 60_000L))
            val tray = TrayMenuModel.build(work, 0) { "" }
            assertTrue(tray.recordingLines.isNotEmpty())
            assertTrue(tray.stopItems.isEmpty())
        }
        assertFalse(timer.update(true, false, PendingWork(), 250_000))
        assertTrue(timer.update(true, false, PendingWork(), 250_010))
        assertFalse(PendingWork().quitWarning)
        fun queued(kind: UpcomingItem.Kind) = PendingWork(upcoming = listOf(UpcomingItem(kind, "Game", null, 42)))
        assertTrue(queued(UpcomingItem.Kind.RECORDING).quitWarning)
        assertFalse(queued(UpcomingItem.Kind.REMINDER).quitWarning)
    }

    private val nothing = PendingWork()
    private val recording = PendingWork(recordings = listOf(ActiveRecording("rec1", "News", "BBC One", 2_000L)))
    private val finalising = PendingWork(writers = 1)
    private val scheduled = PendingWork(upcoming = listOf(UpcomingItem(UpcomingItem.Kind.RECORDING, "Film", "Ch 4", 5_000L)))
    private val reminder = PendingWork(upcoming = listOf(UpcomingItem(UpcomingItem.Kind.REMINDER, "Quiz", "ITV", 5_000L)))
    private val gameReminder = PendingWork(upcoming = listOf(UpcomingItem(UpcomingItem.Kind.SPORTS_REMINDER, "ARS v CHE", null, 5_000L)))
    private val scoreAlerts = PendingWork(upcoming = listOf(UpcomingItem(UpcomingItem.Kind.SCORE_ALERTS, "ARS v CHE", null, 5_000L)))
    private val liveGame = PendingWork(liveGames = 1)

    @Test fun musicTransfersKeepTheTrayRunningOnlyAfterOptIn() {
        val transfer = PendingWork(musicTransfers = true)
        val optedIn = transfer.copy(keepMusicTransfers = true)
        assertTrue(transfer.quitWarning)
        assertEquals(DesktopMenuBarPolicy.CloseAction.QUIT, DesktopMenuBarPolicy.closeAction(transfer, true, false))
        assertEquals(DesktopMenuBarPolicy.CloseAction.HIDE, DesktopMenuBarPolicy.closeAction(optedIn, true, false))
        assertEquals(DesktopMenuBarPolicy.CloseAction.QUIT, DesktopMenuBarPolicy.closeAction(optedIn, false, false))
    }

    @Test fun closeHidesForEachKindOfPendingWork() {
        listOf(recording, finalising, PendingWork(movingRecordings = true), scheduled).forEach { work ->
            assertTrue(work.hasWork, "$work")
            assertEquals(CloseAction.HIDE, DesktopMenuBarPolicy.closeAction(work, traySupported = true, resident = false), "$work")
        }
    }

    @Test fun remindersAndGamesDoNotKeepAClosedAppRunningUnlessCloseToTrayIsOn() {
        listOf(reminder, gameReminder, scoreAlerts, liveGame).forEach { work ->
            assertEquals(CloseAction.QUIT, DesktopMenuBarPolicy.closeAction(work, traySupported = true, resident = false), "$work")
            assertEquals(CloseAction.HIDE, DesktopMenuBarPolicy.closeAction(work, traySupported = true, resident = true), "$work")
        }
    }

    @Test fun closeQuitsWithNothingPending() {
        assertFalse(nothing.hasWork)
        assertEquals(CloseAction.QUIT, DesktopMenuBarPolicy.closeAction(nothing, traySupported = true, resident = false))
    }

    @Test fun closeQuitsWithoutATrayEvenWhileRecording() {
        assertEquals(CloseAction.QUIT, DesktopMenuBarPolicy.closeAction(recording, traySupported = false, resident = false))
        assertEquals(CloseAction.QUIT, DesktopMenuBarPolicy.closeAction(nothing, traySupported = false, resident = true))
    }

    @Test fun loginLaunchStaysInTheMenuBarWithNothingPending() {
        assertEquals(CloseAction.HIDE, DesktopMenuBarPolicy.closeAction(nothing, traySupported = true, resident = true))
    }

    @Test fun backgroundStartupStartsHiddenOnlyWithATray() {
        assertTrue(DesktopMenuBarPolicy.isBackgroundLaunch(arrayOf("--background")))
        assertTrue(DesktopMenuBarPolicy.isBackgroundLaunch(arrayOf("nuvio://x", " --background ")))
        assertFalse(DesktopMenuBarPolicy.isBackgroundLaunch(arrayOf()))
        assertFalse(DesktopMenuBarPolicy.isBackgroundLaunch(arrayOf("--backgrounds")))
        assertTrue(DesktopMenuBarPolicy.startHidden(backgroundLaunch = true, traySupported = true))
        assertFalse(DesktopMenuBarPolicy.startHidden(backgroundLaunch = true, traySupported = false))
        assertFalse(DesktopMenuBarPolicy.startHidden(backgroundLaunch = false, traySupported = true))
    }

    @Test fun secondLaunchAsksForTheWindowButALoginLaunchDoesNot() {
        assertContentEquals(arrayOf(DesktopMenuBarPolicy.OPEN_URL), DesktopMenuBarPolicy.forwardedArgs(arrayOf()))
        assertContentEquals(arrayOf("nuvio://livetv/sports", DesktopMenuBarPolicy.OPEN_URL),
            DesktopMenuBarPolicy.forwardedArgs(arrayOf("nuvio://livetv/sports")))
        assertContentEquals(arrayOf("--background"), DesktopMenuBarPolicy.forwardedArgs(arrayOf("--background")))
        assertContentEquals(arrayOf(DesktopMenuBarPolicy.OPEN_URL), DesktopMenuBarPolicy.forwardedArgs(arrayOf(DesktopMenuBarPolicy.OPEN_URL)))
        assertTrue(DesktopMenuBarPolicy.isOpenWindowUrl(" NUVIO://open-window "))
        assertFalse(DesktopMenuBarPolicy.isOpenWindowUrl("nuvio://livetv/sports"))
    }

    @Test fun arrivalReopensAndRequestsFocusBeforeDispatchingTheLink() {
        val mode = DesktopMenuBarMode
        val wasOpen = mode.windowOpen.value
        val focusRequests = mode.focusRequests.intValue
        val link = "nuvio://livetv/sports"
        try {
            mode.windowOpen.value = false
            var handled = false
            mode.onArrival(arrayOf(link, DesktopMenuBarPolicy.OPEN_URL)) { links ->
                assertTrue(mode.windowOpen.value)
                assertEquals(focusRequests + 1, mode.focusRequests.intValue)
                assertContentEquals(arrayOf(link), links)
                handled = true
            }
            assertTrue(handled)
        } finally {
            mode.windowOpen.value = wasOpen
            mode.focusRequests.intValue = focusRequests
        }
    }

    @Test fun autoQuitWaitsForTheGracePeriodOnceNothingIsLeft() {
        val quit = DesktopMenuBarPolicy.AutoQuit(graceMs = 30_000L)
        assertFalse(quit.update(hidden = true, resident = false, work = recording, nowMs = 0L))
        assertNull(quit.dueAtMs())
        // The recording just finished: the clock starts, nothing happens inside the grace period.
        assertFalse(quit.update(hidden = true, resident = false, work = nothing, nowMs = 1_000L))
        assertEquals(31_000L, quit.dueAtMs())
        assertFalse(quit.update(hidden = true, resident = false, work = nothing, nowMs = 30_999L))
        assertTrue(quit.update(hidden = true, resident = false, work = nothing, nowMs = 31_000L))
    }

    @Test fun autoQuitRestartsWhenWorkReturnsOrTheWindowOpens() {
        val quit = DesktopMenuBarPolicy.AutoQuit(graceMs = 30_000L)
        assertFalse(quit.update(hidden = true, resident = false, work = nothing, nowMs = 0L))
        // A writer still finalising the file resets the clock.
        assertFalse(quit.update(hidden = true, resident = false, work = finalising, nowMs = 20_000L))
        assertFalse(quit.update(hidden = true, resident = false, work = nothing, nowMs = 40_000L))
        assertFalse(quit.update(hidden = true, resident = false, work = nothing, nowMs = 69_999L))
        // The window is open: never quit by itself.
        assertFalse(quit.update(hidden = false, resident = false, work = nothing, nowMs = 100_000L))
        assertFalse(quit.update(hidden = true, resident = false, work = nothing, nowMs = 110_000L))
        assertTrue(quit.update(hidden = true, resident = false, work = nothing, nowMs = 140_000L))
    }

    @Test fun loginLaunchNeverQuitsByItself() {
        val quit = DesktopMenuBarPolicy.AutoQuit(graceMs = 30_000L)
        assertFalse(quit.update(hidden = true, resident = true, work = nothing, nowMs = 0L))
        assertFalse(quit.update(hidden = true, resident = true, work = nothing, nowMs = 10_000_000L))
    }

    @Test fun quitAsksOnlyWhileRecording() {
        assertEquals(DesktopMenuBarPolicy.QuitDecision.QUIT,
            DesktopMenuBarPolicy.quitDecision(recordings = 0, systemShuttingDown = false, alreadyAsking = false))
        assertEquals(DesktopMenuBarPolicy.QuitDecision.ASK,
            DesktopMenuBarPolicy.quitDecision(recordings = 1, systemShuttingDown = false, alreadyAsking = false))
        assertEquals(DesktopMenuBarPolicy.QuitDecision.ASK,
            DesktopMenuBarPolicy.quitDecision(recordings = 3, systemShuttingDown = false, alreadyAsking = false))
    }

    @Test fun shutdownStopsRecordingsWithoutAsking() {
        assertEquals(DesktopMenuBarPolicy.QuitDecision.STOP_AND_QUIT,
            DesktopMenuBarPolicy.quitDecision(recordings = 1, systemShuttingDown = true, alreadyAsking = false))
        assertEquals(DesktopMenuBarPolicy.QuitDecision.QUIT,
            DesktopMenuBarPolicy.quitDecision(recordings = 0, systemShuttingDown = true, alreadyAsking = false))
    }

    @Test fun aSecondQuitWhileAskingCannotConfirmOnTheUsersBehalf() {
        assertEquals(DesktopMenuBarPolicy.QuitDecision.KEEP_ASKING,
            DesktopMenuBarPolicy.quitDecision(recordings = 1, systemShuttingDown = false, alreadyAsking = true))
    }
}
