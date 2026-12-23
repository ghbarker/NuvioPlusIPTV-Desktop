/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.nuvio.app.features.livetv.sports.*

@Composable
internal fun TvSportsGame(
    ev: SportsEvent, follows: SportsFollows, now: Long, use24h: Boolean, hideScores: Boolean,
    channels: Int?, hero: Boolean, modifier: Modifier, highlights: () -> Unit,
    onHold: (() -> Unit)? = null,
    open: () -> Unit,
) {
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val showOffense = !hideScores && ev.state == GameState.LIVE
    val title = eventHeadline(ev, league)
    val time = when (ev.state) {
        GameState.LIVE -> "LIVE"
        GameState.POST -> "Final"
        else -> if (ev.hasTime) startLabel(ev, use24h) else dayWord(ev.startMs, now)
    }
    val network = ev.broadcasts.firstOrNull()
    val line = listOfNotNull(dayWord(ev.startMs, now), network,
        channels?.takeIf { it > 0 }?.let { if (it == 1) "1 channel" else "$it channels" }).joinToString("  ·  ")
    val score = if (ev.hasScore && !hideScores) sides.joinToString(" – ") { it.score.orEmpty() } else "VS"
    if (!hero && LocalPlainGameRows.current) {
        PlainTvGame(sides, title, time, line, ev.state == GameState.LIVE, showScore = ev.hasScore && !hideScores,
            modifier.sportsGameClickable(ev.id, onHold, onClick = open))
        return
    }
    Column(modifier.sportsGameClickable(ev.id, onHold, onClick = open)) {
        Row(Modifier.fillMaxWidth().then(if (hero) Modifier.weight(1f) else Modifier.aspectRatio(16f / 9))
            .clip(RoundedCornerShape(14.dp)).background(featuredBrush(sides, league)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(if (hero) Modifier.fillMaxWidth(.36f) else Modifier.fillMaxSize()) {
                if (sides.size == 2) {
                    Row(Modifier.align(Alignment.Center).fillMaxWidth().padding(top = if (hero) 0.dp else 20.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        TvGameTeam(sides[0], sport, hero, showOffense)
                        Text(score, color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (hero) 23.sp else 16.sp)
                        TvGameTeam(sides[1], sport, hero, showOffense)
                    }
                } else {
                    Text(title, Modifier.align(Alignment.Center).padding(top = 18.dp), fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (!hero) {
                    GamePill(time, ev.state == GameState.LIVE)
                    Box(Modifier.align(Alignment.TopEnd)) { LeagueMark(league, 20.dp) }
                }
            }
            if (hero) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GamePill(time, ev.state == GameState.LIVE)
                    league?.let { GamePill(it.short, false) }
                }
                Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(line, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!hideScores && sport == Sport.AMERICAN_FOOTBALL && sides.any { !it.record.isNullOrBlank() || it.collegeRank != null }) {
                    Text(sides.joinToString("   ·   ") { listOfNotNull(it.rankedName, it.record).joinToString(" ") },
                        color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (hero && ev.state == GameState.PRE && ev.hasTime) {
                ReminderBell(ev, follows.reminders.any { it.eventId == ev.id })
            }
            if (hero && ev.state == GameState.POST) HighlightsButton(highlights)
        }
        if (!hero) {
            Text(title, Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp), color = Color.White,
                fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, Modifier.align(Alignment.CenterHorizontally), color = Color.LightGray,
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Plain Game Rows: names and scores on a flat card, the quickest to draw. */
@Composable
private fun PlainTvGame(
    sides: List<Side>, title: String, time: String, line: String, live: Boolean, showScore: Boolean, modifier: Modifier,
) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xff1b1d22)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GamePill(time, live)
        if (sides.size == 2) sides.forEach { side ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(side.rankedName, Modifier.weight(1f), color = Color.White, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showScore) Text(side.score.orEmpty(), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        } else Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(line, color = Color.LightGray, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TvGameTeam(side: Side, sport: Sport, hero: Boolean, showOffense: Boolean) {
    Box {
        TeamLogo(side.team, if (hero) 72.dp else 48.dp)
        Box(Modifier.align(Alignment.BottomEnd)) {
            OffenseMarker(side, sport, showOffense, if (hero) 24.dp else 17.dp)
        }
    }
}

@Composable
private fun GamePill(label: String, live: Boolean) {
    Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(if (live) Color(0xffd02043) else Color.Black.copy(alpha = .60f),
            RoundedCornerShape(18.dp)).padding(horizontal = 10.dp, vertical = 3.dp))
}
