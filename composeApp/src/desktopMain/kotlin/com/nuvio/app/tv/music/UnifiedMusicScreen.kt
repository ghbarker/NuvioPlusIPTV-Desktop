/*
 * Nuvio One by zoga2o3-ops, samde and contributors.
 * Adapted for Nuvio + IPTV Desktop. See MEDIA_CREDITS.md.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import com.nuvio.app.core.i18n.shownMix
import com.nuvio.app.core.i18n.shown
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.app.features.livetv.ui.ChipRow
import com.nuvio.app.features.livetv.ui.DragRow
import com.nuvio.app.core.ui.NuvioToastController
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.nuvio.app.LocalTvSurface
import com.nuvio.app.TvChoice
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.livetv.ui.browseMouse
import com.nuvio.app.tv.Clock
import com.nuvio.app.tv.MediaDesk
import com.nuvio.app.tv.MusicDestination
import com.nuvio.app.tv.MusicPartyPage
import com.nuvio.app.tv.MusicPreferences
import com.nuvio.app.tv.TvAccountPickerDialog
import com.nuvio.app.tv.TvSignInDialog
import com.nuvio.app.tv.musicDiscover
import com.nuvio.app.tvTarget
import java.io.File
import kotlinx.coroutines.launch

@Composable
internal fun UnifiedMusicScreen(
    controller: UnifiedMusicController,
    onOpenNowPlaying: () -> Unit,
    openSettingsInitially: Boolean = false,
    onSettingsInitiallyConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val tab by controller.tab.collectAsState()
    val homeState by controller.home.collectAsState()
    val exploreState by controller.explore.collectAsState()
    val searchState by controller.search.collectAsState()
    val accountLibraryState by controller.accountLibrary.collectAsState()
    val detailState by controller.detail.collectAsState()
    val downloadState by controller.onlineDownloads.state.collectAsState()
    LaunchedEffect(downloadState.waitingForUnmetered) {
        if (downloadState.waitingForUnmetered) {
            NuvioToastController.show(tx(Res.string.wct_music_downloads_will_start_when_the_conn))
        }
    }
    val likedOnline by controller.likedOnlineSongs.collectAsState()

    val current by MediaDesk.current.collectAsState()
    val queue by MediaDesk.queue.collectAsState()
    val paused by MediaDesk.paused.collectAsState()
    val activeEntry = current?.takeIf { queue?.profile == controller.settings.id }

    val library = controller.host.library
    val party = if (library != null) library.party.collectAsState().value else null
    val localShelf = if (library != null) library.shelf.collectAsState().value else null

    val authRevision = controller.auth.revision
    val account = remember(controller.auth, authRevision) { controller.auth.selectedAccount }
    val shell = LocalTvSurface.current

    var showPartyDialog by remember(controller) { mutableStateOf(false) }
    var showAccountDialog by remember(controller) { mutableStateOf(false) }
    var showSignInDialog by remember(controller) { mutableStateOf(false) }
    var showSettingsDialog by remember(controller) { mutableStateOf(false) }
    var settingsTabIntegrations by remember(controller) { mutableStateOf(false) }

    LaunchedEffect(controller) {
        if (homeState.shelves.isEmpty() && !homeState.loading) {
            controller.loadHome()
        }
    }

    LaunchedEffect(openSettingsInitially) {
        if (openSettingsInitially) {
            settingsTabIntegrations = true
            showSettingsDialog = true
            onSettingsInitiallyConsumed()
        }
    }

    PlatformBackHandler(enabled = detailState.page != null || detailState.loading || detailState.error != null) {
        controller.closeDetail()
    }
    PlatformBackHandler(enabled = tab == UnifiedMusicTab.Explore && exploreState.selectedMood != null && detailState.page == null) {
        controller.closeMood()
    }

    UnifiedMusicContent(
        selectedTab = tab,
        onSelectTab = controller::selectTab,
        onOpenSideRail = { shell?.menu = true },
        activeTitle = activeEntry?.title,
        activeArtist = activeEntry?.artist,
        activeArtworkUrl = activeEntry?.thumbnailUrl,
        activeLocalFile = activeEntry?.file,
        isPlaying = activeEntry != null && !paused,
        onOpenNowPlaying = onOpenNowPlaying,
        partyRunning = party != null,
        onOpenParty = { showPartyDialog = true },
        accountName = account?.name,
        accountAvatar = account?.avatarUrl?.takeIf { it.isNotBlank() },
        onOpenAccount = {
            if (account != null) showAccountDialog = true else showSignInDialog = true
        },
        onOpenSettings = {
            settingsTabIntegrations = false
            showSettingsDialog = true
        },
        homeState = homeState,
        exploreState = exploreState,
        searchState = searchState,
        accountLibraryState = accountLibraryState,
        detailState = detailState,
        downloadState = downloadState,
        likedOnlineSongs = likedOnline,
        onShelfItemClick = controller::playShelfItem,
        onHeroDetails = { item ->
            item.browseId?.let { id ->
                controller.openDetail(id, item.title, item.subtitle, item.thumbnailUrl, item.type)
            }
        },
        onPlaySongs = controller::playSongs,
        onPlayMix = { mix -> controller.playSongs(mix.tracks, 0) },
        onLoadMoreHome = controller::loadMoreHome,
        onRetryHome = { controller.loadHome(force = true) },
        onMoodClick = controller::openMood,
        onMoodBack = controller::closeMood,
        onRetryExplore = { controller.loadExplore(force = true) },
        onOpenRelease = { release ->
            controller.openDetail(release.browseId, release.title, release.artist, release.thumbnailUrl, BrowseType.ALBUM)
        },
        onOpenArtist = { artist ->
            controller.openDetail(artist.browseId, artist.name, "Artist", artist.thumbnailUrl, BrowseType.ARTIST)
        },
        onOpenBrowseItem = { item ->
            item.browseId?.let { id ->
                controller.openDetail(id, item.title, item.subtitle, item.thumbnailUrl, item.type)
            }
        },
        onUpdateSearchQuery = controller::updateSearchQuery,
        onSubmitSearch = { q -> controller.submitSearch(q) },
        onSelectSearchFilter = controller::setSearchFilter,
        onLoadMoreSearch = controller::loadMoreSearch,
        onCloseDetail = controller::closeDetail,
        onDownloadSong = { song ->
            val item = downloadState.items[song.videoId]
            when (item?.status) {
                OnlineMusicDownloadStatus.COMPLETE -> Unit
                OnlineMusicDownloadStatus.QUEUED,
                OnlineMusicDownloadStatus.DOWNLOADING,
                OnlineMusicDownloadStatus.PAUSED -> controller.onlineDownloads.cancel(song.videoId)
                OnlineMusicDownloadStatus.FAILED -> controller.onlineDownloads.retry(song.videoId)
                null -> controller.onlineDownloads.download(song)
            }
        },
        onDownloadAll = { songs ->
            songs.forEach { controller.onlineDownloads.download(it) }
        },
        onSignInClick = { showSignInDialog = true },
        onRetryLibrary = { controller.loadAccountLibrary(force = true) },
        localDiscoverContent = {
            val shelf = localShelf
            if (shelf != null) {
                val localGroups = remember(shelf) { musicDiscover(shelf) }
                if (localGroups.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    MusicSectionHeading(tx(Res.string.wct_from_your_pc), tx(Res.string.wct_unplayed_tracks_in_your_local_library))
                    Spacer(Modifier.height(10.dp))
                    DragRow(
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(localGroups.entries.toList(), key = { "local-disc:${it.key}" }) { (name, tracks) ->
                            val first = tracks.firstOrNull()
                            Surface(
                                color = MusicSurfaceCard,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .width(180.dp)
                                    .clickable { controller.selectTab(UnifiedMusicTab.Local) },
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MusicArtworkBox(
                                        url = null,
                                        localFile = first?.path?.let(::File),
                                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                        cornerRadius = 10.dp,
                                    )
                                    Text(
                                        name.substringAfterLast('\n').ifBlank { tx(Res.string.wct_singles) },
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        tx(Res.string.wct_x_tracks, tracks.size),
                                        color = MusicTextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        localSummaryContent = {
            val shelf = localShelf
            if (shelf != null && shelf.tracks.isNotEmpty()) {
                val localLiked = remember(shelf) { shelf.tracks.values.filter { it.liked }.take(12) }
                val localRecent = remember(shelf) {
                    shelf.tracks.values.filter { it.lastPlayed > 0 }.sortedByDescending { it.lastPlayed }.take(12)
                }
                if (localLiked.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    MusicSectionHeading(tx(Res.string.wct_local_liked_songs), tx(Res.string.wct_x_on_this_pc, localLiked.size))
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.padding(horizontal = 24.dp)) {
                        OutlinedButton(onClick = { controller.selectTab(UnifiedMusicTab.Local) }) {
                            Text(tx(Res.string.wct_open_in_local_tab))
                        }
                    }
                }
                if (shelf.playlists.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    MusicSectionHeading(tx(Res.string.wct_local_playlists), tx(Res.string.wct_x_saved, shelf.playlists.size))
                    Spacer(Modifier.height(8.dp))
                    DragRow(
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(shelf.playlists.entries.toList(), key = { "loc-pl:${it.key}" }) { (name, ids) ->
                            val firstTrack = ids.firstOrNull()?.let(shelf.tracks::get)
                            Surface(
                                color = MusicSurfaceCard,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .width(160.dp)
                                    .clickable { controller.selectTab(UnifiedMusicTab.Local) },
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MusicArtworkBox(
                                        url = null,
                                        localFile = firstTrack?.path?.let(::File),
                                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                        cornerRadius = 8.dp,
                                    )
                                    Text(name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(tx(Res.string.wct_x_songs, ids.size), color = MusicTextSecondary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                if (localRecent.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    MusicSectionHeading(tx(Res.string.wct_recently_played_on_this_pc))
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        localRecent.take(5).forEach { track ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MusicSurfaceCard)
                                    .clickable { controller.selectTab(UnifiedMusicTab.Local) }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                MusicArtworkBox(null, track.path?.let(::File), Modifier.size(40.dp), cornerRadius = 8.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(track.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (track.artist.isNotBlank()) {
                                        Text(track.artist, color = MusicTextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        localTabContent = {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tx(Res.string.wct_local_servers), style = MaterialTheme.typography.headlineSmall, color = Color.White, modifier = Modifier.weight(1f))
                    TvChoice(tx(Res.string.wct_add_local_files), false, Icons.Outlined.LibraryMusic) { controller.host.chooseMusic() }
                }
                controller.host.Library(downloadsOnly = false, onNowPlaying = onOpenNowPlaying)
            }
        },
        modifier = modifier,
    )

    if (showSignInDialog) {
        TvSignInDialog(
            auth = controller.auth,
            onSignedIn = { controller.onAccountChanged() },
            onDismiss = { showSignInDialog = false },
        )
    }

    if (showAccountDialog) {
        TvAccountPickerDialog(
            auth = controller.auth,
            onChanged = { controller.onAccountChanged() },
            onDismiss = { showAccountDialog = false },
        )
    }

    if (showPartyDialog && library != null) {
        PlatformBackHandler(true) { showPartyDialog = false }
        Dialog(
            onDismissRequest = { showPartyDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.widthIn(min = 520.dp, max = 680.dp).heightIn(max = 640.dp).padding(16.dp),
                shape = RoundedCornerShape(18.dp),
                color = MusicSurfaceCard,
                contentColor = Color.White,
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(tx(Res.string.wct_music_party_2), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = { showPartyDialog = false }) {
                            Icon(Icons.Outlined.Close, tx(Res.string.wct_close))
                        }
                    }
                    Box(Modifier.weight(1f, fill = false)) {
                        MusicPartyPage(library)
                    }
                }
            }
        }
    }

    if (showSettingsDialog) {
        PlatformBackHandler(true) { showSettingsDialog = false }
        Dialog(
            onDismissRequest = { showSettingsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.widthIn(min = 540.dp, max = 720.dp).heightIn(max = 680.dp).padding(16.dp),
                shape = RoundedCornerShape(18.dp),
                color = MusicSurfaceCard,
                contentColor = Color.White,
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tx(Res.string.wct_music_settings_integrations),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { showSettingsDialog = false }) {
                            Icon(Icons.Outlined.Close, tx(Res.string.wct_close))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvChoice(tx(Res.string.wct_playback_sound), !settingsTabIntegrations) { settingsTabIntegrations = false }
                        TvChoice(tx(Res.string.wct_integrations_downloads), settingsTabIntegrations) { settingsTabIntegrations = true }
                    }
                    HorizontalDivider()
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!settingsTabIntegrations) {
                            MusicPreferences(controller.settings)
                        } else {
                            controller.host.Integrations()
                            library?.let { MusicDestination(it, controller.settings) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Stateless presentation body of [UnifiedMusicScreen] so it can also be rendered deterministically
 * in offscreen Compose layout/screenshot tests without live network dependencies.
 */
