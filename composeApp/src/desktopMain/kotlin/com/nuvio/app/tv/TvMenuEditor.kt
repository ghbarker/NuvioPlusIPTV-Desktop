/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import kotlinx.coroutines.*
import java.io.File

import androidx.compose.ui.input.key.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.sports.SportsRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.windows_media_card_columns
import nuvio.composeapp.generated.resources.windows_media_nutube_clock
import nuvio.composeapp.generated.resources.windows_media_nutube_hide_shorts
import org.jetbrains.compose.resources.stringResource

// Mirrors TV's per-profile SideMenuSettingsContent. Windows keeps its existing
// opt-in controls for online services and exposes the same switches in their tabs.
@Composable internal fun TvMenuEditor(settings: DeskSettings) {
    val live by LiveTvPreferences.settings.collectAsState()
    val sports by SportsRepository.settings.collectAsState()
    val menu = TvMenu(live, sports.showInSidebar, settings.music, settings.videos,
        com.nuvio.app.core.build.AppFeaturePolicy.downloadsEnabled, settings.discoverPlace)
    var choosing by remember(settings) { mutableStateOf(false) }
    Text("Open on", style = MaterialTheme.typography.titleMedium)
    Box {
        TvChoice(menu.start.title, false, Icons.Outlined.ArrowDropDown) { choosing = true }
        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
            for (page in TvPage.entries) {
                if (page.start == null || (page != TvPage.Home && !menu.visible(page))) continue
                DropdownMenuItem(text = { Text(page.title) }, trailingIcon = {
                    if (page == menu.start) Icon(Icons.Outlined.Check, "Selected")
                }, onClick = {
                    choosing = false
                    LiveTvPreferences.updateSettings {
                        it.copy(openOn = page.start).let { next ->
                            if (page == TvPage.Home) next.hidePage(page, false) else next
                        }
                    }
                })
            }
        }
    }
    Toggle("Fit side menu to screen", live.sideMenuFit) { on ->
        LiveTvPreferences.updateSettings { it.copy(sideMenuFit = on) }
    }
    Toggle("Show a line above TV pages", live.sideMenuLine) { on ->
        LiveTvPreferences.updateSettings { it.copy(sideMenuLine = on) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Menu order", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton({ LiveTvPreferences.updateSettings { it.copy(sideMenuOrder =
            it.sideMenuOrder.split(',').filter { id -> TvPage.entries.none { p -> p.id == id.trim() } }.joinToString(",")) }
        }) { Text("Reset order") }
    }
    Text("Use the arrows or Alt + ↑ and ↓ on a page to move it. Alt + 1 to 9 open visible pages in order.",
        style = MaterialTheme.typography.bodyMedium)
    var visible = 0
    menu.pages.forEachIndexed { index, page ->
        val show = menu.visible(page)
        val slot = if (show) ++visible else 0
        val placement = page == TvPage.Discover
        val home = page == TvPage.Home && menu.start == TvPage.Home
        fun move(by: Int) {
            LiveTvPreferences.updateSettings {
                it.copy(sideMenuOrder = it.sideMenuOrder.movePage(page, by, menu.pages.toSet()))
            }
        }
        fun change(on: Boolean) {
            when (page) {
                TvPage.Videos, TvPage.Music -> setWindowsMedia(settings, page == TvPage.Music, on)
                TvPage.Sports -> SportsRepository.setShowInSidebar(on)
                else -> LiveTvPreferences.updateSettings { old ->
                    when (page) {
                        TvPage.Guide -> old.copy(showInSidebar = on)
                        TvPage.Recordings -> old.copy(recordingsInSidebar = on)
                        TvPage.Demand -> old.copy(onDemandEnabled = on || old.onDemandEnabled, onDemandInSidebar = on)
                        TvPage.Calendar -> old.hidePage(page, !on).copy(calendarInMenu = on)
                        else -> old.hidePage(page, !on)
                    }
                }
            }
        }
        key(page) {
            Row(Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                val by = when (event.key) { Key.DirectionUp -> -1; Key.DirectionDown -> 1; else -> 0 }
                if (!event.isAltPressed || event.isCtrlPressed || by == 0) false else {
                    if (event.type == KeyEventType.KeyDown) move(by)
                    true
                }
            }, verticalAlignment = Alignment.CenterVertically) {
                val toggle = if (placement) Modifier else Modifier.tvTarget(page).toggleable(show,
                    enabled = !home, role = Role.Switch, onValueChange = ::change)
                Row(Modifier.weight(1f).then(toggle).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(page.title)
                        if (home) Text("Choose a different opening page to hide Home.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (slot in 1..9) Text("Alt + $slot", Modifier.padding(end = 14.dp), style = MaterialTheme.typography.labelLarge)
                    if (placement) {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            TvChoice(settings.discoverPlace.label, false, Icons.Outlined.ArrowDropDown) { open = true }
                            DropdownMenu(open, { open = false }) {
                                DiscoverPlace.entries.forEach { value ->
                                    DropdownMenuItem(text = { Text(value.label) }, onClick = {
                                        open = false
                                        settings.placeDiscover(value)
                                    })
                                }
                            }
                        }
                    } else Switch(show, null, enabled = !home)
                }
                IconButton({ move(-1) }, enabled = index > 0) { Icon(Icons.Outlined.KeyboardArrowUp, "Move " + page.title + " up") }
                IconButton({ move(1) }, enabled = index < menu.pages.lastIndex) { Icon(Icons.Outlined.KeyboardArrowDown, "Move " + page.title + " down") }
            }
        }
    }
    HorizontalDivider()
}

