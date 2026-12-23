/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.nuvio.app.core.ui.onDesktopHorizontalWheel
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import org.jetbrains.compose.resources.stringResource
import nuvio.composeapp.generated.resources.*

internal enum class TvGuideSection { All, Guide, Sports, Demand, Calendar, Recordings, Backup }
internal fun TvGuideSection.label() = when (this) {
    TvGuideSection.All -> Res.string.compose_settings_page_livetv
    TvGuideSection.Guide -> Res.string.livetv_section_guides
    TvGuideSection.Sports -> Res.string.livetv_sports
    TvGuideSection.Demand -> Res.string.livetv_section_on_demand
    TvGuideSection.Calendar -> Res.string.livetv_ui_calendar
    TvGuideSection.Recordings -> Res.string.livetv_section_recordings
    TvGuideSection.Backup -> Res.string.livetv_section_backup
}
internal val LocalGuideSection = staticCompositionLocalOf { TvGuideSection.All }

/** TV's Horizon layout keeps the active page full width. No second navigation drawer. */
@Composable
internal fun TvSettingsTabs(
    page: SettingsPage, section: TvGuideSection, option: TvOption?,
    open: (SettingsPage, TvGuideSection) -> Unit,
    choose: (TvOption) -> Unit, profile: (() -> Unit)?, party: (() -> Unit)?
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val root = generateSequence(page) { it.parentPage }.first { it.parentPage == null || it.parentPage == SettingsPage.Root }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        @Composable fun arrow(forward: Boolean) {
            val available = if (forward) scroll.canScrollForward else scroll.canScrollBackward
            IconButton(
                enabled = available,
                onClick = {
                    val step = (scroll.viewportSize * 0.72f).toInt().coerceAtLeast(1)
                    scope.launch { scroll.animateScrollTo(scroll.value + if (forward) step else -step) }
                }
            ) {
                Icon(if (forward) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft,
                    if (forward) "More settings" else "Previous settings",
                    tint = MaterialTheme.colorScheme.onBackground.copy(alpha = if (available) 1f else .35f))
            }
        }
        arrow(false)
        Row(Modifier.weight(1f).onDesktopHorizontalWheel { scroll.dispatchRawDelta(it) }
            .horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun entry(target: SettingsPage, group: TvGuideSection = TvGuideSection.All,
                                  label: String = stringResource(target.titleRes), glyph: ImageVector = target.icon,
                                  selected: Boolean = option == null && root == target && (target != SettingsPage.LiveTv || section == group),
                                  action: () -> Unit = { open(target, group) }) {
                val anchor = remember { BringIntoViewRequester() }
                LaunchedEffect(selected) { if (selected) anchor.bringIntoView() }
                TvChoice(label, selected, glyph, first = target == SettingsPage.Root, last = target == SettingsPage.About,
                    modifier = Modifier.bringIntoViewRequester(anchor), click = action)
            }
            @Composable fun extra(value: TvOption) {
                entry(SettingsPage.Layout, label = value.title, glyph = value.glyph,
                    selected = option == value, action = { choose(value) })
            }
            entry(SettingsPage.Root, label = "Search settings", glyph = Icons.Outlined.Search)
            entry(SettingsPage.Account)
            entry(SettingsPage.Sharing)
            if (profile != null) TvChoice("Profiles", false, Icons.Outlined.Person, click = profile)
            if (party != null) TvChoice("Watch Party", false, Icons.Outlined.Groups, click = party)
            entry(SettingsPage.Appearance)
            entry(SettingsPage.Layout)
            extra(TvOption.Menu)
            entry(SettingsPage.ContentDiscovery)
            entry(SettingsPage.Playback)
            extra(TvOption.Controls)
            entry(SettingsPage.LiveTv, glyph = Icons.Outlined.LiveTv)
            entry(SettingsPage.LiveTv, TvGuideSection.Guide, stringResource(Res.string.livetv_section_guides), Icons.Outlined.ViewWeek)
            entry(SettingsPage.LiveTv, TvGuideSection.Demand, stringResource(Res.string.livetv_section_on_demand), Icons.Outlined.Movie)
            if (com.nuvio.app.core.build.AppFeaturePolicy.downloadsEnabled) extra(TvOption.Downloads)
            entry(SettingsPage.LiveTv, TvGuideSection.Sports, stringResource(Res.string.livetv_sports), Icons.Outlined.SportsSoccer)
            extra(TvOption.Music)
            extra(TvOption.NuTube)
            entry(SettingsPage.LiveTv, TvGuideSection.Calendar, stringResource(Res.string.livetv_ui_calendar), Icons.Outlined.DateRange)
            entry(SettingsPage.LiveTv, TvGuideSection.Recordings, stringResource(Res.string.livetv_section_recordings), Icons.Outlined.FiberManualRecord)
            entry(SettingsPage.LiveTv, TvGuideSection.Backup, stringResource(Res.string.livetv_section_backup), Icons.Outlined.Backup)
            extra(TvOption.Vpn)
            entry(SettingsPage.Integrations)
            entry(SettingsPage.TraktAuthentication)
            entry(SettingsPage.Advanced)
            entry(SettingsPage.About)
        }
        arrow(true)
    }
}

internal val TvOption.glyph: ImageVector get() = when (this) {
    TvOption.Menu -> Icons.Outlined.Tune
    TvOption.Downloads -> Icons.Outlined.Download
    TvOption.Music -> Icons.Outlined.MusicNote
    TvOption.NuTube -> Icons.Outlined.SmartDisplay
    TvOption.Controls -> Icons.Outlined.Keyboard
    TvOption.Vpn -> Icons.Outlined.Shield
}

internal fun tvSearchEntries(): List<SettingsSearchEntry> = TvOption.entries.mapNotNull { option ->
    if (option == TvOption.Downloads && !com.nuvio.app.core.build.AppFeaturePolicy.downloadsEnabled) return@mapNotNull null
    val description = when (option) {
        TvOption.Menu -> "Open on, startup page, sidebar order, fit side menu, divider line, show or hide pages, preview and layout"
        TvOption.Downloads -> "Movie and music folders, online music download quality, Wi-Fi unmetered downloads only, Navidrome download quality, export music"
        TvOption.Music -> "YouTube Music, Quick Picks, Daily Mixes, Discover, Explore, Library, background play, play while browsing, audio quality, streaming quality, gapless crossfade, autoplay, equalizer off flat bass vocals treble rock, playback speed, skip silence, sleep timer, Wi-Fi downloads, add-ons, integrations, Navidrome, WebDAV, radio, Last.fm"
        TvOption.NuTube -> "Show NuTube, YouTube, TV sign-in activation code, columns 3 4 5, clock, hide Shorts, Continue Watching on Home, resume, autoplay, video quality, codec, device compatibility mode, playback speed, volume offset, live chat overlay appearance, pinned playlists, subtitles, DeArrow, SponsorBlock, content filters, content region, choose and reorder tabs, remember last tab"
        TvOption.Controls -> "Shortcuts, keys, navigation, mouse wheel and guide scrolling"
        TvOption.Vpn -> "VPN profiles, WireGuard, OpenVPN, protection and routing"
    }
    SettingsSearchEntry("windows-" + option.name, option.title, description, option.title,
        "", "Windows", option.glyph, SettingsSearchTarget.Desktop(option))
}
