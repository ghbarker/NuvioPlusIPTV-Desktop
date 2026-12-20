// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/features/menubar/DesktopTrayMenuModelTest.kt
package com.nuvio.app.features.menubar

import kotlin.test.*

class DesktopTrayMenuModelTest {
    private val time: (Long) -> String = { "t$it" }

    @Test fun idleMenuHasOnlyTheFixedItems() {
        val model = TrayMenuModel.build(PendingWork(), nowMs = 0L, time = time)
        assertEquals("Nuvio+IPTV", model.tooltip)
        assertTrue(model.recordingLines.isEmpty())
        assertNull(model.nextLine)
        assertTrue(model.stopItems.isEmpty())
        assertFalse(model.isRecording)
    }

    @Test fun oneRecordingShowsTitleChannelEndTimeAndAStopItem() {
        val work = PendingWork(recordings = listOf(ActiveRecording("rec1", "The News", "BBC One", 5_000L)))
        val model = TrayMenuModel.build(work, nowMs = 1_000L, time = time)
        assertEquals(listOf(TrayMenuModel.Line("rec1", "● The News · BBC One · until t5000")), model.recordingLines)
        assertEquals(listOf(TrayMenuModel.Line("rec1", "Stop recording")), model.stopItems)
        assertEquals("Nuvio+IPTV · recording The News", model.tooltip)
        assertTrue(model.isRecording)
    }

    @Test fun severalRecordingsNameEachStopItem() {
        val work = PendingWork(recordings = listOf(
            ActiveRecording("a", "Film", "Ch 4", 9_000L),
            // Already past its stop time (finishing up): no "until".
            ActiveRecording("b", "Match", "Sky", 500L),
        ))
        val model = TrayMenuModel.build(work, nowMs = 1_000L, time = time)
        assertEquals(listOf("● Film · Ch 4 · until t9000", "● Match · Sky"), model.recordingLines.map { it.text })
        assertEquals(listOf("Stop recording “Film”", "Stop recording “Match”"), model.stopItems.map { it.text })
        assertEquals(listOf("a", "b"), model.stopItems.map { it.id })
        assertEquals("Nuvio+IPTV · 2 recordings", model.tooltip)
    }

    @Test fun nextItemIsTheEarliestUpcomingOfAnyKind() {
        val work = PendingWork(upcoming = listOf(
            UpcomingItem(UpcomingItem.Kind.RECORDING, "Film", "Ch 4", 90_000L),
            UpcomingItem(UpcomingItem.Kind.SPORTS_REMINDER, "ARS v CHE", null, 70_000L),
            UpcomingItem(UpcomingItem.Kind.REMINDER, "Quiz", "ITV", 80_000L),
        ))
        assertEquals("Game reminder: ARS v CHE · t70000", TrayMenuModel.build(work, 0L, time).nextLine)
        val later = work.copy(upcoming = work.upcoming.filter { it.kind != UpcomingItem.Kind.SPORTS_REMINDER })
        assertEquals("Reminder: Quiz · ITV · t80000", TrayMenuModel.build(later, 0L, time).nextLine)
        val recordingOnly = work.copy(upcoming = work.upcoming.filter { it.kind == UpcomingItem.Kind.RECORDING })
        assertEquals("Next recording: Film · Ch 4 · t90000", TrayMenuModel.build(recordingOnly, 0L, time).nextLine)
    }

    @Test fun longPastItemsAreNotShownAsNext() {
        val work = PendingWork(upcoming = listOf(
            UpcomingItem(UpcomingItem.Kind.RECORDING, "Retrying catch-up", null, 0L),
            UpcomingItem(UpcomingItem.Kind.SCORE_ALERTS, "Final", null, 600_000L),
        ))
        assertEquals("Score alerts: Final · t600000", TrayMenuModel.build(work, 300_000L, time).nextLine)
        // Still counts as work, though.
        assertTrue(work.hasWork)
    }
}
