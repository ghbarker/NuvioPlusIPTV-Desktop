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

@Composable
internal fun TvGuideHeader(
    channel: LiveChannel?, program: EpgProgram?, now: Long, back: () -> Unit,
    details: () -> Unit, controls: @Composable RowScope.() -> Unit
) {
    val settings by LiveTvPreferences.settings.collectAsState()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        val height = if (!settings.showPreview && !settings.showProgramDetails) 48.dp else (maxWidth * .18f).coerceIn(134.dp, 222.dp).coerceAtMost(maxHeight * .34f)
        Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("‹  Guide", Modifier.tvTarget("guide", first = true).background(Color.White, RoundedCornerShape(24.dp))
                        .clickable(onClick = back).padding(horizontal = 16.dp, vertical = 8.dp),
                        color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    controls()
                    Text(formatClock(now), fontSize = 15.sp, color = Color.LightGray)
                }
                Spacer(Modifier.height(10.dp))
                if (settings.showProgramDetails && channel != null) Row(Modifier.fillMaxWidth().tvTarget(channel.key, first = true)
                    .clickable(enabled = program != null, onClick = details).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (settings.showChannelLogos && !channel.logo.isNullOrBlank()) AsyncImage(channel.logo, null, Modifier.size((height * .45f))
                        .background(Color.White.copy(alpha = .09f), RoundedCornerShape(12.dp)).padding(8.dp))
                    Column {
                        val label = if (settings.showPlaylistInInfo && channel.sourceName.isNotBlank()) {
                            "${channel.name}  ·  ${channel.sourceName}"
                        } else channel.name
                        Text(label, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 18.sp, color = Color.LightGray, maxLines = 1)
                        Text(program?.title ?: "No listings", fontSize = 23.sp, lineHeight = 28.sp,
                            fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (program != null) {
                            Text(formatClock(program.startMs) + " – " + formatClock(program.stopMs),
                                fontSize = 14.sp, lineHeight = 19.sp, color = Color.White)
                            if (program.startMs <= now && now < program.stopMs) {
                                val progress = (now - program.startMs).toFloat() / (program.stopMs - program.startMs)
                                Box(Modifier.padding(vertical = 4.dp).width(240.dp).height(3.dp).background(Color.DarkGray)) {
                                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(tvRed))
                                }
                            }
                            if (height >= 165.dp) Text(program.descriptionText.orEmpty(), maxLines = if (height >= 195.dp) 2 else 1,
                                overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 18.sp, color = Color.LightGray)
                        }
                    }
                }
            }
            if (settings.showPreview) TvPreviewSlot(Modifier.width(height * 16f / 9f).fillMaxHeight())
        }
    }
}
