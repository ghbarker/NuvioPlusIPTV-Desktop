package com.nuvio.app.tv

import com.nuvio.app.features.livetv.ui.WindowsGuidePosition
import com.nuvio.app.features.livetv.ui.windowsGuideReadWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowsGuideViewportTest {
    private val hour = 3_600_000L

    @Test
    fun timeReadsCoverViewportWithOverlapOnBothSides() {
        val start = 100 * hour
        val end = 124 * hour
        val earlier = windowsGuideReadWindow(start, end, 109 * hour, 3 * hour)
        val sameBlock = windowsGuideReadWindow(start, end, 109 * hour + 50, 3 * hour)
        val later = windowsGuideReadWindow(start, end, 110 * hour, 3 * hour)
        assertEquals(earlier, sameBlock)
        assertTrue(earlier.start < 109 * hour)
        assertTrue(earlier.end > 112 * hour)
        assertTrue(later.start < earlier.end)
        assertTrue(later.end - later.start < end - start)
    }

    @Test
    fun timeReadsStopAtPageBoundaries() {
        val start = 100 * hour
        val end = 124 * hour
        assertEquals(start, windowsGuideReadWindow(start, end, start, 3 * hour).start)
        assertEquals(end, windowsGuideReadWindow(start, end, end - hour, 3 * hour).end)
    }

    @Test
    fun positionRestoresChannelByStableIdentityWithinSameProfileAndGroup() {
        val position = savedPosition()
        assertTrue(position.matches(3, "playlist", "LAST", "custom"))
        assertFalse(position.matches(4, "playlist", "LAST", "custom"))
        assertFalse(position.matches(3, "other", "LAST", "custom"))
        assertFalse(position.matches(3, "playlist", "FAVORITES", "custom"))
        assertFalse(position.matches(3, "playlist", "LAST", "other"))
        assertEquals(2, position.firstRow(listOf("north", "west", "saved")))
        assertEquals(0, position.firstRow(listOf("north", "west")))
    }

    @Test
    fun positionRetainsCalendarTimeOnlyWhileWithinCurrentGuideExtent() {
        val position = savedPosition()
        assertEquals(1, position.page(100 * hour, 4 * hour, 3))
        assertEquals(0, position.page(104 * hour, 4 * hour, 3))
        assertEquals(null, position.page(100 * hour, 4 * hour, 1))
        assertEquals(null, position.page(132 * hour, 4 * hour, 3))
    }

    private fun savedPosition() = WindowsGuidePosition(
        profileGeneration = 3,
        playlist = "playlist",
        openingGroup = "LAST",
        group = "custom",
        firstChannel = "saved",
        firstOffset = 10,
        channel = "saved",
        programStart = 125 * hour,
        time = 125 * hour,
    )
}
