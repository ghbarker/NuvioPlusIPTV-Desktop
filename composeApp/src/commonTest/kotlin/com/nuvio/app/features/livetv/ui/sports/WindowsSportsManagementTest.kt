package com.nuvio.app.features.livetv.ui.sports

import com.nuvio.app.features.livetv.data.parseObject
import com.nuvio.app.features.livetv.sports.FollowedTeam
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsRows
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.teamChannelKey

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WindowsSportsManagementTest {
    @Test
    fun arrangingFollowedRowsChangesOnlyTheOrderAndKeepsUnrecognizedRows() {
        val initial = parseObject("""
            {"words":["National team","Regional game","College team"],
             "order":["future:one","w:National team","future:two","w:Regional game"],
             "newerSettings":{"mode":"custom"}}
        """.trimIndent())
        val changed = parseObject(assertNotNull(reorderSportsFollowRows(initial.toString(), "w:Regional game", -1)))
        val follows = SportsFollows.fromJson(changed.toString())

        assertEquals(initial - "order", changed - "order")
        assertEquals(listOf("future:one", "w:Regional game", "future:two", "w:National team", "w:College team"), follows.order)
        assertEquals(listOf("w:Regional game", "w:National team", "w:College team"), SportsRows.rowKeys(follows))
        assertNull(reorderSportsFollowRows(changed.toString(), "w:Regional game", -1))
        assertNull(reorderSportsFollowRows(initial.toString(), "future:one", 1))
        assertNull(reorderSportsFollowRows(initial.toString(), "w:Regional game", 2))
    }

    @Test
    fun savedChannelLinksCoverEveryKindWithTheSavedValueAndDisplayName() {
        val league = "football/nfl"
        val team = FollowedTeam(league, "7", "Test team", "TT", null, null)
        val game = SportsEvent("game-1", league, 1200L, true, GameState.PRE, "Test game", null, null, null, null)
        val follows = SportsFollows(teams = listOf(team))
        val settings = SportsSettings(
            networkChannels = mapOf("espn" to "feed-1"),
            teamChannels = mapOf(teamChannelKey(league, team.teamId) to "feed-2"),
            leagueChannels = mapOf(league to "feed-3"),
            eventChannels = mapOf(game.id to "feed-4|1200"),
            leagueNetworkChannels = mapOf("nfl" to "feed-5", "future-network" to "feed-6"),
        )
        val links = savedSportsChannelLinks(settings, follows, listOf(game))

        assertEquals(SportsChannelLinkKind.entries, links.map { it.kind }.distinct())
        assertEquals(listOf("ESPN", "Test team", "NFL", "Test game", "future-network", "NFL Network"), links.map { it.label })
        assertEquals("feed-4", links.single { it.kind == SportsChannelLinkKind.Game }.channelKey)
        for (link in links) {
            val updated = assertNotNull(removeSavedSportsChannelLink(settings, link))
            assertEquals(links - link, savedSportsChannelLinks(updated, follows, listOf(game)))
        }
    }

    @Test
    fun removingAnOldLinkPreservesItsReplacementAndUnrelatedChoices() {
        val original = SportsSettings(
            eventChannels = mapOf("old-game" to "first-feed|100", "other-game" to "other-feed|200"),
            leagueNetworkChannels = mapOf("nfl" to "network-feed"),
            blocked = setOf("other-game|blocked-feed"),
        )
        val link = savedSportsChannelLinks(original, SportsFollows(), emptyList()).first()
        val newer = original.copy(eventChannels = original.eventChannels + ("old-game" to "new-feed|100"))

        assertNull(removeSavedSportsChannelLink(newer, link))
        assertEquals(original.copy(eventChannels = mapOf("other-game" to "other-feed|200")),
            removeSavedSportsChannelLink(original, link))
    }
}
