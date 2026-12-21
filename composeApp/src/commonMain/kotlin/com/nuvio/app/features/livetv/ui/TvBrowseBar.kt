/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.TvSectionTitle
import com.nuvio.app.core.ui.FullscreenActionButton
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.tvTarget
import kotlinx.coroutines.delay

/** Keep Back and page actions reachable when a translated tab strip exceeds the window. */
@Composable
internal fun TvBrowseBar(
    title: String,
    back: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    tabs: (@Composable RowScope.() -> Unit)? = null,
) {
    val color = MaterialTheme.nuvio.colors.textPrimary
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(back, Modifier.tvTarget("back", first = true)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = color)
        }
        if (tabs == null) TvSectionTitle(title, Modifier.weight(1f))
        else {
            TvSectionTitle(title, Modifier.widthIn(max = 235.dp))
            val scroll = rememberScrollState()
            Row(Modifier.weight(1f).browseMouse(null, scroll).horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp), content = tabs)
        }
        FullscreenActionButton(contentColor = color)
        actions()
        BrowseClock()
    }
}

@Composable
private fun BrowseClock() {
    val now by produceState(LiveTvClock.nowMs()) {
        while (true) {
            delay(60_000L - LiveTvClock.nowMs() % 60_000L)
            value = LiveTvClock.nowMs()
        }
    }
    Text(formatClock(now), style = MaterialTheme.typography.titleMedium, maxLines = 1,
        color = MaterialTheme.nuvio.colors.textPrimary)
}