private fun setWindowsMedia(settings: DeskSettings, music: Boolean, enabled: Boolean) {
    settings.setMediaEnabled(music, enabled)
    if (!enabled && (MediaDesk.room.value?.let { it.profile == settings.id && it.music == music } == true ||
            music && MediaDesk.queue.value?.profile == settings.id)) {
        MediaDesk.stop()
    }
}

@Composable internal fun WindowsMediaOptions(settings: DeskSettings, page: TvOption, host: WindowsDownloads? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val music = page == TvOption.Music
        Toggle("Show " + page.title, if (music) settings.music else settings.videos) { setWindowsMedia(settings, music, it) }
        if (music && settings.music) {
            Toggle("Keep music playing while browsing", settings.background) {
                settings.change("background", it)
                if (!it && MediaDesk.current.value != null) MediaDesk.stop()
            }
            Toggle("Background play", settings.musicBackgroundPlay) {
                settings.changeMusicBackgroundPlay(it)
            }
            Text("Keep music playing when the window is minimized or hidden.", style = MaterialTheme.typography.bodySmall)
            MusicPreferences(settings)
            HorizontalDivider()
            Text("Downloads & background", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Toggle("Wi-Fi / unmetered downloads only", settings.musicWifiOnlyDownloads) {
                settings.changeMusicWifiOnlyDownloads(it)
            }
            Toggle("Keep music transfers running in the system tray", settings.keepMusicTransfers) {
                settings.keepMusicTransfersInTray(it)
            }
            HorizontalDivider()
            Text("Integrations", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            TvChoice("Open Music Integrations", false, Icons.Outlined.LibraryMusic) {
                settings.openMusicIntegrations = true
            }
            host?.Integrations()
        }
        if (!music && settings.videos) {
            HorizontalDivider()
            Text("Header & layout", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(Res.string.windows_media_card_columns), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                nuTubeColumnChoices.forEach { columns ->
                    TvChoice(columns.toString(), settings.nuTubeColumns == columns) { settings.changeNuTubeColumns(columns) }
                }
            }
            Toggle(stringResource(Res.string.windows_media_nutube_clock), settings.nuTubeClock) { settings.change("nutube_clock", it) }
            Toggle(stringResource(Res.string.windows_media_nutube_hide_shorts), settings.nuTubeHideShorts) { settings.change("nutube_hide_shorts", it) }
            NuTubeParityOptions(settings.id, settings.nuTubeHideShorts)
        }
        Text(page.title + " uses YouTube inside Nuvio over your Windows connection. Website sign-in and availability depend on Google.",
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable internal fun WindowsControls() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Navigation", style = MaterialTheme.typography.titleLarge)
        fun labels() = listOf(
            "F6" to "Open the side menu or return to the page",
            "Alt + 1 to 9" to "Open a page in menu order",
            "Ctrl + ," to "Open Settings",
            "Ctrl + F" to "Search the Guide, NuTube or Music",
            "Ctrl + Page Up / Page Down" to "Move a day back or forward in the Guide",
            "Ctrl + Home" to "Return the Guide to now",
            "Arrows or Tab" to "Move the highlight. Shift + Tab moves back.",
            "Enter" to "Open the highlighted item",
            "Esc or mouse Back" to "Go back or dismiss a menu",
            "Mouse wheel" to "Scroll the list under the pointer",
            "Shift + wheel" to "Move through time on the Guide",
            "Click and drag" to "Pan the Guide without starting playback",
            "Right-click a recording" to "Show recording actions"
        )
        labels().forEach { (keys, action) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(keys, Modifier.weight(0.36f), style = MaterialTheme.typography.titleMedium)
                Text(action, Modifier.weight(0.64f))
            }
            HorizontalDivider()
        }
        Text("Change the number shortcuts by moving pages in Menu & features.")
    }
}
