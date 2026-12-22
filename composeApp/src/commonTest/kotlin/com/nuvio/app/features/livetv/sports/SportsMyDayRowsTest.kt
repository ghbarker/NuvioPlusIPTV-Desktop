package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SportsMyDayRowsTest {
    private val league = "football/nfl"
    private val hour = 3_600_000L
    private val midnight = SportsDates.dayStart(1, 1_800_000_000_000L)
    private val now = midnight - 8 * hour
    private val follows = SportsFollows(leagues = setOf(league))

    private fun event(id: String, at: Long, state: GameState = GameState.PRE, timed: Boolean = true) =
        SportsEvent(id, league, at, timed, state, id, null, null, null, null)

    @Test
    fun separatesTimedLiveAndTodayFromLaterGamesAtLocalMidnight() {
        val games = listOf(
            event("tomorrow", midnight),
            event("last-today", midnight - 1),
            event("already-live", now - 18 * hour, GameState.LIVE),
            event("untimed-tournament", now + hour, timed = false),
            event("untimed-live", now, GameState.LIVE, timed = false),
            event("late-start", now - 2 * hour),
            event("stale-listing", now - 4 * hour),
            event("final", now - hour, GameState.POST),
        )
        val page = widePage(games)

        assertEquals(listOf("Live and today", "Upcoming"), page.rows.take(2).map { it.title })
        assertEquals(listOf("already-live", "late-start", "last-today"), page.heroes.map { it.id })
        assertEquals(page.heroes, page.rows.first().events)
        assertEquals(listOf("untimed-live", "untimed-tournament", "tomorrow"), page.rows[1].events.map { it.id })
        assertTrue(page.rows.single { it.kind == SportsRow.Kind.LEAGUE }.events.any { it.id == "last-today" })
    }

    @Test
    fun keepsEveryGameTodayAndAtMostTwentyFourLaterGames() {
        val today = List(28) { event("today-$it", now + it) }
        val later = List(28) { event("later-$it", midnight + it) }
        val games = later.reversed() + today.reversed()
        val page = widePage(games)

        assertEquals(today.map { it.id }, page.rows.first().events.map { it.id })
        assertEquals(later.take(24).map { it.id }, page.rows[1].events.map { it.id })
        val legacy = SportsRows.build(games, follows, now) { true }
        assertEquals(24, legacy.rows.first().events.size)
        assertEquals(8, legacy.heroes.size)
    }

    @Test
    fun movesTheNextDayIntoTodayAndOmitsEmptyHeadings() {
        val pinned = SportsFollows(pins = listOf(league))
        val game = event("midnight", midnight)

        val before = widePage(listOf(game), pinned, now) { false }
        assertTrue(before.heroes.isEmpty())
        assertEquals(listOf("Upcoming"), before.rows.takeWhile { it.kind != SportsRow.Kind.LEAGUE }.map { it.title })

        val after = widePage(listOf(game), pinned, midnight) { false }
        assertEquals(listOf(game), after.heroes)
        assertEquals(listOf("Live and today"), after.rows.takeWhile { it.kind != SportsRow.Kind.LEAGUE }.map { it.title })

        val legacy = SportsRows.build(listOf(game), pinned, midnight) { false }
        assertTrue(legacy.heroes.isEmpty())
        assertEquals(listOf(SportsRow.Kind.LEAGUE), legacy.rows.map { it.kind })
    }

    private fun widePage(
        games: List<SportsEvent>,
        followSelection: SportsFollows = follows,
        at: Long = now,
        isMine: (SportsEvent) -> Boolean = { true },
    ) = SportsRows.build(
        games, followSelection, at, liveUpcomingTitle = "Upcoming", liveTodayTitle = "Live and today", isMine = isMine,
    )
}
