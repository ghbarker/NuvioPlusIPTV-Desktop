/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import androidx.compose.ui.unit.IntSize
import com.nuvio.app.features.livetv.model.*
import com.nuvio.app.features.livetv.multiview.*
import com.nuvio.app.features.livetv.ondemand.VodContinueTwins
import com.nuvio.app.features.livetv.sports.*
import com.nuvio.app.features.livetv.sports.probe.*
import com.nuvio.app.features.livetv.ui.guideLiveSlot
import com.nuvio.app.features.livetv.ui.mergeGuideArchiveRows
import com.nuvio.app.features.player.WindowsLiveGrid
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.stalker.StalkerContentKind
import com.nuvio.stalker.StalkerStreamRef
import kotlin.test.*

class WindowsTvUpdateTest {
    private val minute = 60_000L
    private val now = 765 * minute
    private fun channel(id: String) = LiveChannel(id, "test", "Test", id, null, null, null,
        "group", "Sports", 1, "https://example.invalid/$id.ts")

    @Test fun nowAlignsWithShowButKeepsClockOnScreen() {
        assertEquals(750 * minute, guideLiveSlot(now, 750 * minute, 180))
        assertEquals(720 * minute, guideLiveSlot(now, 730 * minute, 180))
        assertEquals(750 * minute, guideLiveSlot(now, 630 * minute, 30))
        assertEquals(630 * minute, guideLiveSlot(now, 0, 360))
        assertEquals(750 * minute, guideLiveSlot(now, null, 0))
    }

    @Test fun existingGuideWinsOverConflictingArchiveRows() {
        val local = EpgProgram(10, 90, "Local")
        val replacement = EpgProgram(10, 80, "Other")
        val next = EpgProgram(90, 160, "Next")
        assertEquals(listOf(local, next), mergeGuideArchiveRows(listOf(local), listOf(replacement, next)))
        assertEquals(listOf(local), mergeGuideArchiveRows(listOf(local), listOf(next.copy(title = ""))))
    }

    @Test fun staleSportsRowsCannotBorrowPortalIdentity() {
        val ref = StalkerStreamRef(StalkerContentKind.LIVE, "12", "opaque", sourceIdentity = "a".repeat(64))
        val ch = channel("12").copy(stalker = ref, catchup = CatchupInfo("stalker", null, 1))
        val saved = EpgProgram(100, 500, "Match", stalkerArchiveAvailable = true,
            stalkerProgramId = "p", stalkerSourceIdentity = ref.sourceIdentity)
        val db = GuideSearch.InMemory(mapOf(ch.key to listOf(saved)))
        val shown = EpgProgram(150, 550, "Match")
        assertEquals("p", db.portalAiring(ch, shown, 50, now)?.stalkerProgramId)
        assertNull(db.portalAiring(ch.copy(stalker = ref.copy(sourceIdentity = "b".repeat(64))), shown, 50, now))
        assertNull(db.portalAiring(ch, shown.copy(stopMs = 551), 50, now))
        assertNull(db.portalAiring(ch, shown.copy(title = "Another match"), 50, now))
        assertNull(db.portalAiring(ch, shown, 50, now + 86_400_000))
    }

    @Test fun completePortalHitsSkipTheDatabaseAndLightHitsGetOnlyTheExactAiring() {
        val ref = StalkerStreamRef(StalkerContentKind.LIVE, "12", "opaque", sourceIdentity = "portal")
        val ch = channel("12").copy(stalker = ref, catchup = CatchupInfo("stalker", null, 1))
        val light = EpgProgram(now - 90 * minute, now + 60 * minute, "Portugal Sprint Race")
        val full = light.copy(stalkerProgramId = "race", stalkerArchiveAvailable = true, stalkerSourceIdentity = "portal")
        var lookups = 0
        val guide = object : GuideSearch by GuideSearch.InMemory(emptyMap()) {
            override fun program(channel: String, start: Long): EpgProgram? {
                lookups++
                return full.takeIf { channel == ch.key && start == full.startMs }
            }
        }
        fun checkHit(row: EpgProgram): ChannelMatch {
            val game = SportsEvent("guide:race", "motogp", light.startMs, true, GameState.LIVE, light.title,
                null, null, null, null, source = EventSource.GUIDE, guideHits = listOf(ch.key to row))
            return SportsMatcher(guide).match(SportsMatcher.Input(listOf(game), listOf(ch), emptyMap(),
                0L, SportsSettings(), now, readGuide = false)).matches.getValue(game.id).single()
        }
        assertTrue(checkHit(full).catchup)
        assertEquals(0, lookups)
        val replay = checkHit(light)
        assertTrue(replay.catchup)
        assertEquals(full, replay.program)
        assertEquals(1, lookups)
        assertFalse(checkHit(light.copy(stopMs = light.stopMs + minute)).catchup)
    }

