/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import com.nuvio.app.*
import com.nuvio.app.features.livetv.model.*
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.record.matchesGuideAiring
import com.nuvio.app.features.livetv.record.optionalGuideDetails
import com.nuvio.app.features.livetv.sports.SportsDates
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CalendarViewDay
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_back
import nuvio.composeapp.generated.resources.livetv_header_guide
import nuvio.composeapp.generated.resources.livetv_manage_channels
import nuvio.composeapp.generated.resources.livetv_section_catchup
import org.jetbrains.compose.resources.stringResource

internal enum class TvGuideTab(val id: String) {
    Guide("guide"), Channels("channels");

    companion object {
        fun opening(setting: String, previous: String?): TvGuideTab =
            if ((if (setting == "last") previous else setting) == Channels.id) Channels else Guide
    }
}

@Composable
internal fun TvGuideToolbar(
    tab: TvGuideTab,
    now: Long,
    back: () -> Unit,
    select: (TvGuideTab) -> Unit,
    controls: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(onClick = back, modifier = Modifier.size(36.dp).tvTarget("guide-back", first = true)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(Res.string.action_back), tint = colors.textPrimary)
        }
        for (choice in TvGuideTab.entries) {
            val selected = choice == tab
            val foreground = if (selected) colors.background else colors.textPrimary
            Row(
                Modifier.height(40.dp).clip(RoundedCornerShape(20.dp))
                    .background(if (selected) colors.textPrimary else colors.surface)
                    .tvTarget(choice)
                    .selectable(selected, role = Role.Tab) { select(choice) }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(if (choice == TvGuideTab.Guide) Icons.Filled.CalendarViewDay else Icons.Filled.LiveTv,
                    contentDescription = null, tint = foreground, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(if (choice == TvGuideTab.Guide) Res.string.livetv_header_guide else Res.string.livetv_manage_channels),
                    color = foreground, fontSize = 14.sp, maxLines = 1,
                )
            }
        }
        controls()
        Spacer(Modifier.weight(1f))
        Text(formatClock(now), color = colors.textSecondary, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
internal fun TvGuideHeader(
    channel: LiveChannel?, program: EpgProgram?, now: Long, details: () -> Unit,
) {
    val settings by LiveTvPreferences.settings.collectAsState()
    val generation by LiveTvRepository.guideGeneration.collectAsState()
    val profile by LiveTvPreferences.activeProfileGenerationFlow.collectAsState()
    // Guide rows are light projections. Look up just the settled programme and
    // discard late results when the profile, channel, airing or guide changes.
    var full by remember(profile, generation, channel?.key, program) { mutableStateOf<EpgProgram?>(null) }
    LaunchedEffect(profile, generation, channel?.key, program, settings.showProgramDetails) {
        if (!settings.showProgramDetails || channel == null || program == null ||
            program.eventScheduleEstimatedEnd != null) return@LaunchedEffect
        delay(250)
        full = optionalGuideDetails { LiveTvRepository.programDetails(channel.key, program.startMs) }
            ?.takeIf { program.matchesGuideAiring(it) }
    }
    if (!settings.showPreview && (!settings.showProgramDetails || channel == null)) return
    val show = full ?: program
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        val height = (maxWidth * .15f).coerceIn(128.dp, 176.dp).coerceAtMost(maxHeight * .31f)
        Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (settings.showProgramDetails && channel != null && this@BoxWithConstraints.maxWidth >= 880.dp &&
                (settings.showPosters || settings.showChannelLogos)) {
                val poster = show?.icon?.takeIf { settings.showPosters && it.isNotBlank() }
                val logo = channel.logo?.takeIf { settings.showChannelLogos && it.isNotBlank() }
                Box(Modifier.fillMaxHeight().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = .075f)), contentAlignment = Alignment.Center) {
                    when {
                        poster != null -> AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        logo != null -> AsyncImage(logo, null, Modifier.fillMaxSize().padding(9.dp), contentScale = ContentScale.Fit)
                        else -> Text(channel.name.take(3).uppercase(), fontSize = 22.sp, color = Color.LightGray, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                if (settings.showProgramDetails && channel != null) {
                    val label = buildList {
                        if (settings.phoneChannelNumbers) add(channel.number.toString())
                        add(channel.name)
                        if (settings.showPlaylistInInfo && channel.sourceName.isNotBlank()) add(channel.sourceName)
                    }.joinToString("  ·  ")
                    Text(label.uppercase(), Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 17.sp,
                        color = Color.LightGray, maxLines = 1, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Column(Modifier.fillMaxWidth().tvTarget(channel.key, first = true)
                        .clickable(enabled = program != null, onClick = details).padding(horizontal = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(show?.title ?: "No listings", Modifier.weight(1f, fill = false),
                                fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
                                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (channel.catchup != null) Text(stringResource(Res.string.livetv_section_catchup).uppercase(),
                                Modifier.padding(start = 8.dp).background(Color.White.copy(alpha = .12f),
                                    RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                                fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        if (show != null) {
                            val time = buildString {
                                if (SportsDates.localDayKey(now) != SportsDates.localDayKey(show.startMs))
                                    append(SportsDates.dayLabel(show.startMs) + "  ·  ")
                                append(formatClock(show.startMs) + " – " + formatClock(show.stopMs))
                                if (show.isLive(now)) append("  ·  " + ((show.stopMs - now + 59999) / 60000) + " min left")
                                show.category?.takeIf { it.isNotBlank() }?.let { append("  ·  " + it) }
                            }
                            Text(time, fontSize = 14.sp, lineHeight = 19.sp, color = Color.LightGray,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (show.isLive(now)) Box(Modifier.padding(vertical = 5.dp).width(300.dp)
                                .height(4.dp).background(Color.DarkGray, RoundedCornerShape(2.dp))) {
                                Box(Modifier.fillMaxWidth(show.progress(now).coerceIn(0f, 1f))
                                    .fillMaxHeight().background(tvRed, RoundedCornerShape(2.dp)))
                            }
                            Text(show.descriptionText.orEmpty(), maxLines = if (height >= 145.dp) 2 else 1,
                                overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 18.sp, color = Color.LightGray)
                        }
                    }
                }
            }
            if (settings.showPreview) TvPreviewSlot(Modifier.width(height * 16f / 9f).fillMaxHeight())
        }
    }
}
