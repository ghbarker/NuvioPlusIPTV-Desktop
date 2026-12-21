/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.nuvio.app.LocalTvSurface
import kotlinx.coroutines.delay

/** Desktop adaptation of the artwork deferral in homelessbrian/NuvioPlusIPTV#468.
 * Native wheel, drag and key events stay with Compose. Only new logo work waits.
 */
internal class SportsLogoGate {
    var moving by mutableStateOf(false)
        private set

    suspend fun update(scrolling: Boolean) {
        if (!scrolling && moving) delay(100)
        moving = scrolling
    }
}

private val LocalLogoGate = staticCompositionLocalOf<SportsLogoGate?> { null }

@Composable
internal fun SportsColumn(
    modifier: Modifier,
    contentPadding: PaddingValues,
    verticalArrangement: Arrangement.Vertical,
    content: LazyListScope.() -> Unit,
) {
    val state = rememberLazyListState()
    val gate = if (LocalTvSurface.current != null) remember { SportsLogoGate() } else null
    if (gate != null) {
        val scrolling = state.isScrollInProgress
        LaunchedEffect(gate, scrolling) { gate.update(scrolling) }
    }
    CompositionLocalProvider(LocalLogoGate provides gate) {
        LazyColumn(modifier, state, contentPadding, verticalArrangement = verticalArrangement, content = content)
    }
}

@Composable
internal fun sportsLogoReady(): Boolean {
    val gate = LocalLogoGate.current ?: return true
    // Once admitted, never subscribe this logo to scroll state again. A newly composed
    // row uses its usual same-size team initials until scrolling has actually settled.
    val admitted = remember { booleanArrayOf(false) }
    if (admitted[0]) return true
    if (gate.moving) return false
    SideEffect { admitted[0] = true }
    return true
}
