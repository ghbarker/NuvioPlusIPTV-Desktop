/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.livetv.ui.DragRow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.onDesktopSecondaryClick
import com.nuvio.app.tvTarget
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.windows_home_nutube_options
import nuvio.composeapp.generated.resources.windows_home_nutube_remove
import nuvio.composeapp.generated.resources.windows_home_nutube_resume_at
import nuvio.composeapp.generated.resources.windows_home_nutube_resume_row
import org.jetbrains.compose.resources.stringResource

/** A separate Home row for videos played in the Windows NuTube player. */
@Composable
internal fun WindowsNuTubeHomeRow(
    entries: List<NuTubeHistoryEntry>,
    sectionPadding: Dp,
    onResume: (NuTubeHistoryEntry) -> Unit,
    onRemove: (NuTubeHistoryEntry) -> Unit,
) {
    if (entries.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(Res.string.windows_home_nutube_resume_row),
            Modifier.padding(horizontal = sectionPadding),
            style = MaterialTheme.typography.titleLarge,
        )
        DragRow(
            contentPadding = PaddingValues(horizontal = sectionPadding, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(entries, key = { _, item -> item.tile.path }) { index, item ->
                var showOptions by remember(item.tile.path) { mutableStateOf(false) }
                val description = stringResource(Res.string.windows_home_nutube_resume_at, mediaTime(item.position))
                Column(
                    Modifier.width(236.dp)
                        .clip(shape)
                        .background(colors.surfaceVariant)
                        .tvTarget(item.tile.path, first = index == 0)
                        .onDesktopSecondaryClick { showOptions = true }
                        .clickable(onClickLabel = description) { onResume(item) },
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(colors.surface)) {
                        if (item.artwork.isNotEmpty()) {
                            AsyncImage(item.artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Icon(Icons.Outlined.PlayArrow, null, Modifier.align(Alignment.Center).size(38.dp))
                        }
                        Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                            IconButton(
                                onClick = { showOptions = true },
                                modifier = Modifier.tvTarget("options:${item.tile.path}")
                                    .background(Color.Black.copy(alpha = .7f), shape),
                            ) {
                                Icon(
                                    Icons.Outlined.MoreVert,
                                    stringResource(Res.string.windows_home_nutube_options, item.tile.title),
                                    tint = Color.White,
                                )
                            }
                            DropdownMenu(expanded = showOptions, onDismissRequest = { showOptions = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.windows_home_nutube_remove)) },
                                    onClick = {
                                        showOptions = false
                                        onRemove(item)
                                    },
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { item.percent.coerceIn(0, 100) / 100f },
                            modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter),
                        )
                    }
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.tile.title, color = colors.onSurfaceVariant, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