    @Test fun verifiedChoiceBeatsUncheckedAndFailedHigherResolutions() {
        fun match(id: String) = ChannelMatch(channel(id), 80, MatchReason.Legacy("Guide"), null, null, false)
        val checks = mapOf("720p" to SportsProbeResult(SportsProbeStatus.WORKING))
        val rows = sportsGameChannelRows(listOf(match("4K"), match("720p")), emptyMap(), true, checks = checks)
        assertEquals("720p", rows.first().match.channel.key)
        assertEquals("720p", bestChannelKey(rows, checks))
        val failed = rows.map { if (it.match.channel.key == "4K") it.copy(usedBackup = true) else it }
        assertEquals("720p", bestChannelKey(failed, emptyMap()))
        assertNull(bestChannelKey(rows.map { it.copy(usedBackup = true) }, checks))
    }

    @Test fun differentKickoffsUseDifferentListingsAndRegionalFeedsStayLocal() {
        val base = (now / (30 * minute) + 1) * 30 * minute
        val times = mutableListOf<Long>()
        val guide = object : GuideSearch by GuideSearch.InMemory(emptyMap()) {
            override fun showsOnAt(at: Long, channels: Collection<String>): Map<String, EpgProgram?> {
                times += at
                return channels.associateWith { EpgProgram(at, at + minute, "NFL Football") }
            }
        }
        fun side(id: String, home: Boolean) = Side(
            TeamInfo("football/nfl", id, id, id, id, null, null, null, null), null, null, false, home)
        fun game(id: String, start: Long) = SportsEvent(
            "espn:football/nfl:$id", "football/nfl", start, true, GameState.PRE, "Bears at Lions", null, null,
            side("Bears", false), side("Lions", true), listOf("NBC Sports CA"), source = EventSource.ESPN, espnId = id)
        val events = listOf(game("early", base), game("late", base + 15 * minute))
        val matches = SportsMatcher(guide).match(SportsMatcher.Input(events,
            listOf(channel("NBC Sports California"), channel("NBC Sports Bay Area")), emptyMap(), 0L, SportsSettings(), now))
        assertEquals(listOf(base + 20 * minute, base + 35 * minute), times.sorted())
        events.forEach { event ->
            assertEquals(listOf("NBC Sports California"), matches.matches[event.id].orEmpty().map { it.channel.key })
        }
    }

    @Test fun videoKeepsShapeAcrossViewportChanges() {
        assertEquals(IntSize(640, 360), fitVideoFrame(1920, 1080, 640, 480))
        assertEquals(IntSize(480, 360), fitVideoFrame(800, 600, 640, 360))
        assertEquals(IntSize(360, 640), fitVideoFrame(720, 1280, 1280, 640))
    }

    @Test fun multiViewCanReturnToTheOriginalOrKeepTheAudibleOwner() {
        val grid = WindowsLiveGrid(1, channel("first"))
        assertTrue(grid.returnToOriginal())
        grid.session.assign(1, channel("second"))
        grid.session.focus(1)
        assertFalse(grid.returnToOriginal())
        val owner = grid.session.selection.value.focusedOwnerId
        assertTrue(grid.session.returnToPlayingPane())
        val after = grid.session.selection.value
        assertEquals(owner, after.focusedOwnerId)
        assertEquals("second", after.channels.filterNotNull().single().key)
        assertFalse(grid.holdsOriginal())
        assertFalse(grid.session.returnToPlayingPane())
        assertEquals(4, after.paneIds.distinct().size)
    }

    @Test fun revokedOrChangedSourcesAreNeverReattached() {
        val grid = WindowsLiveGrid(1, channel("first"))
        grid.session.assign(0, channel("first").copy(url = "https://example.invalid/replaced"))
        assertFalse(grid.holdsOriginal())
        grid.session.retainAllowed(emptyMap())
        assertFalse(grid.returnToOriginal())
        assertFalse(grid.session.returnToPlayingPane())
    }

    @Test fun newestContinueWatchingCardWinsAcrossProviders() {
        val movie = WatchProgressEntry("movie", "tt-test", "movie", "movie", "Sample",
            lastPositionMs = 12000, durationMs = 120000, lastUpdatedEpochMs = 1000)
        val other = movie.copy(parentMetaId = "livetv-ondemand:movie", lastUpdatedEpochMs = 2000)
        assertEquals(listOf(other), VodContinueTwins.collapse(listOf(movie, other)))
        assertEquals(listOf(movie.parentMetaId), VodContinueTwins.twinsOf(other.parentMetaId))
        val series = movie.copy(parentMetaType = "series")
        assertEquals(2, VodContinueTwins.collapse(listOf(series, other)).size)
    }
}
