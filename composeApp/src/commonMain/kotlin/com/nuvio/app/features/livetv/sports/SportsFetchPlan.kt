package com.nuvio.app.features.livetv.sports

/** Puts a read that only partly worked together with the games already saved, apart from the network code. */
internal object SportsFetchPlan {
    /**
     * [fresh] games read for the [asked] days, of which only those [answered] came: the other
     * days keep their [old] games. Months work the same way, with [dayOf] giving a month.
     */
    fun mergeAnswered(
        old: List<SportsEvent>?,
        fresh: List<SportsEvent>,
        asked: List<String>,
        answered: Set<String>,
        dayOf: (Long) -> String = SportsDates::dayKey,
    ): List<SportsEvent> {
        val lost = asked.toSet() - answered
        if (old.isNullOrEmpty() || lost.isEmpty()) return fresh
        val seen = fresh.mapTo(HashSet()) { it.id }
        val kept = old.filter { it.id !in seen && dayOf(it.startMs) in lost }
        return if (kept.isEmpty()) fresh else fresh + kept
    }

    /**
     * A team's schedule when some of its requests failed: the [old] games still to come are kept
     * if a fixtures request failed, and the played ones if a results request failed. One saved
     * as live or to come that started over a day ago is out of date and isn't kept.
     */
    fun keepSchedule(
        old: List<SportsEvent>?,
        fresh: List<SportsEvent>,
        lostResults: Boolean,
        lostFixtures: Boolean,
        now: Long,
    ): List<SportsEvent> {
        if (old.isNullOrEmpty() || (!lostResults && !lostFixtures)) return fresh
        val seen = fresh.mapTo(HashSet()) { it.espnId ?: it.id }
        val kept = old.filter {
            val current = now - it.startMs < 24 * 3_600_000L
            (it.espnId ?: it.id) !in seen && when (it.state) {
                GameState.PRE -> lostFixtures && current
                GameState.LIVE -> (lostFixtures || lostResults) && current
                GameState.POST -> lostResults
                GameState.OFF -> lostFixtures || lostResults
            }
        }
        return if (kept.isEmpty()) fresh else (fresh + kept).sortedBy { it.startMs }
    }
}
