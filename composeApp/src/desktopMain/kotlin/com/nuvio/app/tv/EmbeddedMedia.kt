/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.shown
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import com.nuvio.app.features.livetv.ui.onMenuKey
import com.nuvio.app.core.ui.PlatformBackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import co.touchlab.kermit.Logger
import coil3.compose.AsyncImage
import com.nuvio.app.LocalTvSurface
import com.nuvio.app.TvChoice
import com.nuvio.app.TvSectionTitle
import com.nuvio.app.core.ui.AppTheme
import com.nuvio.app.core.ui.appTheme
import com.nuvio.app.core.ui.onDesktopSecondaryClick
import com.nuvio.app.core.ui.themePalette
import com.nuvio.app.tvRed
import com.nuvio.app.tvTarget
import com.nuvio.app.features.livetv.ui.browseMouse
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.windows_media_empty_filtered_cards
import org.jetbrains.compose.resources.stringResource

private val mediaHomeLog = Logger.withTag("WindowsMediaHome")
private val nuTubeLiveRed = Color(0xFFE50914)
private val nuTubeChannelColor = Color(0xFFA8A8A8)
private val nuTubeMetaColor = Color(0xFF7D828A)

/** Space between NuTube Home feed rows (matches Android TV NuTube). */
private const val ROW_GAP_DP = 14f
/** Vertical chrome per row outside the 16:9 thumbnail: title 22 + gap 6 + card text 7+19+2+16+7 + row gap 14 + margin 4. */
private const val ROW_CHROME_DP = 22f + 6f + 51f + ROW_GAP_DP + 4f
/** Target rows visible per screen at default Auto sizing. */
private const val ROWS_PER_SCREEN = 2f

internal data class NuTubeBrowseOptions(val columns: Int = 5, val showClock: Boolean = false, val hideShorts: Boolean = false)

internal val nuTubeColumnChoices = listOf(3, 4, 5)

internal fun mediaGridColumns(width: Float, music: Boolean, preferred: Int): Int {
    val baseWidth = if (music) 188f else 260f
    val automatic = (width / baseWidth).toInt().coerceIn(2, 9)
    if (music || preferred !in 3..5) return automatic
    val fitting = ((width + 16f) / (128f + 16f)).toInt().coerceAtLeast(2)
    return preferred.coerceAtMost(fitting)
}

internal fun mediaHomeRowCardWidth(widthDp: Float, heightDp: Float, music: Boolean, preferred: Int): Dp {
    if (music) return ((widthDp - 64f) / 5f).coerceIn(128f, 212f).dp
    if (preferred in 3..5) {
        val cols = mediaGridColumns(widthDp, music = false, preferred = preferred)
        val gapDp = 16f * (cols - 1).coerceAtLeast(0)
        return ((widthDp - gapDp) / cols.toFloat()).coerceIn(150f, 380f).dp
    }
    val cols = mediaGridColumns(widthDp, music = false, preferred = 0).coerceIn(3, 5)
    val gapDp = 16f * (cols - 1).coerceAtLeast(0)
    val rowCardWidth = ((widthDp - gapDp) / cols.toFloat()).coerceIn(150f, 340f)
    val fitCardWidth = (((heightDp / ROWS_PER_SCREEN) - ROW_CHROME_DP) * 16f / 9f).coerceIn(150f, 320f)
    return maxOf(rowCardWidth, fitCardWidth).coerceAtMost(340f).dp
}

