/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
import androidx.compose.ui.focus.onFocusChanged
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
import kotlinx.coroutines.flow.collect
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.windows_media_empty_filtered_cards
import org.jetbrains.compose.resources.stringResource

internal data class NuTubeBrowseOptions(val columns: Int = 0, val showClock: Boolean = false, val hideShorts: Boolean = false)

internal val nuTubeColumnChoices = listOf(0, 3, 4, 5)

internal fun mediaGridColumns(width: Float, music: Boolean, preferred: Int): Int {
    val baseWidth = if (music) 188f else 260f
    val automatic = (width / baseWidth).toInt().coerceIn(2, 9)
    if (music || preferred !in 3..5) return automatic
    val fitting = ((width + 16f) / (128f + 16f)).toInt().coerceAtLeast(2)
    return preferred.coerceAtMost(fitting)
}

@Composable
internal fun EmbeddedMedia(
    section: MediaDesk.Room, minimized: Boolean, bounds: Modifier,
    advanceMusic: Boolean = false, options: NuTubeBrowseOptions = NuTubeBrowseOptions(), localTracks: () -> Unit,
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
    val settings = remember(section) { if (section.music) null else NuTubeSettings.forProfile(section.profile) }
    val history = remember(section) { if (section.music) null else NuTubeHistory.forProfile(section.profile) }
    val accounts = remember(section.profile) { YouTubeAccounts.forProfile(section.profile) }
    val accountRevision = accounts.revision
    val api = remember(accounts, accountRevision) { YouTubeCatalog(accounts.key, accounts::access) }
    val region = NuTubeSettings.forProfile(section.profile).region
    val videoTabs = settings?.visibleTabs(options.hideShorts)
    LaunchedEffect(catalog, options.hideShorts, videoTabs, history) {
        if (settings != null) catalog.configureVideoTabs(settings, options.hideShorts, history)
    }
    val epoch by section.attached.collectAsState()
    val ticket = catalog.request
    LaunchedEffect(ticket, epoch, accountRevision, region) {
        if (epoch == 0L || ticket != catalog.request) return@LaunchedEffect
        // Native playback owns the selected video. The browser is only opened on
        // an explicitly requested provider page.
        if (catalog.playing != null) return@LaunchedEffect
        val append = catalog.append
        val path = catalog.current.path
        val apiAvailable = accounts.key.isNotBlank() || accounts.selected.isNotBlank()
        val signedIn = accounts.selected.isNotBlank()
        val apiPage = apiAvailable && (catalog.current.videoSearch || path.startsWith("/search?q=") ||
            section.music && path == "/explore" ||
            path.startsWith("/playlist?list=") || signedIn && path in setOf("/feed/playlists", "/feed/subscriptions", "/feed/you", "/playlist?list=LL", "/library", "/library/playlists", "/playlist?list=LM"))
        if (!catalog.web && apiPage) {
            val next = catalog.apiNext.takeIf { append }
            val result = when {
                section.music && path == "/explore" ->
                    api.musicDiscover(region.ifBlank { java.util.Locale.getDefault().country.ifBlank { "US" } }, next)
                catalog.current.videoSearch || path.startsWith("/search?q=") ->
                    api.search(java.net.URLDecoder.decode(path.substringAfter('='), Charsets.UTF_8),
                        region.ifBlank { java.util.Locale.getDefault().country.ifBlank { "US" } }, next)
                path.startsWith("/playlist?list=") && path !in setOf("/playlist?list=LL", "/playlist?list=LM") ->
                    api.playlistItems(path.substringAfter("list="), next)
                path == "/feed/subscriptions" -> api.subscriptions(next)
                path in setOf("/playlist?list=LL", "/playlist?list=LM") -> api.liked(next)
                else -> api.playlists(next)
            }
            catalog.receiveApi(ticket, result, append)
            return@LaunchedEffect
        }
        if (append) section.navigate(112)
        else if (ticket != 0 || catalog.current.path != "/") {
            if (!NativePlayerBridge.mediaOpen(epoch, catalog.playbackPath(0))) {
                catalog.expired(ticket, append)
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
    LaunchedEffect(ticket, accountRevision, region) {
        val playing = catalog.playing ?: return@LaunchedEffect
        if (accounts.key.isBlank() && accounts.selected.isBlank()) return@LaunchedEffect
        if (!section.music && settings?.autoplay != true) return@LaunchedEffect
        val query = if (section.music) listOf(playing.author, playing.title).filter(String::isNotBlank).joinToString(" ")
            else playing.title
        val result = api.search(query, region.ifBlank { java.util.Locale.getDefault().country.ifBlank { "US" } }, type = "video")
        if (MediaDesk.room.value === section) catalog.acceptRecommendations(ticket, result?.cards.orEmpty())
    }
    val panel = if (minimized) Modifier.size(1.dp) else bounds.background(Color(0xff0c0c0e))
        .clickable(remember(section) { MutableInteractionSource() }, null) {}
    Column(panel) {
        val tile = catalog.playing
        if (!minimized) {
            if (tile != null) NowPlayingHeader(section, tile) else MediaToolbar(section, options.showClock, localTracks)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Keep the native session alive while Music is playing in the background.
            if (tile != null) {
                NativeOnlinePlayback(section, tile, epoch, advanceMusic, settings, history)
            } else if (!minimized && !catalog.web) {
                val entries = history?.entries?.collectAsState()?.value.orEmpty()
                val progress = remember(entries) { entries.associate { it.tile.videoId to it.percent } }
                MediaGrid(section, options.columns, progress)
            }
            // Retain the browser peer for explicitly opened provider pages.
            CompositionLocalProvider(LocalDensity provides LocalNuvioPlatformDensity.current) {
                SwingPanel(factory = { host }, modifier = if (catalog.web && tile == null && !minimized) Modifier.fillMaxSize()
                    else Modifier.size(1.dp), background = Color.Black)
            }
        }
    }
}

@Composable
internal fun MediaToolbar(section: MediaDesk.Room, showClock: Boolean = false, localTracks: () -> Unit) {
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
                    val icon = if (!section.music) null else when (label) {
                        "Home" -> Icons.Outlined.Home
                        "Discover" -> Icons.Outlined.Explore
                        "Library" -> Icons.Outlined.LibraryMusic
                        "Liked" -> Icons.Outlined.FavoriteBorder
                        "Playlists" -> Icons.Outlined.QueueMusic
                        "History" -> Icons.Outlined.History
                        else -> null
                    }
                    TvChoice(label, catalog.current.path == path, icon) { catalog.tab(label) }
                }
                if (section.music) TvChoice("My music", false, Icons.Outlined.LibraryMusic, click = localTracks)
            }
            if (catalog.canReturnToCards) {
                IconButton(catalog::returnToCards, Modifier.tvTarget("mediaView")) {
                    Icon(Icons.Outlined.GridView, "Return to cards", tint = Color.White)
                }
            } else if (!catalog.web) {
                IconButton(catalog::original, Modifier.tvTarget("mediaView")) {
                    Icon(Icons.Outlined.Language, "Open original page", tint = Color.White)
                }
            }
        }
        if (showClock && !section.music) Clock()
    }
}

