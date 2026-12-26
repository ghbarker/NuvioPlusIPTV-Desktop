// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/commonMain/kotlin/com/nuvio/app/features/livetv/ui/sports/SportsDesktopPreGame.kt
// Before kick-off, the desktop game page's Overview tab.
//  - The box at the top is ported from Android TV SportsScreen.kt (GamePage's `details`, the
//    GameState.PRE branch): the day and start time, the TV networks, what the event is.
//  - The panel grid under it is a desktop-only addition with no TV equivalent. A TV screen is a
//    fixed 16:9, where the box fills what's left under the tabs; a desktop window is usually much
//    taller, so the game's other pre-game panels (form, table, chances, match info…) are laid out
//    beside each other here instead of leaving the page empty. Their tabs stay as they are.
package com.nuvio.app.features.livetv.ui.sports

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent

/** Narrowest page that gets the panels side by side; narrower, they stack under the box. */
private val PANEL_GRID_MIN = 640.dp

/** Widest a panel column grows to before another column is added. */
private val PANEL_COLUMN_MAX = 460.dp

@Composable
internal fun DesktopPreGameOverview(ev: SportsEvent, use24h: Boolean, panels: List<GameTab>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s10)) {
        PreGameBox(ev, use24h)
        if (panels.isEmpty()) return@Column
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < PANEL_GRID_MIN) 1
            else (maxWidth / PANEL_COLUMN_MAX).toInt().coerceIn(2, 3).coerceAtMost(panels.size)
            // Fill the columns in turn (form | table | chances, then match info under form…), so
            // the first row reads in the same order as the tabs.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s10), verticalAlignment = Alignment.Top) {
                (0 until columns).forEach { c ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s10)) {
                        panels.filterIndexed { i, _ -> i % columns == c }.forEach { it.content() }
                    }
                }
            }
        }
    }
}

/** TV's pre-game box: "Sun 14 Dec · 5:15 PM", "On TV: CBS", and what the event is. */
@Composable
private fun PreGameBox(ev: SportsEvent, use24h: Boolean) {
    val tokens = MaterialTheme.nuvio
    Column(
        Modifier.fillMaxWidth().clip(tokens.shapes.card).background(tokens.colors.surface)
            .padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s10),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
    ) {
        Text(
            if (ev.hasTime) SportsDates.dayLabel(ev.startMs) + " · " + startLabel(ev, use24h) else SportsDates.dayLabel(ev.startMs),
            style = MaterialTheme.typography.titleSmall, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold,
        )
        if (ev.broadcasts.isNotEmpty()) {
            Text(tx(Res.string.wct_on_tv) + " " + ev.broadcasts.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textSecondary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        ev.about?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textPrimary.copy(alpha = 0.85f),
                maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = NuvioTokens.Space.s4))
        }
    }
}

// Let the preview scale down with a short window. Leave room to reach the feed and stat tabs.
internal fun desktopPreviewHeight(available: androidx.compose.ui.unit.Dp) =
    (available * 0.45f).coerceIn(72.dp, 320.dp)

@Composable
internal fun DesktopGamePanes(
    wide: Boolean,
    preview: @Composable () -> Unit,
    firstList: @Composable () -> Unit,
    channels: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(if (wide) .46f else 1f)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { preview() }
            firstList()
        }
        if (wide) Column(Modifier.weight(.54f)) { channels() }
    }
}
