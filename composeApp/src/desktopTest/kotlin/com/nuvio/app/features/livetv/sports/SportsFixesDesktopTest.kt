package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Sports fixes brought over from the TV app: failed requests, and a new season's table. */
class SportsFixesDesktopTest {
    private val day = 86_400_000L
    private val now = SportsDates.dayKeyStart("20261222")!! + 43_200_000L

    private fun game(id: String, at: Long, state: GameState = GameState.PRE) =
        SportsEvent(id, "football/nfl", at, true, state, id, null, null, null, null)

    @Test fun aDayThatFailedKeepsItsSavedGames() {
        val days = listOf("20261221", "20261222", "20261223")
        val old = listOf(game("mon", now - day), game("tue", now), game("wed", now + day), game("cancelled", now))
        val fresh = listOf(game("mon", now - day, GameState.POST), game("tue", now, GameState.LIVE))
        val kept = SportsFetchPlan.mergeAnswered(old, fresh, days, setOf("20261221", "20261222"))
        assertEquals(listOf("mon" to GameState.POST, "tue" to GameState.LIVE, "wed" to GameState.PRE), kept.map { it.id to it.state })
        assertEquals(fresh, SportsFetchPlan.mergeAnswered(old, fresh, days, days.toSet()), "every day answered")
    }

    @Test fun aTeamsFixturesStayWhenOnlyTheResultsCame() {
        val old = listOf(game("played", now - 7 * day, GameState.POST), game("stuck", now - 3 * day), game("next", now + 7 * day))
        val fresh = listOf(game("played", now - 7 * day, GameState.POST))
        fun ids(lostResults: Boolean, lostFixtures: Boolean, got: List<SportsEvent> = fresh) =
            SportsFetchPlan.keepSchedule(old, got, lostResults, lostFixtures, now).map { it.id }
        assertEquals(listOf("played", "next"), ids(lostResults = false, lostFixtures = true))
        assertEquals(listOf("played"), ids(lostResults = false, lostFixtures = false))
        assertEquals(listOf("played", "next"), ids(lostResults = true, lostFixtures = false, got = listOf(game("next", now + 7 * day))))
    }

    private fun table(season: String, played: Int, vararg order: String) = Standings(
        "soccer/eng.1", season, StandingsKind.TABLE, emptyList(),
        listOf(StandingsGroup("Table", null, order.mapIndexed { i, id ->
            StandingsRow(id, id, id, id, null, i + 1, mapOf("gamesPlayed" to "$played"))
        })), "test", now,
    )

    @Test fun aNewSeasonsTableShowsMovesAgain() {
        fun moves(s: Standings) = s.groups.single().rows.associate { it.id to it.change }
        var saved = Standings.withChanges(table("2025-26", 38, "a", "b"), null).second
        val first = Standings.withChanges(table("2026-27", 1, "a", "b"), saved)
        assertNull(moves(first.first)["a"])
        saved = first.second
        val second = Standings.withChanges(table("2026-27", 2, "b", "a"), saved).first
        assertEquals(mapOf<String, Int?>("b" to 1, "a" to -1), moves(second))
    }
}