@Composable
internal fun EmbeddedMedia(
    section: MediaDesk.Room, minimized: Boolean, bounds: Modifier,
    advanceMusic: Boolean = false, options: NuTubeBrowseOptions = NuTubeBrowseOptions(), localTracks: () -> Unit,
) {
    LaunchedEffect(section) { MediaDesk.attach(section) }
    val catalog = section.catalog
    val settings = remember(section) { if (section.music) null else NuTubeSettings.forProfile(section.profile) }
    val history = remember(section) { if (section.music) null else NuTubeHistory.forProfile(section.profile) }
    val accounts = remember(section.profile) { YouTubeAccounts.forProfile(section.profile) }
    val accountRevision = accounts.revision
    val tvAuth = remember(section.profile) { if (section.music) null else TvYouTubeAuth.forProfile(section.profile) }
    val tvAuthRevision = tvAuth?.revision ?: 0
    val api = remember(accounts, accountRevision) { YouTubeCatalog(accounts.key, accounts::access) }
    val region = NuTubeSettings.forProfile(section.profile).region.ifBlank { java.util.Locale.getDefault().country.ifBlank { "US" } }
    val videoFeed = remember(section) { if (section.music) null else VideoHomeFeed() }
    val vpnRoute by WindowsPlaybackVpn.changes.collectAsState()
    val videoTabs = settings?.visibleTabs(options.hideShorts)
    var showSignInDialog by remember(section) { mutableStateOf(false) }
    var showAccountDialog by remember(section) { mutableStateOf(false) }
    var showSettingsDialog by remember(section) { mutableStateOf(false) }
    LaunchedEffect(catalog, options.hideShorts, videoTabs, history) {
        if (settings != null) catalog.configureVideoTabs(settings, options.hideShorts, history)
    }
    val epoch by section.attached.collectAsState()
    val ticket = catalog.request
    LaunchedEffect(ticket, accountRevision, tvAuthRevision, region, vpnRoute) {
        if (videoFeed == null || !catalog.isTvVideoBrowse) return@LaunchedEffect
        val pagePath = catalog.current.path
        val scopeKey = listOf(pagePath, accountRevision, tvAuthRevision, region, vpnRoute)
        if (!catalog.beginVideoHome(ticket, scopeKey)) return@LaunchedEffect

        val hasAccount = tvAuth?.signedIn == true || accounts.selected.isNotBlank()
        if (!hasAccount && pagePath in setOf("/feed/subscriptions", "/feed/history", "/feed/playlists")) {
            catalog.receiveVideoHome(ticket, VideoHomeFeed.Batch(emptyList(), signIn = true), finished = true)
            return@LaunchedEffect
        }

        val access = tvAuth?.accessToken() ?: accounts.access()
        val pageId = tvAuth?.selectedPageId
        val browseId = MediaLinks.tvBrowseIdFor(pagePath)
        val maxPages = if (catalog.isVideoHome) 20 else 4
        val seen = mutableSetOf<String>()
        var cursor = catalog.current.videoHomeNext
        while (MediaDesk.room.value === section && catalog.request == ticket &&
            accounts.revision == accountRevision && (tvAuth?.revision ?: 0) == tvAuthRevision &&
            WindowsPlaybackVpn.isCurrent(vpnRoute)) {
            val batch = if (access == null && hasAccount) {
                null
            } else {
                when {
                    browseId == "FEshorts" -> videoFeed.loadShorts(region, access, pageId, cursor)
                    browseId != null -> videoFeed.loadBrowse(browseId, region, access, pageId, cursor)
                    catalog.current.videoSearch -> {
                        val q = java.net.URLDecoder.decode(pagePath.substringAfter('='), Charsets.UTF_8)
                        videoFeed.loadSearch(q, region, access, pageId, cursor)
                    }
                    pagePath.startsWith("/channel/") -> videoFeed.loadChannel(pagePath, region, access, pageId, cursor)
                    pagePath.startsWith("/playlist?list=") -> videoFeed.loadPlaylist(pagePath, region, access, pageId, cursor)
                    else -> videoFeed.loadBrowse("default", region, access, pageId, cursor)
                }
            }
            if (MediaDesk.room.value !== section || accounts.revision != accountRevision ||
                (tvAuth?.revision ?: 0) != tvAuthRevision || !WindowsPlaybackVpn.isCurrent(vpnRoute)) break
            val next = batch?.next
            val stuck = next == null || !seen.add(next.token)
            // Home stops at its limit; other pages wait there and go on when you scroll to the end.
            val pause = !stuck && !catalog.isVideoHome && seen.size >= maxPages
            val finished = stuck || catalog.isVideoHome && seen.size >= maxPages
            if (!catalog.receiveVideoHome(ticket, batch, finished, pause)) break
            mediaHomeLog.i { "NuTube TV browse ($pagePath): rows=${batch?.rows?.size ?: 0}, signIn=${batch?.signIn == true}, success=${batch != null}" }
            if (finished || pause) break
            cursor = next
        }
    }
    LaunchedEffect(ticket, epoch, accountRevision, region) {
        if (!section.music) return@LaunchedEffect
        if (epoch == 0L || ticket != catalog.request) return@LaunchedEffect
        // Native playback owns the selected video. The browser is only opened on
        // an explicitly requested provider page.
        if (catalog.playing != null) return@LaunchedEffect
        val append = catalog.append
        val path = catalog.current.path
        if (catalog.isVideoHome) return@LaunchedEffect
        val apiAvailable = accounts.key.isNotBlank() || accounts.selected.isNotBlank()
        val signedIn = accounts.selected.isNotBlank()
        val apiPage = apiAvailable && (catalog.current.videoSearch || path.startsWith("/search?q=") ||
            section.music && path == "/explore" ||
            path.startsWith("/playlist?list=") || signedIn && path in setOf("/feed/playlists", "/feed/subscriptions", "/feed/you", "/playlist?list=LL", "/library", "/library/playlists", "/playlist?list=LM"))
        if (!catalog.web && apiPage) {
            val next = catalog.apiNext.takeIf { append }
            val result = when {
                section.music && path == "/explore" ->
                    api.musicDiscover(region, next)
                catalog.current.videoSearch || path.startsWith("/search?q=") ->
                    api.search(java.net.URLDecoder.decode(path.substringAfter('='), Charsets.UTF_8),
                        region, next)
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
        fun roomIsCurrent() = section.epoch == epoch && MediaDesk.room.value === section && ticket == catalog.request

        repeat(28) {
            delay(if (it < 5) 130 else 300)
            if (catalog.web || !roomIsCurrent()) return@LaunchedEffect
            val page = withContext(Dispatchers.Default) {
                NativePlayerBridge.mediaCards(epoch)?.let(MediaLinks::decode)
            }
            if (page != null) {
                if (catalog.receive(ticket, page, append)) {
                    if (!append && path == "/") {
                        mediaHomeLog.i { "${if (section.music) "Music" else "NuTube"} Home browser result: ${page.cards.size} cards; showing ${catalog.visibleCards.size}" }
                    }
                    return@LaunchedEffect
                }
            }
        }
        catalog.expired(ticket, append)
    }
    LaunchedEffect(ticket, accountRevision, region) {
        val playing = catalog.playing ?: return@LaunchedEffect
        if (accounts.key.isBlank() && accounts.selected.isBlank()) return@LaunchedEffect
        if (!section.music && settings?.autoplay != true) return@LaunchedEffect
        val query = if (section.music) listOf(playing.author, playing.title).filter(String::isNotBlank).joinToString(" ")
            else playing.title
        val result = api.search(query, region, type = "video")
        if (MediaDesk.room.value === section) catalog.acceptRecommendations(ticket, result?.cards.orEmpty())
    }
    val panel = if (minimized) Modifier.size(1.dp) else bounds.background(Color(0xff0c0c0e))
        .clickable(remember(section) { MutableInteractionSource() }, null) {}
    val scope = rememberCoroutineScope()
    val loadMoreVideoHomeRow: (String) -> Unit = { shelfKey ->
        if (videoFeed != null && catalog.isTvVideoBrowse) {
            val activeTicket = catalog.request
            val pending = catalog.beginVideoHomeRow(activeTicket, shelfKey)
            if (pending != null) {
                scope.launch {
                    val hasAccount = tvAuth?.signedIn == true || accounts.selected.isNotBlank()
                    val access = tvAuth?.accessToken() ?: accounts.access()
                    val pageId = tvAuth?.selectedPageId
                    val batch = if (access == null && hasAccount) null
                        else videoFeed.loadRow(region, access, pending.first, pending.second, pageId = pageId)
                    if (MediaDesk.room.value === section && accounts.revision == accountRevision &&
                        (tvAuth?.revision ?: 0) == tvAuthRevision &&
                        WindowsPlaybackVpn.isCurrent(vpnRoute)) {
                        catalog.receiveVideoHomeRow(activeTicket, shelfKey, batch)
                    } else {
                        catalog.current.videoHomeRowLoading.remove(shelfKey)
                    }
                }
            }
        }
    }
    Column(panel) {
        val tile = catalog.playing
        if (!minimized) {
            if (tile != null) {
                NowPlayingHeader(section, tile)
            } else {
                MediaToolbar(
                    section = section,
                    showClock = options.showClock,
                    onAccountClick = if (tvAuth != null) ({
                        if (tvAuth.signedIn) showAccountDialog = true else showSignInDialog = true
                    }) else null,
                    onSettingsClick = if (!section.music) ({ showSettingsDialog = true }) else null,
                    localTracks = localTracks,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Keep the native session alive while Music is playing in the background.
            if (tile != null) {
                NativeOnlinePlayback(section, tile, epoch, advanceMusic, settings, history)
            } else if (!minimized && !catalog.web) {
                val entries = history?.entries?.collectAsState()?.value.orEmpty()
                val progress = remember(entries) { entries.associate { it.tile.videoId to it.percent } }
                MediaGrid(
                    section = section,
                    preferredColumns = options.columns,
                    progress = progress,
                    onLoadMoreHomeRow = loadMoreVideoHomeRow,
                    onSignIn = if (tvAuth != null) ({ showSignInDialog = true }) else null,
                )
            }
        }
    }
    if (showSignInDialog && tvAuth != null) {
        TvSignInDialog(
            auth = tvAuth,
            onSignedIn = { showSignInDialog = false },
            onDismiss = { showSignInDialog = false },
        )
    }
    if (showAccountDialog && tvAuth != null) {
        TvAccountPickerDialog(
            auth = tvAuth,
            onChanged = {},
            onDismiss = { showAccountDialog = false },
        )
    }
    if (showSettingsDialog && !section.music) {
        NuTubeSettingsSheet(
            profile = section.profile,
            hideShorts = options.hideShorts,
            onDismiss = { showSettingsDialog = false },
        )
    }
}

@Composable
internal fun NuTubeSettingsSheet(
    profile: String,
    hideShorts: Boolean,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(true, onDismiss)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.widthIn(min = 520.dp, max = 720.dp).fillMaxHeight(0.86f),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF14161D),
            contentColor = Color.White,
            shadowElevation = 10.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(22.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(tx(Res.string.wct_nutube_settings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, tx(Res.string.wct_close_settings), tint = Color.White)
                    }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NuTubeParityOptions(profile, hideShorts)
                }
            }
        }
    }
}