@Composable
internal fun MediaGrid(section: MediaDesk.Room, preferredColumns: Int = 0, progress: Map<String?, Int> = emptyMap()) {
    val model = section.catalog
    val page = model.current
    val cards = model.visibleCards
    if (!section.music && page.path == "/" && cards.isNotEmpty() && cards.all { it.shelf.isNotBlank() }) {
        NuTubeShelves(section, page, cards, progress)
        return
    }
    key(page) {
        val grid = rememberLazyGridState(page.index.coerceAtMost(cards.lastIndex.coerceAtLeast(0)), page.offset)
        val focus = remember { FocusRequester() }
        val target = cards.indexOfFirst { it.catalogKey == page.selected }.coerceAtLeast(0)
        val active = cards.getOrNull(target)
        val music = section.music
        val scope = rememberCoroutineScope()
        // Match TV's paging: fetch the next page as the last visible row approaches.
        // The model marks the request in flight synchronously, so repeated layout
        // changes cannot start duplicate requests.
        LaunchedEffect(grid, page, model, music) {
            if (music) return@LaunchedEffect
            snapshotFlow {
                Triple(grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                    model.visibleCards.size, !model.loading && !model.end && !model.apiProblem && !model.web)
            }.collect { (lastVisible, count, ready) ->
                if (ready && count > 0 && lastVisible >= (count - 8).coerceAtLeast(0)) model.more()
            }
        }
        DisposableEffect(grid) {
            onDispose {
                page.index = grid.firstVisibleItemIndex
                page.offset = grid.firstVisibleItemScrollOffset
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
            val columns = mediaGridColumns(maxWidth.value, music, preferredColumns)
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(page.label, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (music) "YouTube Music" else "YouTube", color = Color.LightGray)
                }
                if (page.videoSearch) {
                    val scroll = rememberScrollState()
                    Row(Modifier.fillMaxWidth().browseMouse(null, scroll).horizontalScroll(scroll).padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        model.searchFilters.forEach { filter ->
                            TvChoice(filter.label, filter == page.searchFilter) {
                                if (filter != page.searchFilter) {
                                    model.setSearchFilter(filter)
                                    scope.launch { grid.scrollToItem(0) }
                                }
                            }
                        }
                    }
                }
                if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Spacer(Modifier.height(4.dp))
                LazyVerticalGrid(columns = GridCells.Fixed(columns), state = grid, modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    itemsIndexed(cards, key = { _, card -> card.catalogKey }) { index, card ->
                        MediaCard(section, page, card, music, progress,
                            focus.takeIf { index == target }, index % columns == 0) {
                            page.index = grid.firstVisibleItemIndex
                            page.offset = grid.firstVisibleItemScrollOffset
                            model.select(card)
                        }
                    }
                    if (model.apiProblem) item(span = { GridItemSpan(maxLineSpan) }) {
                        TextButton({ model.retryApi() }) { Text("YouTube request failed. Retry") }
                    }
                    if (!model.loading && cards.isEmpty() && page.cards.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(stringResource(Res.string.windows_media_empty_filtered_cards), color = Color.LightGray)
                    }
                    if (page.cards.isNotEmpty() && !model.loading) item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            if (music && !model.end) TextButton({ model.more() }) { Text("Show more") }
                            TextButton({ model.original() }) { Text("Open original page") }
                        }
                    }
                }
            }
        }
        // A mouse click should not cause the keyboard highlight to jump back during a refresh.
        LaunchedEffect(page, active?.path) {
            if (active != null && !model.search && page.selected != null) {
                if (!page.keepViewport && grid.layoutInfo.visibleItemsInfo.none { it.key == active.catalogKey }) grid.scrollToItem(target)
                if (grid.layoutInfo.visibleItemsInfo.any { it.key == active.catalogKey }) focus.requestFocus()
            }
            page.keepViewport = false
        }
    }
}


