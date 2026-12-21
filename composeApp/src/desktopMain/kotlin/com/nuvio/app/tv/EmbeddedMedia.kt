/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.TvChoice
import com.nuvio.app.TvSectionTitle
import com.nuvio.app.tvTarget
import com.nuvio.app.core.ui.LocalNuvioPlatformDensity
import com.nuvio.app.features.livetv.ui.browseMouse
import com.nuvio.app.features.player.desktop.AwtNativeViewResolver
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import java.awt.Canvas
import java.awt.EventQueue
import kotlinx.coroutines.*

@Composable
internal fun EmbeddedMedia(
    section: MediaDesk.Room, minimized: Boolean, bounds: Modifier,
    advanceMusic: Boolean = false, localTracks: () -> Unit,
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
    val catalog = section.catalog
    val epoch by section.attached.collectAsState()
    val ticket = catalog.request
    LaunchedEffect(ticket, epoch) {
        if (epoch == 0L) return@LaunchedEffect
        val append = catalog.append
        if (append) section.navigate(112)
        else if (ticket != 0 || catalog.current.path != "/") {
            if (!NativePlayerBridge.mediaOpen(epoch, catalog.targetPath)) {
                if (catalog.playing != null) catalog.useProvider() else catalog.expired(ticket, append)
                return@LaunchedEffect
            }
        }
        if (catalog.web) return@LaunchedEffect
        // A bounded read while loading, never an idle timer. A consent or player page
        // always belongs to the site. Leave it intact if its layout is unknown.
        repeat(28) {
            delay(if (it < 5) 130 else 300)
            if (catalog.web || section.epoch != epoch || MediaDesk.room.value !== section) return@LaunchedEffect
            val page = withContext(Dispatchers.Default) {
                NativePlayerBridge.mediaCards(epoch)?.let(MediaLinks::decode)
            }
            if (page != null && catalog.receive(ticket, page, append)) return@LaunchedEffect
        }
        catalog.expired(ticket, append)
    }
    val panel = if (minimized) Modifier.size(1.dp) else bounds.background(Color(0xff0c0c0e))
        .clickable(remember(section) { MutableInteractionSource() }, null) {}
    Column(panel) {
        val tile = catalog.playing
        if (!minimized) {
            if (tile != null) NowPlayingHeader(section, tile) else MediaToolbar(section, localTracks)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!minimized && !catalog.web) MediaGrid(section)
            // Retain one browser instance while switching between native pages and playback.
            CompositionLocalProvider(LocalDensity provides LocalNuvioPlatformDensity.current) {
                SwingPanel(factory = { host }, modifier = if (catalog.web && !minimized) Modifier.fillMaxSize()
                    else Modifier.size(1.dp), background = Color.Black)
            }
        }
        if (!minimized && tile != null) {
            key(ticket) { OnlineTransport(section, tile, epoch, advanceMusic) }
        }
    }
}

@Composable
internal fun MediaToolbar(section: MediaDesk.Room, localTracks: () -> Unit) {
    val catalog = section.catalog
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (catalog.canReturn) IconButton(section::goBack, Modifier.tvTarget("mediaBack", first = true)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = Color.White)
        }
        TvSectionTitle(if (section.music) "Music" else "NuTube")
        if (catalog.search) {
            val input = remember { FocusRequester() }
            OutlinedTextField(catalog.term, { catalog.term = it.take(160) },
                Modifier.weight(1f).focusRequester(input).onPreviewKeyEvent {
                    when {
                        it.type != KeyEventType.KeyDown -> false
                        it.key == Key.Enter || it.key == Key.NumPadEnter -> { catalog.submit(); true }
                        it.key == Key.Escape -> { catalog.search = false; true }
                        else -> false
                    }
                }, singleLine = true, placeholder = { Text(if (section.music) "Songs, artists and albums" else "Search YouTube") })
            LaunchedEffect(input) { input.requestFocus() }
            Button({ catalog.submit() }, enabled = catalog.term.isNotBlank()) { Text("Search") }
        } else {
            IconButton({ catalog.search = true }, Modifier.tvTarget("mediaSearch", first = !catalog.canReturn)) {
                Icon(Icons.Outlined.Search, "Search", tint = Color.White)
            }
            val scroll = rememberScrollState()
            Row(Modifier.weight(1f).browseMouse(null, scroll).horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                catalog.tabs.forEach { (label, path) ->
                    TvChoice(label, catalog.current.path == path) { catalog.tab(label) }
                }
                if (section.music) TvChoice("Local tracks", false, Icons.Outlined.LibraryMusic, click = localTracks)
            }
            IconButton({ if (catalog.web) catalog.back() else catalog.original() }, Modifier.tvTarget("mediaView")) {
                Icon(if (catalog.web) Icons.Outlined.GridView else Icons.Outlined.Language,
                    if (catalog.web) "Return to cards" else "Open original page", tint = Color.White)
            }
        }
    }
}

