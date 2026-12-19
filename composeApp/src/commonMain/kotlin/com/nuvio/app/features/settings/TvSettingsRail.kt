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
import androidx.compose.ui.Modifier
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

@Composable
internal fun TvSettingsRail(
    page: SettingsPage, category: SettingsCategory, section: TvGuideSection,
    chooseGroup: (SettingsCategory) -> Unit,
    open: (SettingsPage, TvGuideSection) -> Unit,
    menu: () -> Unit, profile: (() -> Unit)?, party: (() -> Unit)?
) {
    Column(Modifier.width(224.dp).fillMaxHeight().verticalScroll(rememberScrollState())
        .padding(start = 12.dp, top = 26.dp, end = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        TvSectionTitle(stringResource(Res.string.compose_settings_page_root), Modifier.padding(bottom = 12.dp))
        @Composable fun entry(target: SettingsPage, group: TvGuideSection = TvGuideSection.All,
                              label: String = stringResource(target.titleRes), glyph: ImageVector = target.icon) {
            TvChoice(label, page == target && (target != SettingsPage.LiveTv || section == group),
                glyph, first = true, modifier = Modifier.fillMaxWidth()) { open(target, group) }
        }
        SettingsCategory.entries.forEach { group ->
            TvChoice(stringResource(group.labelRes), page == SettingsPage.Root && category == group,
                group.icon, first = true, modifier = Modifier.fillMaxWidth()) { chooseGroup(group) }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        entry(SettingsPage.Account)
        if (profile != null) TvChoice("Profiles", false, Icons.Outlined.Person, true, modifier = Modifier.fillMaxWidth(), click = profile)
        entry(SettingsPage.Sharing)
        if (party != null) TvChoice("Watch Party", false, Icons.Outlined.Groups, true, modifier = Modifier.fillMaxWidth(), click = party)
        entry(SettingsPage.Appearance)
        entry(SettingsPage.Layout)
        entry(SettingsPage.ContentDiscovery)
        entry(SettingsPage.Playback)
        entry(SettingsPage.Integrations)
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        entry(SettingsPage.LiveTv, glyph = Icons.Outlined.LiveTv)
        entry(SettingsPage.LiveTv, TvGuideSection.Guide, stringResource(Res.string.livetv_section_guides), Icons.Outlined.ViewWeek)
        entry(SettingsPage.LiveTv, TvGuideSection.Demand, stringResource(Res.string.livetv_section_on_demand), Icons.Outlined.Movie)
        entry(SettingsPage.LiveTv, TvGuideSection.Sports, stringResource(Res.string.livetv_sports), Icons.Outlined.SportsSoccer)
        entry(SettingsPage.LiveTv, TvGuideSection.Calendar, stringResource(Res.string.livetv_ui_calendar), Icons.Outlined.DateRange)
        entry(SettingsPage.LiveTv, TvGuideSection.Recordings, stringResource(Res.string.livetv_section_recordings), Icons.Outlined.FiberManualRecord)
        entry(SettingsPage.LiveTv, TvGuideSection.Backup, stringResource(Res.string.livetv_section_backup), Icons.Outlined.Backup)
        TvChoice("Menu & features", false, Icons.Outlined.Tune, true, modifier = Modifier.fillMaxWidth(), click = menu)
        entry(SettingsPage.Advanced)
        entry(SettingsPage.About)
    }
}