@Composable
private fun MediaCard(
    section: MediaDesk.Room, page: MediaCatalog.Page, card: MediaTile, music: Boolean,
    progress: Map<String?, Int>, focus: FocusRequester?, first: Boolean, select: () -> Unit,
) {
    val model = section.catalog
    val settings = remember(section.profile) { NuTubeSettings.forProfile(section.profile) }
    val branding = rememberDeArrow(card.videoId.takeUnless { music }, settings.deArrowTitles, settings.deArrowThumbnails)
    var actions by remember(card.catalogKey) { mutableStateOf(false) }
    var download by remember(card.catalogKey) { mutableStateOf(false) }
    val hoverSource = remember(card.catalogKey) { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    var focused by remember(card.catalogKey) { mutableStateOf(false) }
    val highlight = if (focus != null) Modifier.focusRequester(focus) else Modifier
    Column(highlight.clip(RoundedCornerShape(12.dp)).onFocusChanged { focused = it.isFocused }
        .hoverable(hoverSource).tvTarget(card.catalogKey, first = first)
        .clickable {
            select()
        }) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (music) 1f else 16f/9f)
            .clip(RoundedCornerShape(12.dp)).background(Color(0xff25252b))) {
            if (branding.image != null) androidx.compose.foundation.Image(branding.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else if (card.art.isNotBlank()) AsyncImage(card.art, null, Modifier.fillMaxSize(),
                contentScale = if (music) ContentScale.Fit else ContentScale.Crop)
            else Icon(if (music) Icons.Outlined.MusicNote else Icons.Outlined.PlayArrow, null,
                Modifier.align(Alignment.Center).size(42.dp), tint = Color.LightGray)
            if (!music && card.playable) {
                IconButton({ download = true }, Modifier.align(Alignment.BottomStart)
                    .background(Color.Black.copy(alpha = .72f), RoundedCornerShape(8.dp))) {
                    Icon(Icons.Outlined.Download, "Download video", tint = Color.White)
                }
            }
            if (card.duration.isNotBlank()) Text(card.duration, Modifier.align(Alignment.BottomEnd)
                .padding(6.dp).background(Color.Black.copy(.82f), RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 3.dp), color = Color.White,
                style = MaterialTheme.typography.labelMedium)
            if ((card.playable || card.path.startsWith("/playlist?list=") &&
                page.path in setOf("/feed/playlists", "/library/playlists")) &&
                YouTubeAccounts.forProfile(section.profile).selected.isNotBlank()) {
                IconButton({ actions = true }, Modifier.align(Alignment.TopEnd)
                    .background(Color.Black.copy(alpha = .72f), RoundedCornerShape(8.dp))) {
                    Icon(Icons.Outlined.MoreVert, "YouTube video actions", tint = Color.White)
                }
            }
            val percent = progress[card.videoId] ?: 0
            if (!card.live && !card.upcoming && percent > 0) {
                LinearProgressIndicator({ percent / 100f },
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth())
            }
        }
        Text(branding.title ?: card.title, Modifier.padding(6.dp), color = Color.White, maxLines = if (music) 1 else 2,
            fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
        if (card.author.isNotBlank()) Text(card.author, Modifier.padding(horizontal = 6.dp),
            color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall)
    }
    if (actions) {
        val close = { actions = false }
        if (card.playable) YouTubeVideoActions(section.profile, card, model::reload, close)
        else YouTubePlaylistActions(section.profile, card, model::reload, close)
    }
    if (download) NuTubeDownloadDialog(card) { download = false }
}