@Composable
internal fun MediaGrid(section: MediaDesk.Room) {
    val model = section.catalog
    val page = model.current
    key(page) {
        val grid = rememberLazyGridState(page.index, page.offset)
        val focus = remember { FocusRequester() }
        val target = page.cards.indexOfFirst { it.path == page.selected }.coerceAtLeast(0)
        val active = page.cards.getOrNull(target)
        val music = section.music
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
            val columns = (maxWidth / (if (music) 188.dp else 260.dp)).toInt().coerceIn(2, 9)
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(page.label, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (music) "YouTube Music" else "YouTube", color = Color.LightGray)
                }
                if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Spacer(Modifier.height(4.dp))
                LazyVerticalGrid(columns = GridCells.Fixed(columns), state = grid, modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    itemsIndexed(page.cards, key = { _, card -> card.path }) { index, card ->
                        val highlight = if (index == target) Modifier.focusRequester(focus) else Modifier
                        Column(highlight.clip(RoundedCornerShape(12.dp)).tvTarget(card.path, first = index % columns == 0)
                            .clickable {
                                page.index = grid.firstVisibleItemIndex
                                page.offset = grid.firstVisibleItemScrollOffset
                                model.select(card)
                            }) {
                            Box(Modifier.fillMaxWidth().aspectRatio(if (music) 1f else 16f/9f)
                                .clip(RoundedCornerShape(12.dp)).background(Color(0xff25252b))) {
                                if (card.art.isNotBlank()) AsyncImage(card.art, null, Modifier.fillMaxSize(),
                                    contentScale = if (music) ContentScale.Fit else ContentScale.Crop)
                                else Icon(if (music) Icons.Outlined.MusicNote else Icons.Outlined.PlayArrow, null,
                                    Modifier.align(Alignment.Center).size(42.dp), tint = Color.LightGray)
                                if (card.duration.isNotBlank()) Text(card.duration, Modifier.align(Alignment.BottomEnd)
                                    .padding(6.dp).background(Color.Black.copy(.82f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 3.dp), color = Color.White,
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            Text(card.title, Modifier.padding(6.dp), color = Color.White, maxLines = if (music) 1 else 2,
                                fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
                            if (card.author.isNotBlank()) Text(card.author, Modifier.padding(horizontal = 6.dp),
                                color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (page.cards.isNotEmpty() && !model.loading) item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            if (!model.end) TextButton({ model.more() }) { Text("Show more") }
                            TextButton({ model.original() }) { Text("Open original page") }
                        }
                    }
                }
            }
        }
        // A mouse click should not cause the keyboard highlight to jump back during a refresh.
        LaunchedEffect(page, active?.path) {
            if (active != null && !model.search && page.selected != null) {
                if (grid.layoutInfo.visibleItemsInfo.none { it.key == active.path }) grid.scrollToItem(target)
                if (grid.layoutInfo.visibleItemsInfo.any { it.key == active.path }) focus.requestFocus()
            }
        }
    }
}
