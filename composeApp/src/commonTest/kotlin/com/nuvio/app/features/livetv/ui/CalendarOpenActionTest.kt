package com.nuvio.app.features.livetv.ui

import com.nuvio.app.features.livetv.calendar.CalendarEntry
import com.nuvio.app.features.livetv.calendar.CalendarGuideHit
import com.nuvio.app.features.livetv.calendar.CalendarKind
import com.nuvio.app.features.livetv.model.EpgProgram
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarOpenActionTest {
    private val episode = CalendarEntry(
        key = "episode", kind = CalendarKind.EPISODE, contentId = "tt123", type = "series",
        title = "Test series", poster = null, background = null, dayMs = 0L,
    )

    @Test fun windowsHonorsTheSavedActionForCurrentAndUpcomingListings() {
        val live = listing(start = 50L, stop = 150L)
        val upcoming = listing(start = 150L, stop = 200L)
        assertTrue(opensOptions(hits = listOf(live)))
        assertTrue(opensOptions(hits = listOf(upcoming)))
        assertFalse(opensOptions(action = "PAGE", hits = listOf(live, upcoming)))
        assertFalse(opensOptions(windows = false, hits = listOf(live, upcoming)))
    }

    @Test fun staleAndExpiredGuideHitsDoNotRedirectToOptions() {
        assertFalse(opensOptions())
        assertFalse(opensOptions(hits = listOf(listing(50L, 150L, owner = 2))))
        assertFalse(opensOptions(hits = listOf(listing(50L, 150L, owner = null))))
        // The Windows sheet has no catch-up action.
        assertFalse(opensOptions(hits = listOf(listing(50L, 100L).copy(catchup = true))))
    }

    @Test fun entriesWithoutAShowPageStillHaveOptionsAndGamesKeepTheirRoute() {
        assertTrue(opensOptions(entry = episode.copy(contentId = "tvmaze:42"), action = "PAGE"))
        assertTrue(opensOptions(entry = episode.copy(contentId = "air|42", airingFollowId = "42"), windows = false))
        assertFalse(opensOptions(entry = episode.copy(kind = CalendarKind.GAME), hits = listOf(listing(50L, 150L))))
    }

    private fun opensOptions(
        entry: CalendarEntry = episode,
        windows: Boolean = true,
        action: String = "LIVE",
        hits: List<CalendarGuideHit> = emptyList(),
    ) = calendarEntryOpensOptions(entry, windows, action, hits, profile = 1, now = 100L)

    private fun listing(start: Long, stop: Long, owner: Int? = 1) = CalendarGuideHit(
        channelKey = "fixture", channelName = "Test channel", channelLogo = null,
        program = EpgProgram(start, stop, episode.title), ownerProfile = owner,
    )
}