@Composable
private fun NuTubeShelves(
    section: MediaDesk.Room, page: MediaCatalog.Page, cards: List<MediaTile>, progress: Map<String?, Int>,
) {
    val model = section.catalog
    val shelves = cards.groupBy { it.shelf }.entries.toList()
    key(page) {
        val list = rememberLazyListState(page.index.coerceAtMost(shelves.lastIndex), page.offset)
        val selectedShelf = shelves.indexOfFirst { row -> row.value.any { it.path == page.selected } }
        val focus = remember { FocusRequester() }
        DisposableEffect(list) {
            onDispose { page.index = list.firstVisibleItemIndex; page.offset = list.firstVisibleItemScrollOffset }
        }
        LaunchedEffect(list, page) {
            snapshotFlow {
                val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                last to (!model.loading && !model.end && !model.apiProblem && !model.web)
            }.collect { (last, ready) ->
                if (ready && last >= (shelves.lastIndex - 1).coerceAtLeast(0)) model.more()
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
            val width = ((maxWidth - 48.dp) / 4).coerceIn(150.dp, 300.dp)
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(page.label, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold)
                    Text("YouTube", color = Color.LightGray)
                }
                if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
                LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    itemsIndexed(shelves, key = { _, row -> row.key }) { _, row ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(row.key, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            val target = row.value.indexOfFirst { it.path == page.selected }
                            val rowState = rememberLazyListState(target.coerceAtLeast(0))
                            LazyRow(state = rowState, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                itemsIndexed(row.value, key = { _, card -> card.path }) { index, card ->
                                    Box(Modifier.width(width)) {
                                        MediaCard(section, page, card, false, progress, focus.takeIf { index == target }, index == 0) {
                                            page.index = list.firstVisibleItemIndex
                                            page.offset = list.firstVisibleItemScrollOffset
                                            model.select(card)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (model.apiProblem) item { TextButton({ model.retryApi() }) { Text("YouTube request failed. Retry") } }
                    item { TextButton({ model.original() }) { Text("Open original page") } }
                }
            }
        }
        LaunchedEffect(page, selectedShelf, page.selected) {
            if (selectedShelf >= 0 && !model.search) {
                if (!page.keepViewport && list.layoutInfo.visibleItemsInfo.none { it.index == selectedShelf }) list.scrollToItem(selectedShelf)
                if (list.layoutInfo.visibleItemsInfo.any { it.index == selectedShelf }) runCatching { focus.requestFocus() }
            }
            page.keepViewport = false
        }
    }
}
