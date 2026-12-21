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
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.onDesktopSecondaryClick
import com.nuvio.app.features.livetv.record.*
import com.nuvio.app.tvRed
import com.nuvio.app.tvTarget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_rec_episodes
import org.jetbrains.compose.resources.pluralStringResource

/** Present the existing local/network entries without changing grouping, resume or playback policy. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvRecordedPane(
    entries: List<RecordedEntry>, selectedKey: String?, select: (String) -> Unit,
    openShow: (RecordedShow) -> Unit, openSingle: (LiveTvRecording) -> Unit,
    options: (LiveTvRecording) -> Unit,
    episode: @Composable (LiveTvRecording, Boolean, Boolean, Modifier) -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    val selected = remember(entries, selectedKey) {
        entries.firstOrNull { it.key == selectedKey } ?: entries.firstOrNull()
    } ?: return
    val shows = rememberLazyListState(initialFirstVisibleItemIndex = entries.indexOf(selected).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val currentShow = remember { FocusRequester() }
    var enter by remember { mutableStateOf<String?>(null) }
    val group = selected as? RecordedShow
    val episodes = group?.episodes ?: listOf((selected as SingleRecording).rec)
    val title = group?.title ?: recordingDisplayTitle(episodes.first().title)
    Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        Box(Modifier.weight(.40f)) {
            LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), state = shows,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.key }) { entry ->
                    val show = entry as? RecordedShow
                    val sample = when (entry) {
                        is RecordedShow -> entry.episodes.last()
                        is SingleRecording -> entry.rec
                    }
                    val name = show?.title ?: recordingDisplayTitle(sample.title)
                    val active = selected.key == entry.key
                    val poster = rememberRecordingPoster(name, sample.channelName)
                    val more = { if (show != null) openShow(show) else options(sample) }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (active) tvRed.copy(alpha = .18f) else colors.surface)
                        .then(if (active) Modifier.focusRequester(currentShow) else Modifier)
                        .onFocusChanged { if (it.isFocused) select(entry.key) }
                        .onFocusChanged { if (it.isFocused) select(entry.key) }
                        .tvTarget(entry.key, first = true) { select(entry.key) }
                        .onDesktopSecondaryClick(more)
                        .combinedClickable(onLongClick = more, onClick = {
                            select(entry.key)
                            if (show != null) enter = entry.key else openSingle(sample)
                        }).padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(60.dp, 84.dp).clip(RoundedCornerShape(8.dp)).background(colors.surfaceCard),
                            contentAlignment = Alignment.Center) {
                            val art = poster ?: sample.channelLogo
                            if (!art.isNullOrBlank()) AsyncImage(art, null, Modifier.fillMaxSize(),
                                contentScale = if (poster == null) ContentScale.Fit else ContentScale.Crop)
                            else Icon(Icons.Filled.PlayArrow, null, tint = colors.textMuted)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(if (show == null) sample.channelName else pluralStringResource(
                                Res.plurals.livetv_rec_episodes, show.episodes.size, show.episodes.size),
                                color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            NuvioDesktopVerticalScrollbar(shows, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        Column(Modifier.weight(.60f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 12.dp))
            key(selected.key) {
                val state = rememberLazyListState()
                val episodeFocus = remember { FocusRequester() }
                var highlighted by remember { mutableStateOf(recordingEntryKey(episodes.first())) }
                LaunchedEffect(enter, selected.key) {
                    if (enter == selected.key) {
                        state.scrollToItem(0)
                        // Lazy rows attach their focus targets after the first layout.
                        snapshotFlow { state.layoutInfo.visibleItemsInfo.any { it.index == 0 } }.first { it }
                        episodeFocus.requestFocus()
                        enter = null
                    }
                }
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp)
                        .onPreviewKeyEvent {
                            if (it.key != Key.DirectionLeft || it.type != KeyEventType.KeyDown) false
                            else {
                                scope.launch {
                                    val i = entries.indexOf(selected)
                                    if (i >= 0 && shows.layoutInfo.visibleItemsInfo.none { row -> row.index == i })
                                        shows.scrollToItem(i)
                                    if (shows.layoutInfo.visibleItemsInfo.any { row -> row.key == selected.key })
                                        currentShow.requestFocus()
                                }
                                true
                            }
                        }, state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(episodes, key = { _, rec -> recordingEntryKey(rec) }) { index, rec ->
                            val id = recordingEntryKey(rec)
                            val target = if (index == 0) Modifier.focusRequester(episodeFocus) else Modifier
                            episode(rec, group != null, id == highlighted, target.tvTarget(id) { highlighted = id })
                        }
                    }
                    NuvioDesktopVerticalScrollbar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        }
    }
}