@Composable
internal fun MediaToolbar(
    section: MediaDesk.Room,
    showClock: Boolean = false,
    onAccountClick: (() -> Unit)? = null,
    onSettingsClick: (() -> Unit)? = null,
    localTracks: () -> Unit,
) {
    val catalog = section.catalog
    val tvAuth = remember(section.profile) { if (section.music) null else TvYouTubeAuth.forProfile(section.profile) }
    val tvRev = tvAuth?.revision ?: 0
    val selectedAccount = remember(tvAuth, tvRev) { tvAuth?.selectedAccount }
    var localSignIn by remember(section) { mutableStateOf(false) }
    var localAccounts by remember(section) { mutableStateOf(false) }
    var localSettings by remember(section) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (catalog.canReturn) IconButton(section::goBack, Modifier.tvTarget("mediaBack", first = true)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, tx(Res.string.wct_back), tint = Color.White)
        }
        if (section.music) {
            TvSectionTitle(tx(Res.string.wct_music))
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(width = 30.dp, height = 22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(nuTubeLiveRed),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                Text(
                    "NuTube",
                    color = Color.White,
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        if (catalog.search) {
            val input = remember { FocusRequester() }
            OutlinedTextField(
                catalog.term,
                { catalog.term = it.take(160) },
                Modifier.weight(1f).focusRequester(input).onPreviewKeyEvent {
                    when {
                        it.type != KeyEventType.KeyDown -> false
                        it.key == Key.Enter || it.key == Key.NumPadEnter -> { catalog.submit(); true }
                        it.key == Key.Escape -> { catalog.search = false; true }
                        else -> false
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                placeholder = { Text(if (section.music) tx(Res.string.wct_songs_artists_and_albums) else tx(Res.string.wct_search_nutube)) },
            )
            LaunchedEffect(input) { input.requestFocus() }
            Button({ catalog.submit() }, enabled = catalog.term.isNotBlank(), shape = RoundedCornerShape(20.dp)) {
                Text(tx(Res.string.wct_search))
            }
            IconButton({ catalog.search = false }) {
                Icon(Icons.Outlined.Close, tx(Res.string.wct_close_search), tint = Color.White)
            }
        } else {
            val scroll = rememberScrollState()
            Row(
                Modifier.weight(1f).browseMouse(null, scroll).horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                catalog.tabs.entries.forEachIndexed { index, (label, path) ->
                    val icon = if (section.music) when (label) {
                        "Home" -> Icons.Outlined.Home
                        "Discover" -> Icons.Outlined.Explore
                        "Library" -> Icons.Outlined.LibraryMusic
                        "Liked" -> Icons.Outlined.FavoriteBorder
                        "Playlists" -> Icons.Outlined.QueueMusic
                        "History" -> Icons.Outlined.History
                        else -> null
                    } else when (label) {
                        "Home" -> Icons.Outlined.Home
                        "Subscriptions" -> Icons.Outlined.Subscriptions
                        "History" -> Icons.Outlined.History
                        "Playlists" -> Icons.Outlined.PlaylistPlay
                        "Live" -> Icons.Outlined.LiveTv
                        "Music" -> Icons.Outlined.MusicNote
                        "Gaming" -> Icons.Outlined.SportsEsports
                        "News" -> Icons.Outlined.Newspaper
                        "Sports" -> Icons.Outlined.SportsSoccer
                        "Shorts" -> Icons.Outlined.Smartphone
                        "Channels" -> Icons.Outlined.GridView
                        "Library" -> Icons.Outlined.VideoLibrary
                        "Watch later" -> Icons.Outlined.WatchLater
                        "Liked" -> Icons.Outlined.ThumbUp
                        else -> null
                    }
                    TvChoice(
                        shown(label),
                        catalog.current.path == path,
                        icon,
                        first = !catalog.canReturn && index == 0,
                    ) { catalog.tab(label) }
                }
                if (section.music) TvChoice(tx(Res.string.wct_my_music), false, Icons.Outlined.LibraryMusic, click = localTracks)
            }
            IconButton(
                { catalog.search = true },
                Modifier.tvTarget("mediaSearch")
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.09f)),
            ) {
                Icon(Icons.Outlined.Search, tx(Res.string.wct_search), tint = Color.White)
            }
            if (!section.music && tvAuth != null) {
                val accountAction = onAccountClick ?: {
                    if (tvAuth.signedIn) localAccounts = true else localSignIn = true
                }
                IconButton(
                    accountAction,
                    Modifier.tvTarget("nuTubeAccount")
                        .clip(CircleShape)
                        .background(
                            if (selectedAccount != null) nuTubeAccentColor().copy(alpha = 0.25f)
                            else Color.White.copy(alpha = 0.09f),
                        ),
                ) {
                    if (selectedAccount != null && selectedAccount.avatarUrl.isNotBlank()) {
                        AsyncImage(
                            model = selectedAccount.avatarUrl,
                            contentDescription = selectedAccount.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(28.dp).clip(CircleShape),
                        )
                    } else {
                        Icon(
                            Icons.Outlined.AccountCircle,
                            selectedAccount?.name ?: tx(Res.string.wct_sign_in),
                            tint = if (selectedAccount != null) nuTubeAccentColor() else Color.White,
                        )
                    }
                }
                IconButton(
                    onSettingsClick ?: { localSettings = true },
                    Modifier.tvTarget("nuTubeSettings")
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.09f)),
                ) {
                    Icon(Icons.Outlined.Settings, tx(Res.string.wct_nutube_settings), tint = Color.White)
                }
            }
        }
        if (showClock && !section.music) {
            Box(Modifier.padding(start = 4.dp)) { Clock() }
        }
    }
    if (localSignIn && tvAuth != null) {
        TvSignInDialog(tvAuth, onSignedIn = { localSignIn = false }, onDismiss = { localSignIn = false })
    }
    if (localAccounts && tvAuth != null) {
        TvAccountPickerDialog(tvAuth, onChanged = {}, onDismiss = { localAccounts = false })
    }
    if (localSettings && !section.music) {
        NuTubeSettingsSheet(section.profile, hideShorts = false, onDismiss = { localSettings = false })
    }
}

