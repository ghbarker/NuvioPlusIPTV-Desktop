package com.nuvio.app.features.livetv

import com.nuvio.app.features.livetv.model.ChannelPlacement
import com.nuvio.app.features.livetv.model.EpgAssignment
import com.nuvio.app.features.livetv.ondemand.OnDemandPlayback
import com.nuvio.app.features.livetv.ondemand.OnDemandRepository
import com.nuvio.app.features.livetv.ondemand.VodContinueTwins
import com.nuvio.app.features.livetv.ondemand.VodEpisode
import com.nuvio.app.features.livetv.record.LiveTvRecorder
import com.nuvio.app.features.livetv.record.LiveTvRecording
import com.nuvio.app.features.livetv.record.RecordingStatus
import com.nuvio.app.features.livetv.sports.ScoringPlay
import com.nuvio.app.features.livetv.ui.editedName
import com.nuvio.app.features.livetv.ui.sports.playScore
import com.nuvio.app.features.livetv.ui.stillWanted
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** The smaller Windows against TV fixes that need no screen. */
class AuditFixesDesktopTest {
    private fun episodes(season: Int, count: Int) =
        (1..count).map { VodEpisode(season, it, "$season-$it", "mp4", "E$it", null, null, "http://example.invalid/$it") }

    @Test fun anotherSeasonsListDoesntStandInForTheOneAsked() {
        assertFalse(OnDemandRepository.flatListCovers(episodes(5, 10), 2))
        assertFalse(OnDemandRepository.flatListCovers(episodes(1, 10), 2))
        assertTrue(OnDemandRepository.flatListCovers(episodes(1, 200), 2))
    }

    @Test fun aCopyOfAnUnassignedChannelCanBeAutomatic() {
        val copy = ChannelPlacement.keyFor("p:1", "group")
        val picks = mapOf("p:1" to EpgAssignment.None)
        assertEquals(EpgAssignment.Automatic, EpgAssignment.automaticFor(copy, picks))
        assertNull(EpgAssignment.automaticFor(copy, emptyMap()))
        assertNull(EpgAssignment.automaticFor("p:1", picks))
    }

    @Test fun anEmptiedNameKeepsTheOldOne() {
        assertEquals("Home", editedName("  ", "Home", "Xtream"))
        assertEquals("Work", editedName("Work", "Home", "Xtream"))
        assertEquals("Xtream", editedName("", "", "Xtream"))
    }

    @Test fun aReplacedSearchStopsInsteadOfAnswering() = runBlocking {
        var answered = false
        val gate = CompletableDeferred<Unit>()
        val search = launch {
            // Like a search that doesn't notice it was cancelled.
            stillWanted { withContext(NonCancellable) { gate.await() }; "old" }
            answered = true
        }
        yield()
        search.cancel()
        gate.complete(Unit)
        search.cancelAndJoin()
        assertFalse(answered)
    }

    @Test fun aRecordingsErrorTextHidesTheSignIn() {
        val rec = LiveTvRecording(id = "audit-redact", channelKey = "k", channelName = "Fixture", channelLogo = null,
            title = "Show", programStartMs = 0, programStopMs = 1, startedAtMs = 0, stopAtMs = 1, dir = "none/redact",
            status = RecordingStatus.RECORDING)
        val note = LiveTvRecorder::class.java.declaredMethods.first { it.name == "noteProblem" }.apply { isAccessible = true }
        val noted = note.invoke(LiveTvRecorder, rec, "failed to connect to http://host.example.invalid/live/someuser/somepass/5.ts") as LiveTvRecording
        assertFalse("someuser" in noted.problem!! || "somepass" in noted.problem!!, noted.problem)
        assertTrue("host.example.invalid" in noted.problem!!)
    }

    @Test fun aScoreReadsInTheScoreboardsOrder() {
        val play = ScoringPlay("1'", null, "Goal", awayScore = "1", homeScore = "2")
        assertEquals("2–1", playScore(play, homeFirst = true))
        assertEquals("1–2", playScore(play, homeFirst = false))
    }

    private fun watched(id: String, title: String, at: Long) = WatchProgressEntry(
        contentType = "movie", parentMetaId = id, parentMetaType = "movie", videoId = id, title = title,
        lastPositionMs = 1, durationMs = 10, lastUpdatedEpochMs = at)

    @Test fun aNumberThatIsntAYearKeepsTitlesApart() {
        val onDemand = OnDemandPlayback.PROVIDER_ID + ":p:movie:1"
        val kept = VodContinueTwins.collapse(listOf(watched(onDemand, "Blade Runner 2049", 2), watched("tt1", "Blade Runner", 1)))
        assertEquals(2, kept.size)
        val merged = VodContinueTwins.collapse(listOf(watched(onDemand, "Heat (1995)", 2), watched("tt2", "Heat", 1)))
        assertEquals(1, merged.size)
    }
}
