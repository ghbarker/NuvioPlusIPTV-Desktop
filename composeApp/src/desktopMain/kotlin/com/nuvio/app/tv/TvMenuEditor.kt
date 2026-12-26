/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.i18n.shown
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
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
    Text(tx(Res.string.wct_open_on), style = MaterialTheme.typography.titleMedium)
    Box {
        TvChoice(menu.start.title, false, Icons.Outlined.ArrowDropDown) { choosing = true }
        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
            for (page in TvPage.entries) {
                if (page.start == null || (page != TvPage.Home && !menu.visible(page))) continue
                DropdownMenuItem(text = { Text(shown(page.title)) }, trailingIcon = {
                    if (page == menu.start) Icon(Icons.Outlined.Check, tx(Res.string.wct_selected))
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
    Toggle(tx(Res.string.wct_fit_side_menu_to_screen), live.sideMenuFit) { on ->
        LiveTvPreferences.updateSettings { it.copy(sideMenuFit = on) }
    }
    Toggle(tx(Res.string.wct_show_a_line_above_tv_pages), live.sideMenuLine) { on ->
        LiveTvPreferences.updateSettings { it.copy(sideMenuLine = on) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tx(Res.string.wct_menu_order), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton({ LiveTvPreferences.updateSettings { it.copy(sideMenuOrder =
            it.sideMenuOrder.split(',').filter { id -> TvPage.entries.none { p -> p.id == id.trim() } }.joinToString(",")) }
        }) { Text(tx(Res.string.wct_reset_order)) }
    }
    Text(tx(Res.string.wct_use_the_arrows_or_alt_and_on_a_page_to_m),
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
                        Text(shown(page.title))
                        if (home) Text(tx(Res.string.wct_choose_a_different_opening_page_to_hide), style = MaterialTheme.typography.bodySmall)
                    }
                    if (slot in 1..9) Text("Alt + $slot", Modifier.padding(end = 14.dp), style = MaterialTheme.typography.labelLarge)
                    if (placement) {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            TvChoice(shown(settings.discoverPlace.label), false, Icons.Outlined.ArrowDropDown) { open = true }
                            DropdownMenu(open, { open = false }) {
                                DiscoverPlace.entries.forEach { value ->
                                    DropdownMenuItem(text = { Text(shown(value.label)) }, onClick = {
                                        open = false
                                        settings.placeDiscover(value)
                                    })
                                }
                            }
                        }
                    } else Switch(show, null, enabled = !home)
                }
                IconButton({ move(-1) }, enabled = index > 0) { Icon(Icons.Outlined.KeyboardArrowUp, tx(Res.string.wct_move_x_up, shown(page.title))) }
                IconButton({ move(1) }, enabled = index < menu.pages.lastIndex) { Icon(Icons.Outlined.KeyboardArrowDown, tx(Res.string.wct_move_x_down, shown(page.title))) }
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
        Toggle(tx(Res.string.wct_show_x, shown(page.title)), if (music) settings.music else settings.videos) { setWindowsMedia(settings, music, it) }
        if (music && settings.music) {
            Toggle(tx(Res.string.wct_keep_music_playing_while_browsing), settings.background) {
                settings.change("background", it)
                if (!it && MediaDesk.current.value != null) MediaDesk.stop()
            }
            Toggle(tx(Res.string.wct_background_play), settings.musicBackgroundPlay) {
                settings.changeMusicBackgroundPlay(it)
            }
            Text(tx(Res.string.wct_keep_music_playing_when_the_window_is_mi), style = MaterialTheme.typography.bodySmall)
            MusicPreferences(settings)
            HorizontalDivider()
            Text(tx(Res.string.wct_downloads_background), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Toggle(tx(Res.string.wct_wi_fi_unmetered_downloads_only), settings.musicWifiOnlyDownloads) {
                settings.changeMusicWifiOnlyDownloads(it)
            }
            Toggle(tx(Res.string.wct_keep_music_transfers_running_in_the_syst), settings.keepMusicTransfers) {
                settings.keepMusicTransfersInTray(it)
            }
            HorizontalDivider()
            Text(tx(Res.string.wct_integrations), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            TvChoice(tx(Res.string.wct_open_music_integrations), false, Icons.Outlined.LibraryMusic) {
                settings.openMusicIntegrations = true
            }
            host?.Integrations()
        }
        if (!music && settings.videos) {
            HorizontalDivider()
            Text(tx(Res.string.wct_header_layout), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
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
        Text(tx(Res.string.wct_x_uses_youtube_inside_nuvio_over_your_wi, shown(page.title)),
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable internal fun WindowsControls() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tx(Res.string.wct_navigation), style = MaterialTheme.typography.titleLarge)
        fun labels() = listOf(
            "F6" to tx(Res.string.wct_open_the_side_menu_or_return_to_the_page),
            "Alt + 1 to 9" to tx(Res.string.wct_open_a_page_in_menu_order),
            "Ctrl + ," to tx(Res.string.wct_open_settings),
            "Ctrl + F" to tx(Res.string.wct_search_the_guide_nutube_or_music),
            "Ctrl + Page Up / Page Down" to tx(Res.string.wct_move_a_day_back_or_forward_in_the_guide),
            "Ctrl + Home" to tx(Res.string.wct_return_the_guide_to_now),
            tx(Res.string.wct_arrows_or_tab) to tx(Res.string.wct_move_the_highlight_shift_tab_moves_back),
            "Enter" to tx(Res.string.wct_open_the_highlighted_item),
            tx(Res.string.wct_esc_or_mouse_back) to tx(Res.string.wct_go_back_or_dismiss_a_menu),
            tx(Res.string.wct_mouse_wheel) to tx(Res.string.wct_scroll_the_list_under_the_pointer),
            tx(Res.string.wct_shift_wheel) to tx(Res.string.wct_move_through_time_on_the_guide),
            tx(Res.string.wct_click_and_drag) to tx(Res.string.wct_pan_the_guide_without_starting_playback),
            tx(Res.string.wct_right_click_a_recording) to tx(Res.string.wct_show_recording_actions)
        )
        labels().forEach { (keys, action) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(keys, Modifier.weight(0.36f), style = MaterialTheme.typography.titleMedium)
                Text(action, Modifier.weight(0.64f))
            }
            HorizontalDivider()
        }
        Text(tx(Res.string.wct_change_the_number_shortcuts_by_moving_pa))
    }
}
