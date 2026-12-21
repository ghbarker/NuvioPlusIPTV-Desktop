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
    page: SettingsPage, section: TvGuideSection, windows: Boolean,
    open: (SettingsPage, TvGuideSection) -> Unit,
    folders: Boolean, downloads: () -> Unit,
    menu: () -> Unit, profile: (() -> Unit)?, party: (() -> Unit)?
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
                                  selected: Boolean = !windows && root == target && (target != SettingsPage.LiveTv || section == group),
                                  action: () -> Unit = { open(target, group) }) {
                val anchor = remember { BringIntoViewRequester() }
                LaunchedEffect(selected) { if (selected) anchor.bringIntoView() }
                TvChoice(label, selected, glyph, first = target == SettingsPage.Root, last = target == SettingsPage.About,
                    modifier = Modifier.bringIntoViewRequester(anchor), click = action)
            }
            entry(SettingsPage.Root, glyph = Icons.Outlined.Search)
            entry(SettingsPage.Layout, label = "Menu & features", glyph = Icons.Outlined.Tune, selected = windows && !folders, action = menu)
            entry(SettingsPage.LiveTv, glyph = Icons.Outlined.LiveTv)
            entry(SettingsPage.LiveTv, TvGuideSection.Guide, stringResource(Res.string.livetv_section_guides), Icons.Outlined.ViewWeek)
            entry(SettingsPage.LiveTv, TvGuideSection.Demand, stringResource(Res.string.livetv_section_on_demand), Icons.Outlined.Movie)
            entry(SettingsPage.LiveTv, TvGuideSection.Sports, stringResource(Res.string.livetv_sports), Icons.Outlined.SportsSoccer)
            entry(SettingsPage.LiveTv, TvGuideSection.Calendar, stringResource(Res.string.livetv_ui_calendar), Icons.Outlined.DateRange)
            entry(SettingsPage.LiveTv, TvGuideSection.Recordings, stringResource(Res.string.livetv_section_recordings), Icons.Outlined.FiberManualRecord)
            entry(SettingsPage.Layout, label = "Downloads", glyph = Icons.Outlined.Download,
                selected = windows && folders, action = downloads)
            entry(SettingsPage.LiveTv, TvGuideSection.Backup, stringResource(Res.string.livetv_section_backup), Icons.Outlined.Backup)
            entry(SettingsPage.Account)
            if (profile != null) TvChoice("Profiles", false, Icons.Outlined.Person, click = profile)
            entry(SettingsPage.Sharing)
            if (party != null) TvChoice("Watch Party", false, Icons.Outlined.Groups, click = party)
            entry(SettingsPage.Appearance)
            entry(SettingsPage.Layout)
            entry(SettingsPage.ContentDiscovery)
            entry(SettingsPage.Playback)
            entry(SettingsPage.Integrations)
            entry(SettingsPage.Advanced)
            entry(SettingsPage.About)
        }
        arrow(true)
    }
}
