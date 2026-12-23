/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.sports.ChannelRegions
import com.nuvio.app.features.livetv.sports.SportsAutoplay
import com.nuvio.app.features.livetv.sports.SportsAutoplayMode
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsScoreDelay
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.probe.sportsProbeSupported
import com.nuvio.app.features.livetv.ui.BackupOrderDialog
import com.nuvio.app.features.livetv.ui.ChoiceDialog
import com.nuvio.app.features.livetv.ui.SportsChannelChecksDialog
import com.nuvio.app.features.livetv.ui.scoreDelayLabel
import com.nuvio.app.features.livetv.ui.sportsChannelCheckMode
import com.nuvio.app.features.livetv.ui.titleResource
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class SportsOption { Follow, Arrange, Region, ScoreDelay, Design, Autoplay, Limit, Checks, Order, ChannelRegion, Links, Forget }

@Composable
internal fun WindowsSportsSettings(isTablet: Boolean) {
    val repo = SportsRepository
    val settings by repo.settings.collectAsStateWithLifecycle()
    val follows by repo.follows.collectAsStateWithLifecycle()
    val profileGeneration by LiveTvPreferences.activeProfileGenerationFlow.collectAsStateWithLifecycle()
    var option by remember(profileGeneration) { mutableStateOf<SportsOption?>(null) }
    var refreshRequested by remember(profileGeneration) { mutableStateOf(false) }
    LaunchedEffect(refreshRequested) {
        if (refreshRequested) {
            delay(3000)
            refreshRequested = false
        }
    }
    val close = { option = null }
    fun update(transform: (SportsSettings) -> SportsSettings) {
        repo.updateSettings { current ->
            if (LiveTvPreferences.activeProfileGenerationFlow.value == profileGeneration) transform(current) else current
        }
    }
    @Composable fun action(
        title: StringResource,
        choice: SportsOption,
        description: StringResource? = null,
        value: String? = null,
        enabled: Boolean = true,
        divide: Boolean = true,
    ) {
        if (divide) SettingsGroupDivider(isTablet = isTablet)
        SettingsNavigationRow(
            title = stringResource(title), description = description?.let { stringResource(it) },
            isTablet = isTablet, enabled = enabled,
            trailingContent = { if (value != null) Text(value, color = MaterialTheme.nuvio.colors.textSecondary) },
            onClick = { option = choice },
        )
    }
    @Composable fun toggle(
        title: StringResource,
        description: StringResource,
        checked: Boolean,
        divide: Boolean = true,
        change: (Boolean) -> Unit,
    ) {
        if (divide) SettingsGroupDivider(isTablet = isTablet)
        SettingsSwitchRow(
            title = stringResource(title), description = stringResource(description), checked = checked,
            isTablet = isTablet, onCheckedChange = change,
        )
    }

    SettingsSection(stringResource(Res.string.livetv_sports_your_teams), isTablet) {
        SettingsGroup(isTablet = isTablet) {
            toggle(Res.string.livetv_sports_show, Res.string.livetv_sports_show_description, settings.showInSidebar, divide = false) {
                repo.setShowInSidebar(it)
            }
            action(Res.string.windows_sports_follow_teams_leagues, SportsOption.Follow, Res.string.windows_sports_follow_description)
            action(Res.string.windows_sports_arrange, SportsOption.Arrange)
            action(Res.string.livetv_sports_region, SportsOption.Region, value = sportsRegionLabel(settings.region))
        }
    }
    SettingsSection(stringResource(Res.string.livetv_section_watching), isTablet) {
        SettingsGroup(isTablet = isTablet) {
            toggle(Res.string.livetv_sports_hide_scores, Res.string.livetv_sports_hide_scores_description, settings.hideScores, divide = false) {
                on -> update { it.copy(hideScores = on) }
            }
            if (!settings.hideScores) {
                action(Res.string.livetv_sports_score_delay, SportsOption.ScoreDelay,
                    Res.string.livetv_sports_score_delay_description, scoreDelayLabel(settings.scoreDelaySeconds))
            }
            action(Res.string.mobile_card_design, SportsOption.Design, Res.string.mobile_card_design_desc,
                stringResource(if (settings.cardDesign == "split") Res.string.windows_sports_design_split else Res.string.windows_sports_design_gradient))
            toggle(Res.string.livetv_sports_score_chip, Res.string.livetv_sports_score_chip_description, settings.scoreOnInfoBar) {
                on -> update { it.copy(scoreOnInfoBar = on) }
            }
            if (settings.scoreOnInfoBar) {
                toggle(Res.string.windows_sports_corner_card, Res.string.windows_sports_corner_card_description, settings.cornerCard != false) {
                    on -> update { it.copy(cornerCard = on) }
                }
            }
            toggle(Res.string.windows_sports_pins, Res.string.windows_sports_pins_description, settings.pinnedScores != false) {
                on -> update { it.copy(pinnedScores = on) }
            }
            if (!settings.hideScores) {
                toggle(Res.string.livetv_windows_other_scores, Res.string.livetv_windows_other_scores_description, settings.goalPopups) {
                    on -> update { it.copy(goalPopups = on) }
                }
            }
            toggle(Res.string.sharing_f_live_sports_videowindow, Res.string.windows_sports_video_description, settings.videoWindow) {
                on -> update { it.copy(videoWindow = on) }
            }
            toggle(Res.string.livetv_sports_plain_rows, Res.string.livetv_sports_plain_rows_description, settings.plainGameRows) {
                on -> update { it.copy(plainGameRows = on) }
            }
            toggle(Res.string.livetv_sports_jump_cards, Res.string.livetv_sports_jump_cards_description, settings.jumpBetweenCards) {
                on -> update { it.copy(jumpBetweenCards = on) }
            }
            toggle(Res.string.livetv_sports_only_my_channels, Res.string.livetv_sports_only_my_channels_description, settings.onlyOnMyChannels) {
                on -> update { it.copy(onlyOnMyChannels = on) }
            }
            toggle(Res.string.livetv_sports_include_hidden_groups, Res.string.livetv_sports_include_hidden_groups_description, settings.includeHiddenGroups) {
                on -> update { it.copy(includeHiddenGroups = on) }
            }
            toggle(Res.string.livetv_sports_best_channel_first, Res.string.livetv_sports_best_channel_first_description, settings.bestChannelFirst) {
                on -> update { it.copy(bestChannelFirst = on) }
            }
            action(Res.string.livetv_sports_autoplay, SportsOption.Autoplay, Res.string.livetv_sports_autoplay_hint,
                stringResource(settings.gameAutoplay.titleResource()))
            if (settings.gameAutoplay == SportsAutoplayMode.CHECK) {
                action(Res.string.livetv_sports_autoplay_limit, SportsOption.Limit, Res.string.livetv_sports_autoplay_limit_hint,
                    settings.gameAutoplayChecks.toString())
            }
            if (sportsProbeSupported) {
                val mode = sportsChannelCheckMode(settings.autoCheckChannels, settings.checkChannelsDuringPlayback)
                action(Res.string.sports_channel_checks, SportsOption.Checks, Res.string.sports_channel_checks_description, stringResource(mode.label))
            }
        }
    }
    SettingsSection(stringResource(Res.string.livetv_section_reminders), isTablet) {
        GameAlertsSettings(isTablet)
    }
    SettingsSection(stringResource(Res.string.media_channels), isTablet) {
        SettingsGroup(isTablet = isTablet) {
            action(Res.string.livetv_backup_order_title, SportsOption.Order, Res.string.livetv_backup_order_row_subtitle, divide = false)
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.windows_sports_find_channels_again),
                description = stringResource(if (refreshRequested) Res.string.windows_sports_refresh_requested else Res.string.windows_sports_find_channels_description),
                isTablet = isTablet, enabled = !refreshRequested,
                onClick = { repo.refreshNow(); refreshRequested = true },
            )
            action(Res.string.livetv_sports_channels_from, SportsOption.ChannelRegion, value = stringResource(ChannelRegions.name(settings.channelRegion)))
            SettingsGroupDivider(isTablet = isTablet)
            SportsPreferredGroupsRow(settings, isTablet)
            val picks = settings.networkChannels.size + settings.eventChannels.size + settings.teamChannels.size + settings.leagueChannels.size
            action(Res.string.windows_sports_links, SportsOption.Links, value = (picks + settings.leagueNetworkChannels.size).toString())
            val fixes = picks + settings.blocked.size
            action(Res.string.livetv_sports_clear_fixes, SportsOption.Forget, Res.string.livetv_sports_clear_fixes_description,
                value = fixes.toString(), enabled = fixes > 0)
        }
    }
    SettingsSection(stringResource(Res.string.windows_sports_replays), isTablet) {
        SettingsGroup(isTablet = isTablet) {
            toggle(Res.string.livetv_sports_show_highlights, Res.string.livetv_sports_show_highlights_description, settings.showHighlights, divide = false) {
                on -> update { it.copy(showHighlights = on) }
            }
            toggle(Res.string.livetv_sports_show_condensed, Res.string.livetv_sports_show_condensed_description, settings.showCondensed) {
                on -> update { it.copy(showCondensed = on) }
            }
        }
        Text(stringResource(Res.string.windows_sports_scores_credit), color = MaterialTheme.nuvio.colors.textSecondary,
            style = MaterialTheme.typography.bodySmall)
    }

    when (option) {
        SportsOption.Follow -> PickYourTeamsSheet(settings, follows, onDismiss = close)
        SportsOption.Arrange -> WindowsArrangeSportsDialog(close)
        SportsOption.Region -> ChoiceDialog(
            stringResource(Res.string.livetv_sports_region),
            listOf("" to sportsRegionLabel("")) + SportsCatalog.regions.map { (code, label) -> code to stringResource(label) },
            settings.region, close,
        ) { region -> update { it.copy(region = region) } }
        SportsOption.ScoreDelay -> ChoiceDialog(stringResource(Res.string.livetv_sports_score_delay),
            SportsScoreDelay.CHOICES.map { it to scoreDelayLabel(it) }, settings.scoreDelaySeconds, close,
        ) { seconds -> update { it.copy(scoreDelaySeconds = seconds) } }
        SportsOption.Design -> ChoiceDialog(stringResource(Res.string.mobile_card_design),
            listOf("gradient" to stringResource(Res.string.windows_sports_design_gradient), "split" to stringResource(Res.string.windows_sports_design_split)),
            if (settings.cardDesign == "split") "split" else "gradient", close,
        ) { design -> update { it.copy(cardDesign = design) } }
        SportsOption.Autoplay -> ChoiceDialog(stringResource(Res.string.livetv_sports_autoplay),
            SportsAutoplayMode.entries.map { it to stringResource(it.titleResource()) }, settings.gameAutoplay, close,
        ) { choice -> update { it.copy(gameAutoplayChoice = choice) } }
        SportsOption.Limit -> ChoiceDialog(stringResource(Res.string.livetv_sports_autoplay_limit),
            SportsAutoplay.checkChoices.map { it to it.toString() }, settings.gameAutoplayChecks, close,
        ) { limit -> update { it.copy(gameAutoplayChecks = limit) } }
        SportsOption.Checks -> SportsChannelChecksDialog(sportsChannelCheckMode(settings.autoCheckChannels, settings.checkChannelsDuringPlayback), close)
        SportsOption.Order -> BackupOrderDialog(close)
        SportsOption.ChannelRegion -> ChoiceDialog(stringResource(Res.string.livetv_sports_channels_from),
            ChannelRegions.all.map { (code, label) -> code to stringResource(label) }, settings.channelRegion, close,
        ) { region -> update { it.copy(channelRegion = region) } }
        SportsOption.Links -> WindowsSportsChannelLinksDialog(close)
        SportsOption.Forget -> DialogSurface(onDismissRequest = close, title = stringResource(Res.string.livetv_sports_clear_fixes),
            message = stringResource(Res.string.windows_sports_confirm_clear)) {
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = close)
                DialogButton(text = stringResource(Res.string.action_clear), onClick = {
                    if (LiveTvPreferences.activeProfileGenerationFlow.value == profileGeneration) repo.clearFixes()
                    close()
                })
            }
        }
        null -> Unit
    }
}

@Composable
private fun sportsRegionLabel(region: String): String {
    val name = stringResource(SportsCatalog.regionName(region.ifBlank { SportsCatalog.deviceRegion() }))
    return if (region.isBlank()) stringResource(Res.string.livetv_sports_automatic_region, name) else name
}
