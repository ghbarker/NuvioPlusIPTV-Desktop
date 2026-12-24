/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.player

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.nuvio.app.*
import com.nuvio.app.features.livetv.ui.formatClock
import kotlinx.coroutines.delay

/** Only intercept player shortcuts while a visible control owns focus. */
internal object TvPlayerFocus {
    internal var owner: Any? by mutableStateOf(null)
    val active get() = owner != null
}

internal class TvTransport(
    val back: () -> Unit, val play: () -> Unit, val rewind: () -> Unit, val forward: () -> Unit,
    val subtitles: () -> Unit, val audio: () -> Unit, val speed: () -> Unit, val size: () -> Unit,
    val info: () -> Unit, val lock: () -> Unit, val chapters: (() -> Unit)? = null,
    val episodes: (() -> Unit)? = null, val sources: (() -> Unit)? = null, val next: (() -> Unit)? = null,
    val video: (() -> Unit)? = null, val intro: (() -> Unit)? = null, val engine: (() -> Unit)? = null,
    val external: (() -> Unit)? = null, val party: (() -> Unit)? = null, val partyActive: Boolean = false,
)

@Composable
internal fun TvPlaybackControls(
    snapshot: PlayerPlaybackSnapshot, position: Long, chapters: List<PlayerChapter>, actions: TvTransport,
    remaining: Boolean, runtime: () -> Unit, scrub: (Long) -> Unit, finish: (Long) -> Unit,
    interact: () -> Unit, live: Boolean, details: @Composable () -> Unit
) {
    val token = remember { Any() }
    var more by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { if (TvPlayerFocus.owner === token) TvPlayerFocus.owner = null } }
    com.nuvio.app.core.ui.PlatformBackHandler(enabled = more) { more = false; interact() }
    val clock by produceState(kotlin.time.Clock.System.now().toEpochMilliseconds()) {
        while (true) {
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            value = now
            delay(60_000 - now % 60_000)
        }
    }
    val dark = Color.Black.copy(alpha = .88f)
    BoxWithConstraints(Modifier.fillMaxSize().tvNavigation(true, overPage = true)
        .onFocusChanged {
            if (it.hasFocus) TvPlayerFocus.owner = token
            else if (TvPlayerFocus.owner === token) TvPlayerFocus.owner = null
        }
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) interact()
            false
        }.focusGroup()) {
        val compact = maxWidth < 1080.dp || maxHeight < 570.dp
        val margin = if (compact) 24.dp else 44.dp
        val gap = if (compact) 6.dp else 12.dp
        val diameter = if (compact) 42.dp else 50.dp
        @Composable fun button(icon: ImageVector, name: String, action: (() -> Unit)?, selected: Boolean = false) {
            if (action == null) return
            key(when (name) { "Pause" -> "Play"; "Close more controls" -> "More controls"; else -> name }) {
                val events = remember { MutableInteractionSource() }
                val focused by events.collectIsFocusedAsState()
                val hovered by events.collectIsHoveredAsState()
                val active = focused || hovered
                LaunchedEffect(active, name) {
                    if (active) hint = name else if (hint == name) hint = ""
                }
                DisposableEffect(name) { onDispose { if (hint == name) hint = "" } }
                Box(Modifier.size(diameter).background(when {
                    active -> Color.White
                    selected -> tvRed
                    else -> Color.White.copy(alpha = .16f)
                }, CircleShape).clickable(events, null, role = Role.Button) { interact(); action() },
                    contentAlignment = Alignment.Center) {
                    Icon(icon, name, Modifier.size(diameter * .55f), tint = if (active) Color.Black else Color.White)
                }
            }
        }

        Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(dark, Color.Transparent)))
            .padding(horizontal = margin, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap)) {
            button(Icons.Outlined.ArrowBack, "Back", actions.back)
            Spacer(Modifier.weight(1f))
            Text(formatClock(clock), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }

        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, .47f to dark, 1f to Color.Black))
            .padding(start = margin, end = margin, top = if (compact) 20.dp else 54.dp, bottom = margin)) {
            Box(Modifier.fillMaxWidth(if (live) .67f else 1f)) { details() }
            PlayerChapterTitle(chapters, position)
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (live && snapshot.durationMs <= 0L) {
                    Text("LIVE", Modifier.background(tvRed, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                        color = Color.White, fontWeight = FontWeight.Bold)
                } else {
                    Text(formatPlaybackTime(position), color = Color.White, fontWeight = FontWeight.Medium)
                }
                if (snapshot.durationMs > 0) {
                    PlayerTimeline(snapshot, position, scrub, { interact(); finish(it) }, Modifier.weight(1f), chapters = chapters)
                    val duration = snapshot.durationMs
                    Text(if (remaining) "−" + formatPlaybackTime((duration - position).coerceAtLeast(0)) else formatPlaybackTime(duration),
                        Modifier.clickable { interact(); runtime() }.padding(5.dp), color = Color.White)
                } else Spacer(Modifier.weight(1f))
            }
            Text(hint.ifBlank { " " }, color = Color.White, fontSize = 14.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 5.dp))
            if (more) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(gap)) {
                button(Icons.Outlined.Speed, "Playback speed", actions.speed)
                button(Icons.Outlined.AspectRatio, "Aspect ratio", actions.size)
                button(Icons.Outlined.Tune, "Video settings", actions.video)
                button(Icons.Outlined.SwapHoriz, "Switch player", actions.engine)
                button(Icons.Outlined.OpenInNew, "External player", actions.external)
                button(Icons.Outlined.Flag, "Submit intro", actions.intro)
                button(Icons.Outlined.Info, "Stream information", actions.info)
                button(Icons.Outlined.Lock, "Lock controls", actions.lock)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                button(if (snapshot.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    if (snapshot.isPlaying) "Pause" else "Play", actions.play, true)
                if (!live || snapshot.durationMs > 0L) {
                    button(Icons.Outlined.FastRewind, "Seek back", actions.rewind)
                    button(Icons.Outlined.FastForward, "Seek forward", actions.forward)
                }
                button(Icons.Outlined.SkipNext, "Next episode", actions.next)
                button(Icons.Outlined.Subtitles, "Subtitles", actions.subtitles)
                button(Icons.Outlined.Audiotrack, "Audio", actions.audio)
                button(Icons.Outlined.List, "Chapters", actions.chapters)
                button(Icons.Outlined.SwapHoriz, "Sources", actions.sources)
                button(Icons.Outlined.VideoLibrary, "Episodes", actions.episodes)
                button(Icons.Outlined.Groups, "Watch Party", actions.party, actions.partyActive)
                button(if (more) Icons.Outlined.Close else Icons.Outlined.MoreHoriz,
                    if (more) "Close more controls" else "More controls", { more = !more }, more)
            }
        }
    }
}
