/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.model.CatchupInfo
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.stalker.StalkerContentKind
import com.nuvio.stalker.StalkerStreamRef
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.*
import kotlinx.coroutines.CancellationException


class WindowsSportsSearchTest {
    private val now = LocalDate.of(2026, 12, 21).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun channel(key: String) = LiveChannel(
        key, "p", "Feed", "Feed $key", null, null, null, "one", "Sports", 1,
        "https://invalid.example/private-stream", mapOf("Authorization" to "secret-header"),
        CatchupInfo("default", null, 1),
    )
    private val channels = listOf(channel("a"), channel("b"))
    private val away = Side(TeamInfo("football/nfl", "away", "Bears", "Chicago Bears", "CHI", null, null, null, null),
        "6", null, false, false)
    private val game = SportsEvent(
        "game", "football/nfl", now - 600_000, true, GameState.LIVE, "Bears at Lions", null, null,
        away, away.copy(team = away.team.copy(id = "home", name = "Lions"), home = true), listOf("ESPN"),
    )
    private val program = EpgProgram(now - 600_000, now + 3_600_000, "Bears at Lions", "Kickoff", "Sports")
    private var revision: String? = "revision-A"
    private var saved: String? = null
    private var scans = 0

    private fun search(
        event: SportsEvent = game,
        time: Long = now,
        profile: Int = 1,
        visible: List<LiveChannel> = channels,
        settings: SportsSettings = SportsSettings(),
        quality: Map<String, String> = emptyMap(),
        exclude: List<String> = emptyList(),
        allow: Boolean = true,
        explicit: Boolean = false,
        complete: Boolean = true,
        duringSearch: () -> Unit = {},
    ): SportsMatcher.Result {
        val input = SportsMatcher.Input(listOf(event), visible, quality, 0L, settings, time,
            requestedIds = if (explicit) setOf(game.id) else emptySet())
        // A fresh object per call models a restart with only the persisted text.
        return WindowsSportsSearch({ revision }, { saved }, { saved = it }).search(input, profile, exclude, allow) {
            scans++
            duringSearch()
            val hits = visible.reversed().map { ch ->
                ChannelMatch(ch, 85, MatchReason.Guide(program.title), program, "HD", true)
            }
            SportsMatcher.Result(mapOf(game.id to hits), "full", complete)
        }
    }

    @Test fun orderedEvidenceUsesCurrentStreamObjectsAcrossScoreUpdates() {
        val fresh = search()
        val updated = channels.map { it.copy(url = "https://invalid.example/new-token") }
        val restored = search(game.copy(away = away.copy(score = "7"), status = "First half"), now + 1000, visible = updated)
        assertEquals(now, restored.reusedFrom)
        assertEquals(1, scans)
        val hits = restored.matches.getValue(game.id)
        assertEquals(listOf("b", "a"), hits.map { it.channel.key })
        assertSame(updated.last(), hits.first().channel)
        assertEquals(fresh.matches.getValue(game.id).first().copy(channel = updated.last()), hits.first())
        assertFalse(saved!!.contains("private-stream"))
        assertFalse(saved!!.contains("secret-header"))
    }

    @Test fun rulesProfilesGuideAndSameCountRenamesCannotBorrowAResult() {
        search()
        val original = saved
        fun miss(block: () -> SportsMatcher.Result) {
            saved = original
            val before = scans
            assertNull(block().reusedFrom)
            assertEquals(before + 1, scans)
        }
        miss { search(profile = 2) }
        miss { search(game.copy(broadcasts = listOf("NBC"))) }
        miss { search(game.copy(startMs = now + 60_000)) }
        miss { search(game.copy(away = away.copy(team = away.team.copy(name = "Colts")))) }
        miss { search(visible = channels.reversed()) }
        miss { search(visible = channels.drop(1)) }
        miss { search(visible = channels.map { it.copy(name = "Updated") }) }
        miss { search(visible = channels.map { it.copy(group = "Blocked") }) }
        miss { search(quality = mapOf("a" to "UHD")) }
        miss { search(settings = SportsSettings(preferredGroups = setOf("Sports"))) }
        miss { search(exclude = listOf("Kickoff")) }
        miss { search(allow = false) }
        miss { search(explicit = true) }
        miss { search(time = now - 1) }
        miss { search(time = now + 4 * 3_600_000L) }
        revision = "revision-B"
        miss { search() }
        revision = null
        miss { search() }
    }

    @Test fun corruptIncompleteAndChangingSnapshotsFallBack() {
        search()
        saved = saved!!.dropLast(2)
        assertNull(search().reusedFrom)
        saved = saved!!.replace("Kickoff", "Changed")
        assertNull(search().reusedFrom)
        search(allow = false, complete = false)
        assertNull(search().reusedFrom)
        saved = null
        search { revision = "new" }
        assertNull(saved)
        assertNull(search().reusedFrom)
    }

    @Test fun cannotCrossLocalMidnightOrMatchWindow() {
        val late = now + 12 * 3_600_000L - 1
        val nightGame = game.copy(startMs = late)
        search(nightGame, late)
        assertNull(search(nightGame, late + 1).reusedFrom)
        val future = game.copy(startMs = now + SportsMatcher.AHEAD_MS + 1)
        search(future)
        assertNull(search(future, now + 1).reusedFrom)
    }

    @Test fun replayWindowIsRecheckedAndPortalHitsAreAlwaysSearched() {
        search()
        val noReplay = channels.map { it.copy(catchup = null) }
        assertNull(search(visible = noReplay).reusedFrom)
        assertTrue(search(visible = noReplay).matches.values.flatten().none { it.catchup })
        val portal = listOf(channel("s").copy(stalker = StalkerStreamRef(
            StalkerContentKind.LIVE, "s", "opaque", sourceIdentity = "portal")))
        search(visible = portal)
        assertNull(search(visible = portal).reusedFrom)
    }

    @Test fun aReadFailureIsAMissAndCancellationStillPropagates() {
        val input = SportsMatcher.Input(listOf(game), channels, emptyMap(), 0, SportsSettings(), now)
        val cache = WindowsSportsSearch({ "r" }, { error("read") }, { error("write") })
        assertEquals("scan", cache.search(input, 1, emptyList(), true) {
            SportsMatcher.Result(emptyMap(), "scan")
        }.summary)
        assertFailsWith<CancellationException> {
            cache.search(input, 1, emptyList(), true) { throw CancellationException() }
        }
        assertFailsWith<IllegalStateException> {
            cache.search(input, 1, emptyList(), true) { error("real search failed") }
        }
    }
}
