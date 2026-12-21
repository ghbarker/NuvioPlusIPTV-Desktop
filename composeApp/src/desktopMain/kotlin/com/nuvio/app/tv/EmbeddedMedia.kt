/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalNuvioPlatformDensity
import com.nuvio.app.features.player.desktop.AwtNativeViewResolver
import com.nuvio.app.tv.MediaLink.*
import java.awt.Canvas
import java.awt.EventQueue

// Values match MediaRoom::Command in media_room.inc. The site cannot send commands back.
private enum class MediaLink(val id: Int, val label: String) {
    Home(102, "Home"),
    Subscriptions(103, "Subscriptions"), Channels(104, "Channels"), Shorts(105, "Shorts"),
    Gaming(106, "Gaming"), History(107, "History"), Library(108, "Library"),
    Explore(109, "Explore")
}

@Composable
internal fun EmbeddedMedia(
    section: MediaDesk.Room, minimized: Boolean, bounds: Modifier,
    localTracks: () -> Unit,
) {
    val host = remember(section) {
        object : Canvas() {
            override fun addNotify() {
                super.addNotify()
                // Resolve the heavyweight peer on the EDT. WebView creation and teardown
                // use the media worker so Windows can still dispatch child window messages.
                EventQueue.invokeLater {
                    if (isDisplayable && MediaDesk.room.value === section) {
                        val parent = runCatching { AwtNativeViewResolver.resolveNativeViewPointer(this) }.getOrDefault(0L)
                        MediaDesk.attach(section, parent)
                    }
                }
            }
        }
    }
    val panel = if (minimized) Modifier.size(1.dp) else bounds.background(Color(0xff0c0c0e))
        .clickable(remember(section) { MutableInteractionSource() }, null) {}
    Column(panel) {
        if (!minimized) MediaToolbar(section, localTracks)
        CompositionLocalProvider(LocalDensity provides LocalNuvioPlatformDensity.current) {
            SwingPanel(factory = { host }, modifier = Modifier.fillMaxSize(), background = Color.Black)
        }
    }
}

@Composable
internal fun MediaToolbar(section: MediaDesk.Room, localTracks: () -> Unit) {
    val links = remember(section.music) {
        if (section.music) listOf(Home, Explore, Library, History)
        else listOf(Home, Subscriptions, Channels, Shorts, Gaming, History)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val canGoBack by section.canGoBack.collectAsState()
        if (canGoBack) IconButton(onClick = section::goBack) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Previous page", tint = Color.White)
        }
        Text(if (section.music) "Music" else "NuTube", Modifier.padding(horizontal = 10.dp),
            style = MaterialTheme.typography.titleLarge, color = Color.White)
        if (section.music) TextButton(onClick = localTracks) { Text("Local tracks") }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            for (link in links) TextButton(onClick = { section.navigate(link.id) }) {
                Text(link.label, color = Color.White, maxLines = 1)
            }
        }
    }
}