@Composable
internal fun UnifiedMusicContent(
    selectedTab: UnifiedMusicTab,
    onSelectTab: (UnifiedMusicTab) -> Unit,
    onOpenSideRail: () -> Unit,
    activeTitle: String?,
    activeArtist: String?,
    activeArtworkUrl: String?,
    activeLocalFile: File?,
    isPlaying: Boolean,
    onOpenNowPlaying: () -> Unit,
    partyRunning: Boolean,
    onOpenParty: () -> Unit,
    accountName: String?,
    accountAvatar: String?,
    onOpenAccount: () -> Unit,
    onOpenSettings: () -> Unit,
    homeState: UnifiedHomeState,
    exploreState: UnifiedExploreState,
    searchState: UnifiedSearchState,
    accountLibraryState: UnifiedAccountLibraryState,
    detailState: UnifiedDetailState,
    downloadState: OnlineMusicDownloadsState,
    likedOnlineSongs: List<Song>,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onHeroDetails: (ShelfItem) -> Unit,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onPlayMix: (MusicCuratedMix) -> Unit,
    onLoadMoreHome: () -> Unit,
    onRetryHome: () -> Unit,
    onMoodClick: (MoodGenre) -> Unit,
    onMoodBack: () -> Unit,
    onRetryExplore: () -> Unit,
    onOpenRelease: (MusicRelease) -> Unit,
    onOpenArtist: (MusicRelatedArtist) -> Unit,
    onOpenBrowseItem: (ShelfItem) -> Unit,
    onUpdateSearchQuery: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onSelectSearchFilter: (SearchFilter) -> Unit,
    onLoadMoreSearch: () -> Unit,
    onCloseDetail: () -> Unit,
    onDownloadSong: (Song) -> Unit,
    onDownloadAll: (List<Song>) -> Unit,
    onSignInClick: () -> Unit,
    onRetryLibrary: () -> Unit,
    localDiscoverContent: @Composable () -> Unit = {},
    localSummaryContent: @Composable () -> Unit = {},
    localTabContent: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(MusicSurfaceCanvas)
            .clickable(remember { MutableInteractionSource() }, null) {},
    ) {
        MusicTopNavigationBar(
            selectedTab = selectedTab,
            onSelectTab = onSelectTab,
            onOpenSideRail = onOpenSideRail,
            activeTitle = activeTitle,
            activeArtist = activeArtist,
            activeArtworkUrl = activeArtworkUrl,
            activeLocalFile = activeLocalFile,
            isPlaying = isPlaying,
            onOpenNowPlaying = onOpenNowPlaying,
            partyRunning = partyRunning,
            onOpenParty = onOpenParty,
            accountName = accountName,
            accountAvatar = accountAvatar,
            onOpenAccount = onOpenAccount,
            onOpenSettings = onOpenSettings,
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                detailState.page != null || detailState.loading || detailState.error != null -> {
                    MusicDetailOverlay(
                        state = detailState,
                        downloadState = downloadState,
                        onBack = onCloseDetail,
                        onPlaySongs = onPlaySongs,
                        onDownloadSong = onDownloadSong,
                        onDownloadAll = onDownloadAll,
                        onShelfItemClick = onShelfItemClick,
                    )
                }
                selectedTab == UnifiedMusicTab.Home -> {
                    UnifiedHomeTab(
                        state = homeState,
                        onShelfItemClick = onShelfItemClick,
                        onHeroDetails = onHeroDetails,
                        onPlaySongs = onPlaySongs,
                        onPlayMix = onPlayMix,
                        onLoadMore = onLoadMoreHome,
                        onRetry = onRetryHome,
                        onOpenLocal = { onSelectTab(UnifiedMusicTab.Local) },
                    )
                }
                selectedTab == UnifiedMusicTab.Discover -> {
                    UnifiedDiscoverTab(
                        curation = homeState.curation,
                        loading = homeState.curationLoading || (homeState.loading && homeState.curation.isEmpty),
                        onPlaySongs = onPlaySongs,
                        onOpenRelease = onOpenRelease,
                        onOpenArtist = onOpenArtist,
                        localDiscoverContent = localDiscoverContent,
                    )
                }
                selectedTab == UnifiedMusicTab.Explore -> {
                    UnifiedExploreTab(
                        state = exploreState,
                        onMoodClick = onMoodClick,
                        onMoodBack = onMoodBack,
                        onShelfItemClick = onShelfItemClick,
                        onRetry = onRetryExplore,
                    )
                }
                selectedTab == UnifiedMusicTab.Library -> {
                    UnifiedLibraryTab(
                        state = accountLibraryState,
                        likedOnlineSongs = likedOnlineSongs,
                        downloadState = downloadState,
                        onSignIn = onSignInClick,
                        onRetry = onRetryLibrary,
                        onPlaySongs = onPlaySongs,
                        onOpenPlaylist = onOpenBrowseItem,
                        onDownloadSong = onDownloadSong,
                        localSummaryContent = localSummaryContent,
                    )
                }
                selectedTab == UnifiedMusicTab.Local -> {
                    localTabContent()
                }
                selectedTab == UnifiedMusicTab.Search -> {
                    UnifiedSearchTab(
                        state = searchState,
                        downloadState = downloadState,
                        onQueryChange = onUpdateSearchQuery,
                        onSubmit = onSubmitSearch,
                        onFilterChange = onSelectSearchFilter,
                        onPlaySongs = onPlaySongs,
                        onOpenBrowse = onOpenBrowseItem,
                        onDownloadSong = onDownloadSong,
                        onLoadMore = onLoadMoreSearch,
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicTopNavigationBar(
    selectedTab: UnifiedMusicTab,
    onSelectTab: (UnifiedMusicTab) -> Unit,
    onOpenSideRail: () -> Unit,
    activeTitle: String?,
    activeArtist: String?,
    activeArtworkUrl: String?,
    activeLocalFile: File?,
    isPlaying: Boolean,
    onOpenNowPlaying: () -> Unit,
    partyRunning: Boolean,
    onOpenParty: () -> Unit,
    accountName: String?,
    accountAvatar: String?,
    onOpenAccount: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val tabs = listOf(
        UnifiedMusicTab.Home to Icons.Outlined.Home,
        UnifiedMusicTab.Discover to Icons.Outlined.Explore,
        UnifiedMusicTab.Explore to Icons.Outlined.GridView,
        UnifiedMusicTab.Library to Icons.Outlined.LibraryMusic,
        UnifiedMusicTab.Local to Icons.Outlined.Folder,
        UnifiedMusicTab.Search to Icons.Outlined.Search,
    )
    val narrow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } < 1100.dp
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tabs.forEachIndexed { index, (tab, icon) ->
            val selected = selectedTab == tab
            var focused by remember { mutableStateOf(false) }
            val leftEdge = if (index == 0) {
                Modifier.onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                        onOpenSideRail()
                        true
                    } else false
                }
            } else Modifier
            Row(
                modifier = leftEdge
                    .height(40.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        when {
                            selected -> accent
                            focused -> MusicSurfaceRaised
                            else -> MusicSurfaceCard
                        },
                    )
                    .border(
                        width = if (focused) 2.dp else 1.dp,
                        color = if (focused) accent else MusicBorderColor,
                        shape = RoundedCornerShape(50),
                    )
                    .tvTarget("Music tab ${tab.label}")
                    .onFocusChanged { focused = it.isFocused }
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = if (selected) 14.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(
                    icon,
                    contentDescription = shown(tab.label),
                    tint = if (selected) onAccent else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp),
                )
                if (!narrow || selected) Text(
                    shown(tab.label),
                    color = if (selected) onAccent else Color.White.copy(alpha = 0.88f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        if (!activeTitle.isNullOrBlank()) {
            NowPlayingTopChip(
                title = activeTitle,
                artist = activeArtist.orEmpty(),
                artworkUrl = activeArtworkUrl,
                localFile = activeLocalFile,
                playing = isPlaying,
                onClick = onOpenNowPlaying,
            )
        }

        TopRoundIconButton(
            icon = Icons.Outlined.Groups,
            label = tx(Res.string.wct_music_party_2),
            selected = partyRunning,
            onClick = onOpenParty,
        )

        MusicAccountTopButton(
            name = accountName,
            avatar = accountAvatar,
            onClick = onOpenAccount,
        )

        TopRoundIconButton(
            icon = Icons.Outlined.Settings,
            label = tx(Res.string.wct_music_settings),
            selected = false,
            onClick = onOpenSettings,
        )

        Spacer(Modifier.width(4.dp))
        Clock()
    }
}

@Composable
private fun NowPlayingTopChip(
    title: String,
    artist: String,
    artworkUrl: String?,
    localFile: File?,
    playing: Boolean,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .height(42.dp)
            .widthIn(max = 260.dp)
            .clip(RoundedCornerShape(50))
            .background(if (focused) MusicSurfaceRaised else MusicSurfaceCard)
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else MusicBorderColor, RoundedCornerShape(50))
            .tvTarget("Now Playing")
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(start = 7.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MusicArtworkBox(
            url = artworkUrl,
            localFile = localFile,
            modifier = Modifier.size(28.dp),
            circular = true,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.Center) {
            Text(title, color = Color.White, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artist.isNotBlank()) {
                Text(artist, color = MusicTextSecondary, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        MusicPlayingIndicator(playing = playing, modifier = Modifier.width(14.dp), color = accent)
    }
}

@Composable
private fun MusicAccountTopButton(
    name: String?,
    avatar: String?,
    onClick: () -> Unit,
) {
    val label = name ?: tx(Res.string.wct_sign_in_to_youtube_music)
    if (avatar.isNullOrBlank()) {
        TopRoundIconButton(Icons.Outlined.AccountCircle, label, selected = name != null, onClick = onClick)
        return
    }
    val accent = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(50))
            .background(if (focused) MusicSurfaceRaised else MusicSurfaceCard)
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else MusicBorderColor, RoundedCornerShape(50))
            .tvTarget(label)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = if (focused) 8.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = avatar,
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(30.dp).clip(CircleShape),
        )
        if (focused) {
            Spacer(Modifier.width(8.dp))
            Text(label, color = Color.White, fontSize = 13.sp, maxLines = 1)
            Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
private fun TopRoundIconButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(
                when {
                    selected -> accent
                    focused -> MusicSurfaceRaised
                    else -> MusicSurfaceCard
                },
            )
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else MusicBorderColor, CircleShape)
            .tvTarget(label)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) onAccent else Color.White.copy(alpha = 0.88f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun UnifiedHomeTab(
    state: UnifiedHomeState,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onHeroDetails: (ShelfItem) -> Unit,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onPlayMix: (MusicCuratedMix) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenLocal: () -> Unit,
) {
    val hasPersonal = !state.curation.isEmpty || state.accountShelves.isNotEmpty()
    when {
        state.loading && state.shelves.isEmpty() && !hasPersonal -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 3.dp)
            }
        }
        state.error != null && state.shelves.isEmpty() && !hasPersonal -> {
            MusicCenteredMessage(
                title = tx(Res.string.wct_couldn_t_load_youtube_music),
                message = state.error,
                primaryLabel = tx(Res.string.wct_try_again),
                onPrimary = onRetry,
                secondaryLabel = tx(Res.string.wct_open_local_music),
                onSecondary = onOpenLocal,
            )
        }
        state.shelves.isEmpty() && !hasPersonal -> {
            MusicCenteredMessage(
                title = tx(Res.string.wct_no_music_shelves_yet),
                message = tx(Res.string.wct_play_a_song_or_open_local_music_to_get_s),
                primaryLabel = tx(Res.string.wct_refresh),
                onPrimary = onRetry,
                secondaryLabel = tx(Res.string.wct_local_music),
                onSecondary = onOpenLocal,
            )
        }
        else -> {
            val listState = rememberLazyListState()
            val nearEnd by remember {
                derivedStateOf {
                    val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    val total = listState.layoutInfo.totalItemsCount
                    total > 0 && last >= total - 3
                }
            }
            LaunchedEffect(nearEnd, state.shelves.size) {
                if (nearEnd && state.continuation != null) onLoadMore()
            }

            val heroShelf = state.shelves.firstOrNull { it.items.isNotEmpty() }
                ?: state.accountShelves.firstOrNull { it.items.isNotEmpty() }
            val heroItem = heroShelf?.items?.firstOrNull()
                ?: state.curation.quickPicks.firstOrNull()?.toShelfItem()

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                if (heroItem != null) {
                    item(key = "home-hero") {
                        MusicHeroBanner(
                            shelfSubtitle = heroShelf?.subtitle.orEmpty(),
                            item = heroItem,
                            onPlay = {
                                if (heroShelf != null && heroShelf.items.firstOrNull() == heroItem) {
                                    onShelfItemClick(heroShelf, 0)
                                } else {
                                    state.curation.quickPicks.takeIf { it.isNotEmpty() }?.let { onPlaySongs(it, 0) }
                                }
                            },
                            onDetails = { onHeroDetails(heroItem) },
                        )
                    }
                }

                val curation = state.curation
                if (curation.quickPicks.isNotEmpty()) {
                    item(key = "curated-quick-picks") {
                        CuratedSongsShelfRow(
                            title = tx(Res.string.wct_quick_picks),
                            subtitle = tx(Res.string.wct_picked_from_your_listening_and_fresh_rad),
                            songs = curation.quickPicks,
                            onPlay = onPlaySongs,
                        )
                    }
                }
                if (curation.dailyMixes.isNotEmpty()) {
                    item(key = "curated-daily-mixes") {
                        CuratedMixesShelfRow(mixes = curation.dailyMixes, onPlay = onPlayMix)
                    }
                }
                if (curation.jumpBackIn.isNotEmpty()) {
                    item(key = "curated-jump-back") {
                        CuratedSongsShelfRow(
                            title = tx(Res.string.wct_jump_back_in),
                            subtitle = tx(Res.string.wct_your_recent_listens),
                            songs = curation.jumpBackIn,
                            onPlay = onPlaySongs,
                        )
                    }
                }
                if (curation.onRepeat.isNotEmpty()) {
                    item(key = "curated-on-repeat") {
                        CuratedSongsShelfRow(
                            title = tx(Res.string.wct_on_repeat_2),
                            subtitle = tx(Res.string.wct_songs_you_can_t_stop_playing),
                            songs = curation.onRepeat,
                            onPlay = onPlaySongs,
                        )
                    }
                }
                curation.because.forEachIndexed { idx, feed ->
                    item(key = "curated-because-$idx") {
                        CuratedSongsShelfRow(
                            title = feed.title,
                            songs = feed.tracks,
                            onPlay = onPlaySongs,
                        )
                    }
                }
                if (curation.forgotten.isNotEmpty()) {
                    item(key = "curated-forgotten") {
                        CuratedSongsShelfRow(
                            title = tx(Res.string.wct_forgotten_favorites),
                            subtitle = tx(Res.string.wct_tracks_you_loved_a_while_back),
                            songs = curation.forgotten,
                            onPlay = onPlaySongs,
                        )
                    }
                }

                if (state.accountShelves.isNotEmpty()) {
                    item(key = "account-shelves-header") {
                        Text(
                            tx(Res.string.wct_from_your_account),
                            color = MusicTextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                    itemsIndexed(state.accountShelves, key = { idx, s -> "acct:${s.title}#$idx" }) { _, shelf ->
                        MusicShelfHorizontalRow(shelf = shelf, onItemClick = { i -> onShelfItemClick(shelf, i) })
                    }
                }

                if (state.shelves.isNotEmpty()) {
                    item(key = "ytm-shelves-header") {
                        Text(
                            tx(Res.string.wct_youtube_music),
                            color = MusicTextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                    itemsIndexed(state.shelves, key = { idx, s -> "ytm:${s.title}#$idx" }) { _, shelf ->
                        MusicShelfHorizontalRow(shelf = shelf, onItemClick = { i -> onShelfItemClick(shelf, i) })
                    }
                }

                if (state.loadingMore) {
                    item(key = "home-loading-more") {
                        Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicHeroBanner(
    shelfSubtitle: String,
    item: ShelfItem,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val colors = remember(item.thumbnailUrl, item.title, accent) {
        musicAuroraColors(item.thumbnailUrl ?: item.title, accent)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clip(RoundedCornerShape(20.dp))
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(20.dp)),
    ) {
        MusicAuroraBackground(
            seed = item.thumbnailUrl ?: item.title,
            modifier = Modifier.matchParentSize(),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(36.dp),
        ) {
            Box(Modifier.width(248.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.size(204.dp), contentAlignment = Alignment.Center) {
                    MusicVinyl(
                        colors = colors,
                        modifier = Modifier
                            .size(180.dp)
                            .offset(x = 54.dp, y = 6.dp),
                        spinning = true,
                    )
                    MusicArtworkBox(
                        url = item.thumbnailUrl,
                        modifier = Modifier.size(204.dp),
                        cornerRadius = 14.dp,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MusicBadge(if (item.type == BrowseType.VIDEO) "VIDEO" else "FEATURED", accent)
                    if (shelfSubtitle.isNotBlank()) {
                        MusicBadge(shelfSubtitle.uppercase(), MusicTextSecondary)
                    }
                }
                Text(
                    text = shownMix(item.title),
                    color = Color.White,
                    fontSize = 36.sp,
                    lineHeight = 40.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = shownMix(item.subtitle),
                        color = MusicTextSecondary,
                        fontSize = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    HeroPillButton(
                        icon = Icons.Outlined.PlayArrow,
                        label = if (item.videoId != null) tx(Res.string.wct_play) else tx(Res.string.wct_open),
                        primary = true,
                        accent = accent,
                        onAccent = onAccent,
                        onClick = onPlay,
                    )
                    if (!item.browseId.isNullOrBlank()) {
                        HeroPillButton(
                            icon = Icons.Outlined.ChevronRight,
                            label = tx(Res.string.wct_details),
                            primary = false,
                            accent = accent,
                            onAccent = onAccent,
                            onClick = onDetails,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicBadge(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(MusicSurfaceRaised.copy(alpha = 0.85f))
            .border(1.dp, MusicBorderColor, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun HeroPillButton(
    icon: ImageVector,
    label: String,
    primary: Boolean,
    accent: Color,
    onAccent: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .clip(shape)
            .background(
                when {
                    focused -> MusicSurfaceRaised
                    primary -> accent
                    else -> Color.White.copy(alpha = 0.08f)
                },
            )
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) accent else Color.White.copy(alpha = 0.18f),
                shape = shape,
            )
            .tvTarget(label)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        val tint = when {
            focused -> Color.White
            primary -> onAccent
            else -> Color.White
        }
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun UnifiedDiscoverTab(
    curation: MusicCuration,
    loading: Boolean,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenRelease: (MusicRelease) -> Unit,
    onOpenArtist: (MusicRelatedArtist) -> Unit,
    localDiscoverContent: @Composable () -> Unit,
) {
    val hasDiscover = curation.discoverWeekly != null ||
        curation.releaseRadar.isNotEmpty() ||
        curation.fansAlsoLike.isNotEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item(key = "discover-header") {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tx(Res.string.wct_discover), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text(tx(Res.string.wct_fresh_releases_weekly_mixes_and_artists), color = MusicTextSecondary, fontSize = 14.sp)
            }
        }
        if (loading && !hasDiscover) {
            item(key = "discover-loading") {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 3.dp)
                }
            }
        } else if (!hasDiscover) {
            item(key = "discover-empty") {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tx(Res.string.wct_learning_your_taste), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        tx(Res.string.wct_play_a_few_songs_from_home_or_search_and),
                        color = MusicTextSecondary,
                        fontSize = 14.sp,
                    )
                }
            }
        } else {
            curation.discoverWeekly?.let { weekly ->
                item(key = "discover-weekly") {
                    CuratedSongsShelfRow(
                        title = tx(Res.string.wct_discover_weekly),
                        subtitle = tx(Res.string.wct_fresh_picks_built_from_your_listening),
                        songs = weekly.tracks,
                        onPlay = onPlaySongs,
                    )
                }
            }
            if (curation.releaseRadar.isNotEmpty()) {
                item(key = "release-radar") {
                    Column(Modifier.fillMaxWidth()) {
                        MusicSectionHeading(tx(Res.string.wct_release_radar), tx(Res.string.wct_new_albums_and_singles_from_your_artists))
                        Spacer(Modifier.height(10.dp))
                        ScrollableMusicRow {
                            itemsIndexed(curation.releaseRadar, key = { idx, r -> "${r.browseId}#$idx" }) { _, release ->
                                MusicShelfCard(
                                    item = ShelfItem(
                                        title = release.title,
                                        subtitle = listOfNotNull(release.artist, release.year?.toString()).joinToString(" · "),
                                        thumbnailUrl = release.thumbnailUrl,
                                        videoId = release.videoId,
                                        browseId = release.browseId,
                                        type = BrowseType.ALBUM,
                                    ),
                                    onClick = { onOpenRelease(release) },
                                )
                            }
                        }
                    }
                }
            }
            if (curation.fansAlsoLike.isNotEmpty()) {
                item(key = "fans-also-like") {
                    Column(Modifier.fillMaxWidth()) {
                        MusicSectionHeading(tx(Res.string.wct_fans_also_like), tx(Res.string.wct_artists_in_your_neighborhood))
                        Spacer(Modifier.height(10.dp))
                        ScrollableMusicRow {
                            items(curation.fansAlsoLike, key = { it.browseId }) { artist ->
                                ArtistCircleCard(
                                    name = artist.name,
                                    thumbnailUrl = artist.thumbnailUrl,
                                    onClick = { onOpenArtist(artist) },
                                )
                            }
                        }
                    }
                }
            }
        }
        item(key = "discover-local") {
            localDiscoverContent()
        }
    }
}

@Composable
private fun UnifiedExploreTab(
    state: UnifiedExploreState,
    onMoodClick: (MoodGenre) -> Unit,
    onMoodBack: () -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onRetry: () -> Unit,
) {
    val selected = state.selectedMood
    if (selected != null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "mood-detail-header") {
                Row(
                    Modifier.padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconButton(onClick = onMoodBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, tx(Res.string.wct_back), tint = Color.White)
                    }
                    Text(selected.title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
            }
            when {
                state.moodLoading -> item(key = "mood-loading") {
                    Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.moodError != null -> item(key = "mood-error") {
                    MusicCenteredMessage(
                        title = tx(Res.string.wct_couldn_t_load_x, selected.title),
                        message = state.moodError,
                        primaryLabel = tx(Res.string.wct_try_again),
                        onPrimary = { onMoodClick(selected) },
                    )
                }
                else -> itemsIndexed(state.moodShelves, key = { i, s -> "ms:${s.title}#$i" }) { _, shelf ->
                    MusicShelfHorizontalRow(shelf = shelf, onItemClick = { idx -> onShelfItemClick(shelf, idx) })
                }
            }
        }
        return
    }

    val hasAnything = state.sections.isNotEmpty() || state.releases.isNotEmpty() || state.charts.isNotEmpty()
    when {
        state.loading && !hasAnything -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        state.error != null && !hasAnything -> MusicCenteredMessage(
            title = tx(Res.string.wct_couldn_t_load_explore),
            message = state.error,
            primaryLabel = tx(Res.string.wct_try_again),
            onPrimary = onRetry,
        )
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "explore-header") {
                Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tx(Res.string.wct_explore), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                    Text(tx(Res.string.wct_moods_moments_genres_new_releases_and_ch), color = MusicTextSecondary, fontSize = 14.sp)
                }
            }
            itemsIndexed(state.sections, key = { i, s -> "sec:${s.title}#$i" }) { _, section ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.sections.size > 1 && section.title.isNotBlank()) {
                        MusicSectionHeading(section.title)
                    }
                    section.items.chunked(3).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { mood ->
                                MoodGenreTile(
                                    mood = mood,
                                    onClick = { onMoodClick(mood) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (state.releases.isNotEmpty()) {
                item(key = "explore-new-releases-hdr") { MusicSectionHeading(tx(Res.string.wct_new_releases)) }
                itemsIndexed(state.releases, key = { i, s -> "rel:${s.title}#$i" }) { _, shelf ->
                    MusicShelfHorizontalRow(shelf = shelf, onItemClick = { idx -> onShelfItemClick(shelf, idx) })
                }
            }
            if (state.charts.isNotEmpty()) {
                item(key = "explore-charts-hdr") { MusicSectionHeading(tx(Res.string.wct_charts)) }
                itemsIndexed(state.charts, key = { i, s -> "cht:${s.title}#$i" }) { _, shelf ->
                    MusicShelfHorizontalRow(shelf = shelf, onItemClick = { idx -> onShelfItemClick(shelf, idx) })
                }
            }
        }
    }
}

@Composable
private fun MoodGenreTile(
    mood: MoodGenre,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    val base = mood.stripeColor?.let { Color(it) } ?: accent
    val light = lerp(base, MusicSurfaceCanvas, 0.44f)
    val dark = lerp(base, MusicSurfaceCanvas, 0.66f)
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .height(92.dp)
            .clip(shape)
            .background(Brush.linearGradient(listOf(light, dark)))
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else Color.White.copy(alpha = 0.12f), shape)
            .tvTarget(mood.title)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Text(
            mood.title,
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart),
        )
        Text(
            "BROWSE",
            color = Color.White.copy(alpha = 0.68f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

@Composable
private fun UnifiedLibraryTab(
    state: UnifiedAccountLibraryState,
    likedOnlineSongs: List<Song>,
    downloadState: OnlineMusicDownloadsState,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenPlaylist: (ShelfItem) -> Unit,
    onDownloadSong: (Song) -> Unit,
    localSummaryContent: @Composable () -> Unit,
) {
    val allLiked = remember(state.liked, likedOnlineSongs) {
        (state.liked + likedOnlineSongs).distinctBy { it.videoId }
    }
    val downloadedOnline = remember(downloadState.items) {
        downloadState.items.values
            .filter { it.status == OnlineMusicDownloadStatus.COMPLETE }
            .map { it.song }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(key = "lib-header") {
            Text(
                tx(Res.string.wct_library),
                color = Color.White,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        if (!state.signedIn) {
            item(key = "lib-signin-card") {
                Surface(
                    color = MusicSurfaceCard,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Outlined.AccountCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
                        Text(tx(Res.string.wct_sign_in_to_youtube_music), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            tx(Res.string.wct_access_your_liked_music_and_playlists_fr),
                            color = MusicTextSecondary,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(onClick = onSignIn) { Text(tx(Res.string.wct_sign_in_with_tv_code)) }
                    }
                }
            }
        } else if (state.loading && state.liked.isEmpty() && state.playlists.isEmpty()) {
            item(key = "lib-loading") {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else if (state.error != null && state.liked.isEmpty() && state.playlists.isEmpty()) {
            item(key = "lib-error") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(state.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = onRetry) { Text(tx(Res.string.wct_retry)) }
                }
            }
        }

        if (allLiked.isNotEmpty()) {
            item(key = "lib-liked") {
                CuratedSongsShelfRow(
                    title = tx(Res.string.wct_liked_music),
                    subtitle = tx(Res.string.wct_x_songs, allLiked.size),
                    songs = allLiked,
                    onPlay = onPlaySongs,
                )
            }
        }
        if (state.playlists.isNotEmpty()) {
            item(key = "lib-playlists") {
                Column(Modifier.fillMaxWidth()) {
                    MusicSectionHeading(tx(Res.string.wct_your_playlists), tx(Res.string.wct_x_playlists, state.playlists.size))
                    Spacer(Modifier.height(10.dp))
                    ScrollableMusicRow {
                        itemsIndexed(state.playlists, key = { i, p -> "pl:${p.browseId ?: p.title}#$i" }) { _, playlist ->
                            MusicShelfCard(item = playlist, onClick = { onOpenPlaylist(playlist) })
                        }
                    }
                }
            }
        }
        if (downloadedOnline.isNotEmpty()) {
            item(key = "lib-offline-online") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MusicSectionHeading(tx(Res.string.wct_downloaded_tracks), tx(Res.string.wct_x_saved_offline, downloadedOnline.size))
                    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        downloadedOnline.forEachIndexed { idx, song ->
                            OnlineTrackRow(
                                song = song,
                                index = idx,
                                downloadItem = downloadState.items[song.videoId],
                                onPlay = { onPlaySongs(downloadedOnline, idx) },
                                onDownload = { onDownloadSong(song) },
                            )
                        }
                    }
                }
            }
        }
        item(key = "lib-local-summary") {
            localSummaryContent()
        }
    }
}

@Composable
private fun UnifiedSearchTab(
    state: UnifiedSearchState,
    downloadState: OnlineMusicDownloadsState,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onFilterChange: (SearchFilter) -> Unit,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenBrowse: (ShelfItem) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onLoadMore: () -> Unit,
) {
    val topTracks = remember(state.rows) { state.rows.filterIsInstance<SearchResult.TopTrack>().map { it.song } }
    val tracks = remember(state.rows) { state.rows.filterIsInstance<SearchResult.Track>().map { it.song } }
    val browses = remember(state.rows) { state.rows.filterIsInstance<SearchResult.Browse>().map { it.item } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "search-bar") {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(tx(Res.string.wct_search_songs_artists_albums_playlists)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange(""); onSubmit("") }) {
                                Icon(Icons.Outlined.Close, tx(Res.string.wct_clear_search))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit(state.query) }),
                )
                Button(onClick = { onSubmit(state.query) }, enabled = state.query.isNotBlank()) {
                    Text(tx(Res.string.wct_search))
                }
            }
        }
        if (state.suggestions.isNotEmpty()) {
            item(key = "search-suggestions") {
                ChipRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.suggestions, key = { it }) { suggestion ->
                        TvChoice(suggestion, false, Icons.Outlined.Search) {
                            onSubmit(suggestion)
                        }
                    }
                }
            }
        }
        item(key = "search-filters") {
            ChipRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SearchFilter.entries) { filter ->
                    TvChoice(shown(filter.label), state.filter == filter) { onFilterChange(filter) }
                }
            }
        }
        if (state.loading) {
            item(key = "search-loading") {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else if (state.error != null) {
            item(key = "search-error") {
                Text(state.error, color = MaterialTheme.colorScheme.error)
            }
        } else if (state.rows.isEmpty() && state.query.isNotBlank()) {
            item(key = "search-empty") {
                Text(tx(Res.string.wct_no_results_for_x, state.query), color = MusicTextSecondary)
            }
        } else {
            topTracks.firstOrNull()?.let { top ->
                item(key = "search-top") {
                    Surface(
                        color = MusicSurfaceCard,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onPlaySongs(listOf(top) + tracks, 0) },
                    ) {
                        Row(
                            Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            MusicArtworkBox(top.thumbnailUrl, modifier = Modifier.size(84.dp), cornerRadius = 12.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                MusicBadge(tx(Res.string.wct_top_result), MaterialTheme.colorScheme.primary)
                                Text(top.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(top.artist, color = MusicTextSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            DownloadProgressRingButton(
                                progress = downloadProgressOf(downloadState.items[top.videoId]),
                                downloaded = downloadState.items[top.videoId]?.status == OnlineMusicDownloadStatus.COMPLETE,
                                failed = downloadState.items[top.videoId]?.status == OnlineMusicDownloadStatus.FAILED,
                                active = isDownloadActive(downloadState.items[top.videoId]),
                                onClick = { onDownloadSong(top) },
                            )
                            Button(onClick = { onPlaySongs(listOf(top) + tracks, 0) }) {
                                Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tx(Res.string.wct_play))
                            }
                        }
                    }
                }
            }

            if (tracks.isNotEmpty()) {
                item(key = "search-tracks-hdr") {
                    Text(
                        if (state.filter == SearchFilter.VIDEOS) tx(Res.string.wct_videos) else tx(Res.string.wct_songs_videos),
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                itemsIndexed(tracks, key = { i, s -> "sr-t:${s.videoId}#$i" }) { idx, song ->
                    OnlineTrackRow(
                        song = song,
                        index = idx,
                        downloadItem = downloadState.items[song.videoId],
                        onPlay = { onPlaySongs(tracks, idx) },
                        onDownload = { onDownloadSong(song) },
                    )
                }
            }

            if (browses.isNotEmpty()) {
                item(key = "search-browses-hdr") {
                    Text(tx(Res.string.wct_albums_artists_playlists), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                item(key = "search-browses-row") {
                    DragRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(browses, key = { i, b -> "sr-b:${b.browseId ?: b.title}#$i" }) { _, item ->
                            if (item.type == BrowseType.ARTIST) {
                                ArtistCircleCard(item.title, item.thumbnailUrl) { onOpenBrowse(item) }
                            } else {
                                MusicShelfCard(item = item, onClick = { onOpenBrowse(item) })
                            }
                        }
                    }
                }
            }

            if (state.continuation != null) {
                item(key = "search-more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        if (state.loadingMore) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        } else {
                            OutlinedButton(onClick = onLoadMore) { Text(tx(Res.string.wct_show_more)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicDetailOverlay(
    state: UnifiedDetailState,
    downloadState: OnlineMusicDownloadsState,
    onBack: () -> Unit,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onDownloadSong: (Song) -> Unit,
    onDownloadAll: (List<Song>) -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
) {
    val page = state.page
    val isArtist = page?.type == BrowseType.ARTIST
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "detail-top") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, tx(Res.string.wct_back), tint = Color.White)
                }
                if (page != null) {
                    MusicArtworkBox(
                        url = page.thumbnailUrl,
                        modifier = Modifier.size(136.dp),
                        cornerRadius = 14.dp,
                        circular = isArtist,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(shownMix(page.title), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (page.subtitle.isNotBlank()) {
                            Text(shownMix(page.subtitle), color = MusicTextSecondary, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (!page.description.isNullOrBlank()) {
                            Text(page.description, color = MusicTextMuted, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        if (page.songs.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { onPlaySongs(page.songs, 0) }) {
                                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tx(Res.string.wct_play_all))
                                }
                                OutlinedButton(onClick = { onPlaySongs(page.songs.shuffled(), 0) }) {
                                    Icon(Icons.Outlined.Shuffle, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tx(Res.string.wct_shuffle))
                                }
                                OutlinedButton(onClick = { onDownloadAll(page.songs) }) {
                                    Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tx(Res.string.wct_download_all))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.loading) {
            item(key = "detail-loading") {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else if (state.error != null) {
            item(key = "detail-error") {
                Text(state.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 24.dp))
            }
        }

        if (page != null && page.songs.isNotEmpty()) {
            item(key = "detail-songs-hdr") {
                MusicSectionHeading(if (isArtist) tx(Res.string.wct_top_songs) else tx(Res.string.wct_tracks), tx(Res.string.wct_x_tracks, page.songs.size))
            }
            itemsIndexed(page.songs, key = { i, s -> "dt:${s.videoId}#$i" }) { idx, song ->
                Box(Modifier.padding(horizontal = 24.dp)) {
                    OnlineTrackRow(
                        song = song,
                        index = idx,
                        downloadItem = downloadState.items[song.videoId],
                        onPlay = { onPlaySongs(page.songs, idx) },
                        onDownload = { onDownloadSong(song) },
                    )
                }
            }
        }

        if (page != null && page.sections.isNotEmpty()) {
            itemsIndexed(page.sections, key = { i, s -> "ds:${s.title}#$i" }) { _, shelf ->
                MusicShelfHorizontalRow(shelf = shelf, onItemClick = { idx -> onShelfItemClick(shelf, idx) })
            }
        }
    }
}

@Composable
private fun OnlineTrackRow(
    song: Song,
    index: Int,
    downloadItem: OnlineMusicDownloadItem?,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) MusicSurfaceRaised else MusicSurfaceCard)
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else MusicBorderColor, RoundedCornerShape(12.dp))
            .tvTarget(song.title)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "${index + 1}",
            color = MusicTextMuted,
            fontSize = 12.sp,
            modifier = Modifier.width(24.dp),
        )
        MusicArtworkBox(song.thumbnailUrl, modifier = Modifier.size(44.dp), cornerRadius = 8.dp)
        Column(Modifier.weight(1f)) {
            Text(song.title, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = MusicTextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        song.durationText?.takeIf { it.isNotBlank() }?.let { duration ->
            Text(duration, color = MusicTextMuted, fontSize = 12.sp)
        }
        DownloadProgressRingButton(
            progress = downloadProgressOf(downloadItem),
            downloaded = downloadItem?.status == OnlineMusicDownloadStatus.COMPLETE,
            failed = downloadItem?.status == OnlineMusicDownloadStatus.FAILED,
            active = isDownloadActive(downloadItem),
            onClick = onDownload,
        )
    }
}

@Composable
private fun CuratedSongsShelfRow(
    title: String,
    subtitle: String? = null,
    songs: List<Song>,
    onPlay: (List<Song>, Int) -> Unit,
) {
    if (songs.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        MusicSectionHeading(title, subtitle)
        Spacer(Modifier.height(10.dp))
        ScrollableMusicRow {
            itemsIndexed(songs, key = { i, s -> "${s.videoId}#$i" }) { idx, song ->
                MusicShelfCard(
                    item = song.toShelfItem(),
                    onClick = { onPlay(songs, idx) },
                )
            }
        }
    }
}

@Composable
private fun CuratedMixesShelfRow(
    mixes: List<MusicCuratedMix>,
    onPlay: (MusicCuratedMix) -> Unit,
) {
    if (mixes.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        MusicSectionHeading(tx(Res.string.wct_daily_mixes), tx(Res.string.wct_tailored_playlists_refreshed_every_day))
        Spacer(Modifier.height(10.dp))
        ScrollableMusicRow {
            items(mixes, key = { it.id }) { mix ->
                val cover = mix.tracks.firstOrNull()
                MusicShelfCard(
                    item = ShelfItem(
                        title = shownMix(mix.name),
                        subtitle = mix.artists.joinToString(" · "),
                        thumbnailUrl = cover?.thumbnailUrl,
                        videoId = cover?.videoId,
                        browseId = mix.id,
                        type = BrowseType.PLAYLIST,
                    ),
                    onClick = { onPlay(mix) },
                )
            }
        }
    }
}

@Composable
private fun MusicShelfHorizontalRow(
    shelf: HomeShelf,
    onItemClick: (Int) -> Unit,
) {
    if (shelf.items.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        MusicSectionHeading(shelf.title, shelf.subtitle.takeIf { it.isNotBlank() })
        Spacer(Modifier.height(10.dp))
        ScrollableMusicRow {
            itemsIndexed(shelf.items, key = { i, item -> "${item.videoId ?: item.browseId ?: item.title}#$i" }) { idx, item ->
                if (item.type == BrowseType.ARTIST) {
                    ArtistCircleCard(item.title, item.thumbnailUrl) { onItemClick(idx) }
                } else {
                    MusicShelfCard(item = item, onClick = { onItemClick(idx) })
                }
            }
        }
    }
}

@Composable
private fun ScrollableMusicRow(
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val rowState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val canBack by remember { derivedStateOf { rowState.canScrollBackward } }
    val canForward by remember { derivedStateOf { rowState.canScrollForward } }
    Box(Modifier.fillMaxWidth()) {
        LazyRow(
            state = rowState,
            modifier = Modifier.fillMaxWidth().browseMouse(null, rowState, pageWheel = true),
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
        if (canBack) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable {
                        scope.launch {
                            rowState.animateScrollToItem((rowState.firstVisibleItemIndex - 3).coerceAtLeast(0))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, tx(Res.string.wct_scroll_left), tint = Color.White)
            }
        }
        if (canForward) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable {
                        scope.launch {
                            val total = rowState.layoutInfo.totalItemsCount
                            if (total > 0) {
                                rowState.animateScrollToItem((rowState.firstVisibleItemIndex + 3).coerceAtMost(total - 1))
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, tx(Res.string.wct_scroll_right), tint = Color.White)
            }
        }
    }
}

@Composable
private fun MusicShelfCard(
    item: ShelfItem,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val isVideo = item.type == BrowseType.VIDEO
    Column(
        Modifier
            .width(if (isVideo) 224.dp else 164.dp)
            .clip(shape)
            .background(if (focused) MusicSurfaceRaised else Color.Transparent)
            .border(2.dp, if (focused) accent else Color.Transparent, shape)
            .tvTarget(item.title)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        MusicArtworkBox(
            url = item.thumbnailUrl,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(if (isVideo) 16f / 9f else 1f),
            cornerRadius = 11.dp,
        )
        Text(
            item.title,
            color = Color.White,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.subtitle.isNotBlank()) {
            Text(
                item.subtitle,
                color = MusicTextSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ArtistCircleCard(
    name: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .width(150.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (focused) MusicSurfaceRaised else Color.Transparent)
            .border(2.dp, if (focused) accent else Color.Transparent, RoundedCornerShape(14.dp))
            .tvTarget(name)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MusicArtworkBox(
            url = thumbnailUrl,
            modifier = Modifier.size(124.dp),
            circular = true,
        )
        Text(
            name,
            color = Color.White,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(tx(Res.string.wct_artist), color = MusicTextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun MusicSectionHeading(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(shownMix(title), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(shownMix(subtitle), color = MusicTextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MusicCenteredMessage(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.MusicNote, null, tint = MusicTextSecondary, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(message, color = MusicTextSecondary, fontSize = 14.sp)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onPrimary) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(primaryLabel)
            }
            if (secondaryLabel != null && onSecondary != null) {
                OutlinedButton(onClick = onSecondary) { Text(secondaryLabel) }
            }
        }
    }
}

private fun Song.toShelfItem(): ShelfItem = ShelfItem(
    title = title,
    subtitle = artist,
    thumbnailUrl = thumbnailUrl,
    videoId = videoId,
    browseId = null,
    type = if (isVideo) BrowseType.VIDEO else BrowseType.SONG,
    artistId = artistId,
    albumId = albumId,
    albumName = albumName,
    durationText = durationText,
)

internal fun downloadProgressOf(item: OnlineMusicDownloadItem?): Float? = when (item?.status) {
    OnlineMusicDownloadStatus.COMPLETE -> 1f
    OnlineMusicDownloadStatus.DOWNLOADING,
    OnlineMusicDownloadStatus.QUEUED,
    OnlineMusicDownloadStatus.PAUSED -> item.progress
    else -> null
}

internal fun isDownloadActive(item: OnlineMusicDownloadItem?): Boolean =
    item?.status in setOf(
        OnlineMusicDownloadStatus.QUEUED,
        OnlineMusicDownloadStatus.DOWNLOADING,
        OnlineMusicDownloadStatus.PAUSED,
    )
