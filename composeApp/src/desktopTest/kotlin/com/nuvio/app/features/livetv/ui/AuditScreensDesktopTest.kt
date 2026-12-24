package com.nuvio.app.features.livetv.ui

import androidx.compose.ui.geometry.Offset
import com.nuvio.app.features.livetv.model.ChannelGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.ondemand.VodItem
import com.nuvio.app.features.livetv.ondemand.VodKind
import com.nuvio.app.features.livetv.record.LiveTvRecording
import com.nuvio.app.features.livetv.record.NetworkLibrary
import com.nuvio.app.features.livetv.record.OfflineRecordingState
import com.nuvio.app.features.livetv.record.RecordedShow
import com.nuvio.app.features.livetv.record.RecordingResume
import com.nuvio.app.features.livetv.record.RecordingStatus
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.MatchReason
import com.nuvio.app.features.livetv.sports.SportsAutoplay
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.VideoKind
import com.nuvio.app.features.livetv.sports.replayName
import com.nuvio.app.features.livetv.ui.sports.RecordDialog
import com.nuvio.app.features.livetv.ui.sports.SportsActions
import com.nuvio.app.features.livetv.ui.sports.SportsAutoplayProgress
import com.nuvio.app.features.livetv.ui.sports.SportsLeagueScreen
import com.nuvio.app.features.livetv.ui.sports.displayStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope

/** Screens changed by the Windows against TV fixes, drawn off screen with made-up data. */
class AuditScreensDesktopTest {
    private fun recording(id: String, episode: String? = null) = LiveTvRecording(
        id = id, channelKey = "k", channelName = "Fixture", channelLogo = null, title = "Show", episode = episode,
        programStartMs = 0, programStopMs = 1, startedAtMs = 0, stopAtMs = 1, dir = "none/$id", status = RecordingStatus.DONE)

    @Test fun theGroupMenusLastRowCanBeReachedInAShortWindow() {
        val group = ChannelGroup(ChannelGroup.CUSTOM_PREFIX + "audit", "Mine", 0)
        offScreen({
            GroupActionsSheet(group, manage = GroupManageActions({}, {}, {}, {}, {}, {}), onDismiss = {})
        }, height = 300) {
            until("the menu") { shows("Mine") }
            wheelDown(Offset(600f, 250f))
            until("the last row") { shows("Manage groups and channels") }
        }
    }

    @Test fun deletingOneRecordingAsksFirst() {
        var dismissed = false
        val rec = recording("audit-delete")
        offScreen({
            RecordingSheet(rec, RecordingEntry(rec), OfflineRecordingState(), NetworkLibrary.State(),
                onDismiss = { dismissed = true }, onPlay = {}, onRename = {}, onFixMatch = {})
        }) {
            click("Delete")
            until("the question") { shows("Delete \"Show\"?") }
            assertFalse(dismissed)
        }
    }

    @Test fun aShowPlaysTheFirstUnwatchedEpisodeAndCanBeMarkedWatched() {
        val one = recording("audit-show-1", "E1")
        val two = recording("audit-show-2", "E2")
        RecordingResume.markWatched(one.id)
        RecordingResume.markUnwatched(two.id)
        val played = mutableListOf<String>()
        offScreen({
            RecordedShowPage(RecordedShow("show", "Show", listOf(one, two)), poster = null,
                onPlay = { played += it.id }, onMenu = {}, onDeleteAll = {}, onClose = {})
        }) {
            click("Play · E2")
            assertEquals(listOf(two.id), played)
            click("Mark all as watched")
            until("nothing left to mark") { !shows("Mark all as watched") }
        }
    }

    @Test fun aSeriesWhoseDetailsCantBeReadStopsSpinning() {
        val item = VodItem("no-such-playlist", VodKind.SERIES, "1", "Fixture Series", null, "0", null, null, null, null, 0)
        offScreen({ OnDemandTitleSheet(item, OnDemandActions({}, { _, _, _ -> }, { _, _, _ -> }, {}, {}), onDismiss = {}) }) {
            until("what's there instead of the spinner") { shows("The provider lists no episodes for this series") }
        }
    }

    private val game = SportsEvent("audit-game", "football/nfl", 0, true, GameState.POST, "A at B", null, "Final/OT", null, null)

    private fun match(key: String, name: String, how: MatchReason = MatchReason.ChannelName) = ChannelMatch(
        LiveChannel(key, "p", "Provider", name, null, null, null, "g", "Group", 1, "http://stream.example.invalid/$key"),
        score = 1, how = how, program = null, quality = null, catchup = false)

    @Test fun hiddenScoresCoverTheStatusAndTheReplayName() {
        offScreen({
            Text("status=" + game.displayStatus(hideScores = true))
            Text("name=" + replayName(match("v", "Bears 3-0 win", MatchReason.Video(VideoKind.REPLAY, "YouTube", null)), hideScores = true))
        }) {
            until("both") { dump().contains("status=") && dump().contains("name=") }
            assertTrue("status=null" in dump(), dump())
            assertFalse("Bears 3-0 win" in dump(), dump())
        }
    }

    @Test fun thePickedRecordingChannelStaysWhenTheMatchesMove() {
        val first = match("one", "Channel One")
        val second = match("two", "Channel Two")
        val matches = mutableStateOf(listOf(first, second))
        var recorded: String? = null
        offScreen({
            val now by matches
            RecordDialog(game, now, use24h = true, onRecord = { m, _ -> recorded = m.channel.key }, onDismiss = {})
        }) {
            click("Channel Two")
            matches.value = listOf(match("three", "Channel Three"), first, second)
            settle()
            click("Record")
            assertEquals("two", recorded)
        }
    }

    @Test fun checkingStreamsIsShownWhileItRuns() {
        offScreen({ SportsAutoplayProgress() }) {
            coroutineScope {
                val done = CompletableDeferred<Unit>()
                val checking = launch(Dispatchers.Default) { SportsAutoplay.whileChecking { done.await() } }
                until("the notice") { shows("Checking streams…") }
                done.complete(Unit)
                checking.join()
                until("the notice goes") { !shows("Checking streams…") }
            }
        }
    }

    @Test fun aTableThatDidntLoadSaysSo() {
        // A proxy nothing listens on: every request fails, as with no connection.
        val keys = listOf("http.proxyHost", "http.proxyPort", "https.proxyHost", "https.proxyPort")
        val before = keys.associateWith { System.getProperty(it) }
        keys.forEach { System.setProperty(it, if (it.endsWith("Host")) "127.0.0.1" else "9") }
        try {
            offScreen({ SportsLeagueScreen("football/nfl", onBack = {}, actions = SportsActions({ _, _ -> }, { _, _ -> }, {}, {})) }) {
                until("the failure") { shows("Couldn't load the table.") }
                assertTrue(shows("Retry"))
            }
        } finally {
            before.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
        }
    }
}
