/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.*
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.sports.SportsRepository

// The AWT keyboard bridge runs before Compose. Route arrows to the same
// focus owner as clicks while the TV layout is mounted.
internal object TvKeyboard {
    @Volatile var active = false
        private set
    @Composable
    fun Bind() {
        DisposableEffect(Unit) {
            active = true
            onDispose { active = false }
        }
    }
}

private class Destination(val icon: ImageVector, val label: String, val selected: Boolean = false, val action: () -> Unit)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvRail(
    surface: TvSurface, tab: AppScreenTab?, guide: Boolean, navigate: (AppScreenTab) -> Unit,
    openGuide: () -> Unit, quick: () -> Unit,
    music: (() -> Unit)?, videos: (() -> Unit)?, pause: (() -> Unit)?, paused: Boolean, stop: (() -> Unit)?,
    mediaMusic: Boolean? = null, leaveMedia: () -> Unit = {}
) {
    TvKeyboard.Bind()
    val live by LiveTvPreferences.settings.collectAsState()
    val sports by SportsRepository.settings.collectAsState()
    val manager = LocalFocusManager.current
    val start = remember { FocusRequester() }
    val scroll = rememberScrollState()
    // Mouse expansion is temporary. Only a deliberate menu action should move focus.
    DisposableEffect(surface) { onDispose { surface.railHovered = false } }
    val expanded = surface.expanded
    fun dismiss() {
        surface.railHovered = false
        if (!surface.menu) return
        surface.menu = false
        val back = surface.previous
        surface.previous = null
        if (back == null || !runCatching { back.requestFocus() }.getOrDefault(false)) {
            manager.moveFocus(FocusDirection.Right)
        }
    }
    com.nuvio.app.core.ui.PlatformBackHandler(enabled = expanded) { dismiss() }
    val active = LocalTvPage.current.takeIf { mediaMusic == null }
    val items = buildList {
        fun page(icon: ImageVector, label: String, target: AppScreenTab) {
            add(Destination(icon, label, mediaMusic == null && tab == target) { navigate(target) })
        }
        with(Icons.Outlined) {
            page(Search, "Search", AppScreenTab.Search)
            page(Home, "Home", AppScreenTab.Home)
            page(VideoLibrary, "Library", AppScreenTab.Library)
            if (live.showInSidebar || guide) {
                add(Destination(LiveTv, "TV Guide", (guide || tab == AppScreenTab.LiveTv) && mediaMusic == null, openGuide))
            }
            if (sports.showInSidebar) add(Destination(SportsSoccer, "Sports",
                mediaMusic == null && (tab == AppScreenTab.Sports || active == TvBrowsePage.Sports)) {
                navigate(AppScreenTab.Sports)
            })
            if (live.onDemandEnabled && live.onDemandInSidebar) add(Destination(Movie, "On Demand", active == TvBrowsePage.OnDemand, action = surface.onDemand))
            if (live.recordingsInSidebar) add(Destination(FiberManualRecord, "Recordings", active == TvBrowsePage.Recordings, action = surface.recordings))
            if (com.nuvio.app.core.build.AppFeaturePolicy.downloadsEnabled)
                add(Destination(Download, "Downloads", active == TvBrowsePage.Downloads, surface.downloads))
            if (music != null) add(Destination(MusicNote, "Music", mediaMusic == true, music))
            if (videos != null) add(Destination(SmartDisplay, "NuTube", mediaMusic == false, videos))
            if (live.showInSidebar) {
                add(Destination(DateRange, "Calendar", active == TvBrowsePage.Calendar, action = surface.calendar))
                add(Destination(GridView, "Multiview", action = surface.multiview))
                if (tab != AppScreenTab.Sports) add(Destination(ViewList, "Quick channels", action = quick))
            }
            if (pause != null) add(Destination(if (paused) PlayArrow else Pause, if (paused) "Resume" else "Pause", action = pause))
            if (stop != null) add(Destination(Stop, "Stop playback", action = stop))
            add(Destination(Person, "Switch profile", action = surface.profile))
            page(Settings, "Settings", AppScreenTab.Settings)
        }
    }
    val selected = items.indexOfFirst { it.selected }.coerceAtLeast(0)
    LaunchedEffect(surface.menu) {
        if (surface.menu) runCatching { start.requestFocus() }
    }
    if (surface.menu) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f))
        .clickable(remember { MutableInteractionSource() }, null) { dismiss() })
    Column(Modifier.width(if (expanded) 230.dp else 64.dp).fillMaxHeight()
        .onPointerEvent(PointerEventType.Enter) { event ->
            if (event.changes.any { it.type == PointerType.Mouse }) surface.railHovered = true
        }
        .onPointerEvent(PointerEventType.Exit) { surface.railHovered = false }
        .background(Color(0xff0c0c0e)).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key in listOf(Key.Escape, Key.DirectionRight, Key.Back)) {
                dismiss()
                true
            } else false
        }.padding(horizontal = 9.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        IconButton(onClick = { if (surface.menu) dismiss() else surface.menu = true },
            modifier = Modifier.width(46.dp).height(40.dp)) {
            Icon(Icons.Outlined.Menu, "Navigation menu", tint = Color.White)
        }
        @Composable fun destination(i: Int, item: Destination) {
            key(item.label) {
                val events = remember { MutableInteractionSource() }
                val hovered by events.collectIsHoveredAsState()
                val focused by events.collectIsFocusedAsState()
                val background = when {
                    focused || hovered -> tvRed
                    item.selected -> Color.White
                    else -> Color.Transparent
                }
                val tint = if (background == Color.White) Color.Black else if (focused || hovered) Color.White else Color(0xffb7b8be)
                Row(Modifier.fillMaxWidth().height(44.dp)
                    .then(if (i == selected) Modifier.focusRequester(start) else Modifier)
                    .onFocusChanged { if (it.isFocused) surface.menu = true }
                    .background(background, RoundedCornerShape(24.dp))
                    .clickable(events, null) {
                        surface.railHovered = false
                        surface.menu = false
                        surface.previous = null
                        manager.clearFocus()
                        if (mediaMusic != null && item.action !== music && item.action !== videos) leaveMedia()
                        item.action()
                    }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(46.dp), contentAlignment = Alignment.Center) {
                        Icon(item.icon, item.label, Modifier.size(23.dp), tint = tint)
                    }
                    if (expanded) Text(item.label, color = tint, fontSize = 16.sp, maxLines = 1)
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
            for (i in 0 until items.lastIndex) destination(i, items[i])
        }
        // Settings stays reachable even when the playlist tools fill the menu.
        destination(items.lastIndex, items.last())
    }
}