@Composable
internal fun MediaGrid(
    section: MediaDesk.Room,
    preferredColumns: Int = 0,
    progress: Map<String?, Int> = emptyMap(),
    onLoadMoreHomeRow: (String) -> Unit = {},
    onSignIn: (() -> Unit)? = null,
) {
    val model = section.catalog
    val page = model.current
    val cards = model.visibleCards
    val showShelves = (page.path == "/" && cards.any { it.shelf.isNotBlank() || it.shelfKey.isNotBlank() }) ||
        (!section.music && !page.videoSearch && page.path in setOf("/live", "/music", "/gaming", "/news", "/sports") &&
            cards.mapNotNull { it.shelf.takeIf(String::isNotBlank) }.distinct().size > 1)
    if (showShelves) {
        MediaHomeShelves(section, page, cards, preferredColumns, progress, onLoadMoreHomeRow)
        return
    }
    key(page) {
        val grid = rememberLazyGridState(page.index.coerceAtMost(cards.lastIndex.coerceAtLeast(0)), page.offset)
        val focus = remember { FocusRequester() }
        val target = cards.indexOfFirst { it.catalogKey == page.selected }.coerceAtLeast(0)
        val active = cards.getOrNull(target)
        val music = section.music
        val isSubPage = page.videoSearch || page.path !in model.tabs.values
        val scope = rememberCoroutineScope()
        // Match TV's paging: fetch the next page as the last visible row approaches.
        // The model marks the request in flight synchronously, so repeated layout
        // changes cannot start duplicate requests.
        LaunchedEffect(grid, page, model, music) {
            if (music) return@LaunchedEffect
            snapshotFlow {
                Triple(grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                    model.visibleCards.size, !model.loading && !model.end && !model.apiProblem && !model.web)
            }.collect { (lastVisible, _, ready) ->
                if (ready) model.moreNear(lastVisible)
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
                if (isSubPage) {
                    Text(
                        shown(page.label),
                        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                        color = Color.White,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (page.videoSearch) {
                    val scroll = rememberScrollState()
                    Row(Modifier.fillMaxWidth().browseMouse(null, scroll).horizontalScroll(scroll).padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        model.searchFilters.forEach { filter ->
                            TvChoice(shown(filter.label), filter == page.searchFilter) {
                                if (filter != page.searchFilter) {
                                    model.setSearchFilter(filter)
                                    scope.launch { grid.scrollToItem(0) }
                                }
                            }
                        }
                    }
                }
                val nuTubeSettings = remember(section.profile) { if (music) null else NuTubeSettings.forProfile(section.profile) }
                val pinnedPlaylists = if (!music && page.path == "/feed/playlists") {
                    nuTubeSettings?.pinnedPlaylists.orEmpty()
                } else emptyList()
                if (pinnedPlaylists.isNotEmpty()) {
                    Text(
                        "Pinned Playlists",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                    )
                    val pinnedScroll = rememberScrollState()
                    Row(
                        Modifier.fillMaxWidth().browseMouse(null, pinnedScroll).horizontalScroll(pinnedScroll).padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        pinnedPlaylists.forEach { pinned ->
                            TvChoice(pinned.title, false, Icons.Outlined.PlaylistPlay) {
                                model.openPath(pinned.title, "/playlist?list=${pinned.id}")
                            }
                        }
                    }
                }
                if (model.loading && cards.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
                else Spacer(Modifier.height(4.dp))
                when {
                    model.loading && cards.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                            CircularProgressIndicator(color = nuTubeAccentColor())
                        }
                    }
                    page.videoHomeSignIn && cards.isEmpty() -> {
                        MediaMessage(
                            title = if (page.path == "/") tx(Res.string.wct_home_is_picked_for_you) else tx(Res.string.wct_sign_in_to_see_your_x, shown(page.label)),
                            detail = tx(Res.string.wct_sign_in_with_your_youtube_account_using),
                            action = if (onSignIn != null) tx(Res.string.wct_sign_in) else tx(Res.string.wct_search),
                            onAction = onSignIn ?: { model.search = true },
                        )
                    }
                    model.apiProblem && cards.isEmpty() -> {
                        MediaMessage(
                            title = tx(Res.string.wct_couldn_t_load_this_page),
                            detail = tx(Res.string.wct_check_your_connection_and_try_again),
                            action = tx(Res.string.wct_try_again),
                            onAction = { model.retryApi() },
                        )
                    }
                    !model.loading && cards.isEmpty() && page.cards.isNotEmpty() -> {
                        MediaMessage(
                            title = tx(Res.string.wct_nothing_matches_your_filters),
                            detail = stringResource(Res.string.windows_media_empty_filtered_cards),
                        )
                    }
                    !model.loading && cards.isEmpty() -> {
                        MediaMessage(
                            title = tx(Res.string.wct_nothing_here_yet),
                            detail = tx(Res.string.wct_try_another_tab_or_search_for_videos),
                            action = tx(Res.string.wct_try_again),
                            onAction = { model.reload() },
                        )
                    }
                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = grid,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            itemsIndexed(cards, key = { _, card -> card.catalogKey }) { index, card ->
                                MediaCard(section, page, card, music, progress,
                                    focus.takeIf { index == target }, index % columns == 0) {
                                    page.index = grid.firstVisibleItemIndex
                                    page.offset = grid.firstVisibleItemScrollOffset
                                    model.select(card)
                                }
                            }
                            if (model.apiProblem) item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center) {
                                    TextButton({ model.retryApi() }) { Text(tx(Res.string.wct_couldn_t_load_more_try_again)) }
                                }
                            }
                            if (music && !model.end && !model.loading) item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                    TextButton({ model.more() }) { Text(tx(Res.string.wct_show_more)) }
                                }
                            }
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
private fun nuTubeAccentColor(): Color =
    if (MaterialTheme.appTheme == AppTheme.WHITE) tvRed else MaterialTheme.themePalette.focusRing

@Composable
private fun MediaMessage(
    title: String,
    detail: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(Modifier.fillMaxSize().padding(horizontal = 32.dp), Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                title,
                color = Color.White,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    color = Color(0xFF9EA3AA),
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    textAlign = TextAlign.Center,
                )
            }
            if (action != null && onAction != null) {
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(action, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private val infoSeparator = Regex("\\s+[.·•|]\\s+|\\s*[•·|]\\s*|\\n")
private val invisibleChars = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u061C\\uFEFF]")

private fun cleanInfoSegments(raw: String): List<String> =
    raw.split(infoSeparator).map { it.replace(invisibleChars, "").trim() }.filter { it.isNotBlank() }

private fun infoKey(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }

private fun looksLikeViewCount(value: String): Boolean =
    value.any { it.isDigit() } && (
        value.contains("view", ignoreCase = true) ||
            value.contains("watch", ignoreCase = true) ||
            Regex("\\b\\d+(\\.\\d+)?\\s*[KMB]\\b", RegexOption.IGNORE_CASE).containsMatchIn(value)
        )

internal fun buildCardInfoLine(author: String, meta: String): AnnotatedString {
    val segments = buildList {
        if (author.isNotBlank()) addAll(cleanInfoSegments(author))
        if (meta.isNotBlank()) addAll(cleanInfoSegments(meta))
    }
    val channel = segments.firstOrNull { !it.startsWith("@") && !looksLikeViewCount(it) }
    val channelKey = channel?.let(::infoKey)
    val details = segments
        .filter { !it.startsWith("@") }
        .filter { channelKey == null || infoKey(it) != channelKey }
        .distinctBy(::infoKey)
        .joinToString("  ·  ")
    return buildAnnotatedString {
        if (!channel.isNullOrBlank()) {
            pushStyle(SpanStyle(color = nuTubeChannelColor))
            append(channel)
            pop()
        }
        if (details.isNotBlank()) {
            if (!channel.isNullOrBlank()) append("   ")
            pushStyle(SpanStyle(color = nuTubeMetaColor))
            append(details)
            pop()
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
    // A playlist's right click says what it will do before doing it.
    var pinMenu by remember(card.catalogKey) { mutableStateOf(false) }
    val hoverSource = remember(card.catalogKey) { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    var focused by remember(card.catalogKey) { mutableStateOf(false) }
    val active = focused || hovered
    val surface = LocalTvSurface.current
    val localFocus = remember(card.catalogKey) { FocusRequester() }
    val cardFocus = focus ?: localFocus
    val accent = nuTubeAccentColor()
    val isPlaylistCard = !music && card.path.startsWith("/playlist?list=")
    val playlistId = if (isPlaylistCard) card.path.substringAfter("/playlist?list=", "") else ""
    val isPinned = isPlaylistCard && playlistId.isNotBlank() && settings.isPinnedPlaylist(playlistId)
    val tvAuth = remember(section.profile) { if (music) null else TvYouTubeAuth.forProfile(section.profile) }
    val tvSignedIn = tvAuth != null && (tvAuth.revision >= 0 && tvAuth.signedIn)
    val canOpenActions = (card.playable || card.path.startsWith("/playlist?list=") &&
        page.path in setOf("/feed/playlists", "/library/playlists")) &&
        (tvSignedIn || YouTubeAccounts.forProfile(section.profile).selected.isNotBlank())
    val thumbShape = RoundedCornerShape(14.dp)
    val thumbScale = if (music || card.isShort) ContentScale.Fit else ContentScale.Crop
    val watched = maxOf(card.percentWatched, progress[card.videoId] ?: 0)
    val showProgress = !card.live && !card.upcoming && card.playable && watched > 0
    val showResume = !music && showProgress && watched in 5..94

    Column(
        Modifier
            .fillMaxWidth()
            .focusRequester(cardFocus)
            .onFocusChanged { focused = it.hasFocus }
            .onMenuKey { if (canOpenActions) actions = true else if (!music && card.playable) download = true }
            .hoverable(hoverSource)
            .onPreviewKeyEvent {
                if (first && surface != null && it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) {
                    surface.previous = cardFocus
                    surface.menu = true
                    true
                } else false
            }
            .onDesktopSecondaryClick {
                if (isPlaylistCard && playlistId.isNotBlank()) pinMenu = true
                else if (canOpenActions) actions = true
                else if (!music && card.playable) download = true
            }
            .clickable { select() },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(if (music) 1f else 16f / 9f)
                .clip(thumbShape)
                .background(Color.Black)
                .border(3.dp, if (active) accent else Color.Transparent, thumbShape),
        ) {
            if (branding.image != null) {
                androidx.compose.foundation.Image(branding.image, null, Modifier.fillMaxSize(), contentScale = thumbScale)
            } else if (card.art.isNotBlank()) {
                AsyncImage(card.art, null, Modifier.fillMaxSize(), contentScale = thumbScale)
            } else {
                Icon(
                    if (music) Icons.Outlined.MusicNote else Icons.Outlined.PlayArrow,
                    null,
                    Modifier.align(Alignment.Center).size(42.dp),
                    tint = Color.LightGray,
                )
            }
            if (active && card.playable && !music) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0xB3000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
            if (showResume) {
                Text(
                    tx(Res.string.wct_resume),
                    color = Color.White,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(5.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            if (active && ((!music && card.playable) || isPlaylistCard || canOpenActions)) {
                Row(
                    Modifier.align(Alignment.TopEnd).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isPlaylistCard && playlistId.isNotBlank()) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC000000))
                                .clickable {
                                    settings.togglePinnedPlaylist(PinnedPlaylist(playlistId, card.title, card.art))
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.PushPin,
                                if (isPinned) tx(Res.string.wct_unpin_playlist) else tx(Res.string.wct_pin_playlist),
                                tint = if (isPinned) accent else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (!music && card.playable) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC000000))
                                .clickable { download = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Download, tx(Res.string.wct_download_video), tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (canOpenActions) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC000000))
                                .clickable { actions = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.MoreVert, tx(Res.string.wct_youtube_video_actions), tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            if (showProgress) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(Color(0x99000000)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(if (watched >= 95) 1f else watched / 100f)
                            .height(4.dp)
                            .background(accent),
                    )
                }
            }
            val badgeText = when {
                card.live -> "LIVE"
                !music && card.isChannel -> "CHANNEL"
                !music && card.path.startsWith("/playlist?list=") -> "PLAYLIST"
                card.duration.isNotBlank() -> card.duration
                else -> ""
            }
            if (badgeText.isNotBlank()) {
                Text(
                    badgeText,
                    color = Color.White,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = if (card.live) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = if (showProgress) 8.dp else 6.dp)
                        .background(if (card.live) nuTubeLiveRed else Color(0xCC000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Column(Modifier.padding(horizontal = 4.dp, vertical = 7.dp)) {
            Text(
                branding.title ?: card.title,
                color = Color.White,
                fontSize = 14.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = if (focused) Modifier.basicMarquee() else Modifier,
            )
            Spacer(Modifier.height(2.dp))
            val infoLine = remember(card.author, card.meta) { buildCardInfoLine(card.author, card.meta) }
            Text(
                infoLine,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                minLines = 1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (actions) {
        val close = { actions = false }
        if (card.playable) YouTubeVideoActions(section.profile, card, model::reload, close)
        else YouTubePlaylistActions(section.profile, card, model::reload, close)
    }
    if (pinMenu) DropdownMenu(true, onDismissRequest = { pinMenu = false }) {
        PlatformBackHandler(true) { pinMenu = false }
        DropdownMenuItem(text = { Text(if (isPinned) tx(Res.string.wct_unpin_playlist) else tx(Res.string.wct_pin_playlist)) }, onClick = {
            pinMenu = false
            settings.togglePinnedPlaylist(PinnedPlaylist(playlistId, card.title, card.art))
        })
        if (canOpenActions) DropdownMenuItem(text = { Text(tx(Res.string.wct_more)) }, onClick = { pinMenu = false; actions = true })
    }
    if (download) NuTubeDownloadDialog(card) { download = false }
}

@Composable
private fun BoxScope.RowScrollCues(state: LazyListState, cardWidth: Dp, music: Boolean) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val thumbHeight = if (music) cardWidth else cardWidth * 9f / 16f
    val topOffset = ((thumbHeight - 32.dp) / 2).coerceAtLeast(4.dp)
    val stepPx = with(density) { (cardWidth + 16.dp).toPx() * 2f }
    if (state.canScrollBackward) {
        RowScrollCue(Alignment.TopStart, topOffset, Icons.AutoMirrored.Filled.KeyboardArrowLeft, tx(Res.string.wct_scroll_row_left)) {
            scope.launch { state.animateScrollBy(-stepPx) }
        }
    }
    if (state.canScrollForward) {
        RowScrollCue(Alignment.TopEnd, topOffset, Icons.AutoMirrored.Filled.KeyboardArrowRight, tx(Res.string.wct_scroll_row_right)) {
            scope.launch { state.animateScrollBy(stepPx) }
        }
    }
}

@Composable
private fun BoxScope.RowScrollCue(
    alignment: Alignment,
    topOffset: Dp,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .align(alignment)
            .padding(top = topOffset, start = 4.dp, end = 4.dp)
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0xB3000000))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
private fun MediaHomeShelves(
    section: MediaDesk.Room,
    page: MediaCatalog.Page,
    cards: List<MediaTile>,
    preferredColumns: Int,
    progress: Map<String?, Int>,
    onLoadMoreHomeRow: (String) -> Unit,
) {
    val model = section.catalog
    val defaultTitle = if (section.music) "Music" else "Videos"
    val shelves = if (section.music) mediaHomeShelves(cards, defaultTitle).entries.toList()
        else cards.groupBy { it.shelfKey.ifBlank { it.shelf.ifBlank { defaultTitle } } }.entries.toList()
    key(page) {
        val list = rememberLazyListState(page.index.coerceAtMost(shelves.lastIndex), page.offset)
        val selectedShelf = shelves.indexOfFirst { row -> row.value.any { it.catalogKey == page.selected } }
        val focus = remember { FocusRequester() }
        DisposableEffect(list) {
            onDispose { page.index = list.firstVisibleItemIndex; page.offset = list.firstVisibleItemScrollOffset }
        }
        LaunchedEffect(list, page) {
            if (section.music) return@LaunchedEffect
            snapshotFlow {
                val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                last to (!model.loading && !model.end && !model.apiProblem && !model.web)
            }.collect { (last, ready) ->
                if (ready && last >= (shelves.lastIndex - 1).coerceAtLeast(0)) model.more()
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
            val width = mediaHomeRowCardWidth(maxWidth.value, maxHeight.value, section.music, preferredColumns)
            Column(Modifier.fillMaxSize()) {
                if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
                else Spacer(Modifier.height(4.dp))
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(ROW_GAP_DP.dp),
                ) {
                    itemsIndexed(shelves, key = { _, row -> row.key }) { _, row ->
                        Column {
                            val title = row.value.first().shelf.ifBlank { defaultTitle }
                            Text(
                                shown(title),
                                color = Color.White,
                                fontSize = 18.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val target = row.value.indexOfFirst { it.catalogKey == page.selected }
                            val rowState = rememberLazyListState(target.coerceAtLeast(0))
                            val canLoadMoreRow = !section.music && row.key in page.videoHomeRowNext
                            // Match Android TV: auto-fill short TV shelves (< 12 items) and fetch more near the row end.
                            LaunchedEffect(row.key, row.value.size, canLoadMoreRow) {
                                if (canLoadMoreRow && row.value.size < 12) onLoadMoreHomeRow(row.key)
                            }
                            LaunchedEffect(rowState, row.key, canLoadMoreRow) {
                                if (!canLoadMoreRow) return@LaunchedEffect
                                snapshotFlow {
                                    val last = rowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                                    last to rowState.layoutInfo.totalItemsCount
                                }.collect { (last, total) ->
                                    if (total > 0 && last >= (total - 6).coerceAtLeast(0)) onLoadMoreHomeRow(row.key)
                                }
                            }
                            Box(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                LazyRow(
                                    state = rowState,
                                    modifier = Modifier.browseMouse(null, rowState, pageWheel = true),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    itemsIndexed(row.value, key = { _, card -> card.catalogKey }) { index, card ->
                                        Box(Modifier.width(width)) {
                                            MediaCard(section, page, card, section.music, progress, focus.takeIf { index == target }, index == 0) {
                                                page.index = list.firstVisibleItemIndex
                                                page.offset = list.firstVisibleItemScrollOffset
                                                model.select(card)
                                            }
                                        }
                                    }
                                }
                                RowScrollCues(rowState, width, section.music)
                            }
                        }
                    }
                    if (model.apiProblem) item {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center) {
                            TextButton({ model.retryApi() }) { Text(tx(Res.string.wct_couldn_t_load_more_try_again)) }
                        }
                    } else if (!model.end && !model.loading) item {
                        // Video pages carry on by themselves once this comes into view.
                        if (!section.music) LaunchedEffect(model.request) { model.more() }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            TextButton(model::more) { Text(tx(Res.string.wct_show_more)) }
                        }
                    }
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
