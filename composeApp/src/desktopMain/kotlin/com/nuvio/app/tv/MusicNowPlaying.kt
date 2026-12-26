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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.TvChoice
import com.nuvio.app.tv.music.DownloadProgressRingButton
import com.nuvio.app.tv.music.MusicArtworkBox
import com.nuvio.app.tv.music.MusicAuroraBackground
import com.nuvio.app.tv.music.MusicSurfaceCanvas
import com.nuvio.app.tv.music.MusicSurfaceRaised
import com.nuvio.app.tv.music.MusicTextMuted
import com.nuvio.app.tv.music.MusicTextSecondary
import com.nuvio.app.tv.music.MusicVinyl
import com.nuvio.app.tv.music.OnlineMusicDownloadStatus
import com.nuvio.app.tv.music.Song
import com.nuvio.app.tv.music.UnifiedMusicController
import com.nuvio.app.tv.music.downloadProgressOf
import com.nuvio.app.tv.music.isDownloadActive
import com.nuvio.app.tv.music.musicAuroraColors
import com.nuvio.app.tvTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image as SkiaImage

private enum class MusicNowTab(val title: String) {
    Lyrics("Lyrics"),
    Queue("Up Next"),
    Info("Info"),
    Playback("Playback"),
}

@Composable
internal fun MusicNowPlaying(
    host: WindowsDownloads,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    openLibrary: (() -> Unit)? = null,
    controller: UnifiedMusicController? = null,
    onOpenArtist: ((Song) -> Unit)? = null,
    onOpenAlbum: ((Song) -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    val library = host.library ?: return
    val queue by MediaDesk.queue.collectAsState()
    val current by MediaDesk.current.collectAsState()
    val owned = queue?.takeIf { it.profile == host.settings.id } ?: return
    val item = current?.takeIf { it in owned.entries } ?: return
    val paused by MediaDesk.paused.collectAsState()
    val progress by MediaDesk.progress.collectAsState()
    val repeat by MediaDesk.repeatMode.collectAsState()
    val shelf by library.shelf.collectAsState()
    val transfers by library.pending.collectAsState()
    val server by library.server.collectAsState()
    val dav by library.dav.collectAsState()
    val onlineDownloads = if (controller != null) {
        controller.onlineDownloads.state.collectAsState().value
    } else {
        com.nuvio.app.tv.music.OnlineMusicDownloadsState()
    }
    val likedOnline = if (controller != null) {
        controller.likedOnlineSongs.collectAsState().value
    } else {
        emptyList()
    }

    val onlineSong = item.onlineSong
    val source = item.source?.takeIf { it === server || it === dav }
    val remote = item.remote
    val known = remember(item, shelf.tracks) {
        if (remote != null) shelf.tracks[remote.song.id]
        else if (item.path != null) shelf.tracks.values.firstOrNull { it.source == item.path || it.copy == item.path }
        else null
    }
    val track = known ?: remote?.song ?: remember(item) { item.file?.let(LibraryTrack::local) }
    val title = onlineSong?.title ?: track?.title ?: item.title
    val artist = onlineSong?.artist ?: track?.artist.orEmpty()
    val playing = progress?.takeIf { it.item === item }
    val duration = playing?.duration ?: track?.duration ?: (onlineSong?.durationSeconds ?: 0)
    val artwork = key(item, source) {
        produceState<ImageBitmap?>(null) {
            value = if (onlineSong != null && !onlineSong.thumbnailUrl.isNullOrBlank()) null
            else loadMusicArtwork(item, source as? MusicServer)
        }
    }.value

    // Lazily resolve missing album metadata for YouTube Music songs via YtMusicRepository.trackLinks.
    var resolvedAlbum by remember(onlineSong?.videoId) { mutableStateOf<Pair<String?, String?>?>(null) }
    LaunchedEffect(onlineSong?.videoId, onlineSong?.albumId, onlineSong?.albumName, controller) {
        val currentSong = onlineSong ?: return@LaunchedEffect
        if (!currentSong.albumId.isNullOrBlank() && !currentSong.albumName.isNullOrBlank()) return@LaunchedEffect
        val repo = controller?.repository ?: return@LaunchedEffect
        resolvedAlbum = withContext(Dispatchers.IO) {
            repo.trackLinks(currentSong.videoId).getOrNull()?.let { it.albumId to it.albumName }
        }
    }
    val resolvedAlbumId = onlineSong?.albumId?.takeIf { it.isNotBlank() } ?: resolvedAlbum?.first?.takeIf { it.isNotBlank() }
    val resolvedAlbumName = onlineSong?.albumName?.takeIf { it.isNotBlank() }
        ?: resolvedAlbum?.second?.takeIf { it.isNotBlank() }
        ?: track?.album.orEmpty()

    var tab by remember(host) { mutableStateOf(MusicNowTab.Lyrics) }
    var lyricsExpanded by remember(host) { mutableStateOf(false) }
    var watchingVideo by remember(item) { mutableStateOf(false) }
    var videoStartPositionMs by remember(item) { mutableLongStateOf(0L) }
    var videoResumePosMs by remember(item) { mutableLongStateOf(0L) }
    var playlistTrack by remember(item) { mutableStateOf<LibraryTrack?>(null) }
    var mixLoading by remember(item) { mutableStateOf(false) }

    val mix = remember(item, track, shelf, owned) { track?.let { musicMix(item, it, shelf, owned) }.orEmpty() }
    val mixServer = (source as? MusicServer)?.takeIf { remote?.artistId != null }
    LaunchedEffect(item, mixServer, mixLoading) {
        if (!mixLoading) return@LaunchedEffect
        val similar = remote?.let { mixServer?.similarSongs(it) }.orEmpty()
        if (MediaDesk.current.value === item && MediaDesk.queue.value === owned && (similar.isNotEmpty() || mix.isNotEmpty())) {
            val related = if (similar.isEmpty() || mixServer == null) mix else similar.map { MusicEntry(mixServer, it) }
            host.applyMix(owned, item, related)
            tab = MusicNowTab.Queue
        } else if (MediaDesk.current.value === item && MediaDesk.queue.value === owned) {
            library.problem.value = tx(Res.string.wct_no_related_tracks_were_found_for_this_mi)
        }
        mixLoading = false
    }

    fun exitMusicVideo() {
        val resumeMs = videoResumePosMs
        watchingVideo = false
        if (duration > 0 && resumeMs > 0L) {
            MediaDesk.seek(item, (resumeMs / (duration * 1000f)).coerceIn(0f, 1f))
        }
        if (MediaDesk.current.value === item) {
            MediaDesk.paused.value = false
        }
    }

    val canWatchVideo = onlineSong != null && onlineSong.videoId.matches(Regex("[A-Za-z0-9_-]{11}"))
    val onlineDownloadItem = onlineSong?.videoId?.let(onlineDownloads.items::get)
    val isOnlineLiked = onlineSong != null && (
        likedOnline.any { it.videoId == onlineSong.videoId } ||
            controller?.isOnlineLiked(onlineSong.videoId) == true
        )
    val sourceLabel = when {
        onlineSong != null -> tx(Res.string.wct_youtube_music)
        source is MusicServer -> "NAVIDROME"
        source is MusicWebDav -> "WEBDAV"
        else -> tx(Res.string.wct_this_pc)
    }

    com.nuvio.app.core.ui.PlatformBackHandler(enabled = watchingVideo) { exitMusicVideo() }
    com.nuvio.app.core.ui.PlatformBackHandler(enabled = !watchingVideo && lyricsExpanded) { lyricsExpanded = false }

    if (watchingVideo && onlineSong != null) {
        Box(modifier.fillMaxSize().background(Color.Black)) {
            NativeNuTubePlayer(
                videoId = onlineSong.videoId,
                modifier = Modifier.fillMaxSize(),
                initialPositionMs = videoStartPositionMs,
                title = title,
                musicArtist = artist,
                onProgress = { snapshot ->
                    if (snapshot.positionMs > 0L) videoResumePosMs = snapshot.positionMs
                },
                onEnded = ::exitMusicVideo,
                onUnavailable = ::exitMusicVideo,
                onBack = ::exitMusicVideo,
            )
            com.nuvio.app.features.player.OverVideoHere(Modifier.matchParentSize()) {
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.72f),
                ) {
                    TextButton(onClick = ::exitMusicVideo) {
                        Icon(Icons.Outlined.MusicNote, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tx(Res.string.wct_back_to_audio), color = Color.White)
                    }
                }
            }
        }
        return
    }

    val seed = onlineSong?.thumbnailUrl ?: title
    val accent = MaterialTheme.colorScheme.primary
    val vinylColors = remember(seed, accent) { musicAuroraColors(seed, accent) }

    Box(
        modifier
            .fillMaxSize()
            .background(MusicSurfaceCanvas)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            },
    ) {
        MusicAuroraBackground(seed = seed, modifier = Modifier.matchParentSize())
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MusicSurfaceCanvas.copy(alpha = 0.30f),
                            MusicSurfaceCanvas.copy(alpha = 0.78f),
                            MusicSurfaceCanvas,
                        ),
                    ),
                ),
        )

        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 14.dp)) {
            val wide = maxWidth >= 760.dp && maxHeight >= 440.dp
            val back = remember { FocusRequester() }

            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HeaderCircleButton(
                        icon = Icons.Outlined.KeyboardArrowDown,
                        label = tx(Res.string.wct_close_now_playing),
                        modifier = Modifier.focusRequester(back),
                        onClick = close,
                    )
                    Text(
                        tx(Res.string.wct_now_playing),
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.sp,
                        letterSpacing = 2.2.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.weight(1f))
                    if (onlineSong != null && controller != null) {
                        DownloadProgressRingButton(
                            progress = downloadProgressOf(onlineDownloadItem),
                            downloaded = onlineDownloadItem?.status == OnlineMusicDownloadStatus.COMPLETE,
                            failed = onlineDownloadItem?.status == OnlineMusicDownloadStatus.FAILED,
                            active = isDownloadActive(onlineDownloadItem),
                            onClick = {
                                when (onlineDownloadItem?.status) {
                                    OnlineMusicDownloadStatus.COMPLETE -> Unit
                                    OnlineMusicDownloadStatus.QUEUED,
                                    OnlineMusicDownloadStatus.DOWNLOADING,
                                    OnlineMusicDownloadStatus.PAUSED -> controller.onlineDownloads.cancel(onlineSong.videoId)
                                    OnlineMusicDownloadStatus.FAILED -> controller.onlineDownloads.retry(onlineSong.videoId)
                                    null -> controller.onlineDownloads.download(onlineSong)
                                }
                            },
                        )
                    }
                    if (canWatchVideo) {
                        HeaderCircleButton(
                            icon = Icons.Outlined.Videocam,
                            label = tx(Res.string.wct_watch_music_video),
                            active = false,
                            onClick = {
                                videoStartPositionMs = MediaDesk.currentPositionMs
                                videoResumePosMs = videoStartPositionMs
                                MediaDesk.paused.value = true
                                watchingVideo = true
                            },
                        )
                    }
                    HeaderCircleButton(
                        icon = if (lyricsExpanded) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        label = if (lyricsExpanded) tx(Res.string.wct_exit_canvas_lyrics) else tx(Res.string.wct_canvas_lyrics),
                        active = lyricsExpanded,
                        onClick = {
                            lyricsExpanded = !lyricsExpanded
                            if (lyricsExpanded) tab = MusicNowTab.Lyrics
                        },
                    )
                    if (onOpenSettings != null) {
                        HeaderCircleButton(
                            icon = Icons.Outlined.Settings,
                            label = tx(Res.string.wct_music_settings),
                            onClick = onOpenSettings,
                        )
                    } else if (openLibrary != null) {
                        TextButton(openLibrary, Modifier.tvTarget(tx(Res.string.wct_my_music))) { Text(tx(Res.string.wct_my_music), color = Color.White) }
                    }
                }

                if (lyricsExpanded) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        key(item) {
                            MusicPlayingLyrics(
                                file = item.file,
                                title = title,
                                artist = artist,
                                duration = duration,
                                position = playing?.position ?: 0,
                                expanded = true,
                                autoLookup = onlineSong != null,
                                seek = if (playing != null && duration > 0) ({ MediaDesk.seek(item, it) }) else null,
                            )
                        }
                    }
                } else {
                    val playerColumn: @Composable (Boolean) -> Unit = { isWide ->
                        MusicPlayingTrackEnhanced(
                            item = item,
                            sourceLabel = sourceLabel,
                            title = title,
                            artist = artist,
                            album = resolvedAlbumName,
                            artwork = artwork,
                            artworkUrl = onlineSong?.thumbnailUrl,
                            vinylColors = vinylColors,
                            wide = isWide,
                            paused = paused,
                            duration = duration,
                            position = playing?.position ?: 0,
                            seekable = playing != null,
                            canGoBack = owned.skipTarget(item, -1, repeat) != null,
                            canGoForward = owned.skipTarget(item, 1, repeat) != null,
                            onArtistClick = if (onlineSong != null && onOpenArtist != null && artist.isNotBlank()) {
                                { onOpenArtist(onlineSong) }
                            } else null,
                            onAlbumClick = if (onlineSong != null && onOpenAlbum != null && resolvedAlbumId != null) {
                                { onOpenAlbum(onlineSong.copy(albumId = resolvedAlbumId, albumName = resolvedAlbumName.ifBlank { tx(Res.string.wct_album) })) }
                            } else null,
                            previous = { host.skip(-1, from = item) },
                            next = { host.skip(1, from = item) },
                            pause = { if (MediaDesk.current.value === item) MediaDesk.paused.value = !MediaDesk.paused.value },
                            seek = { MediaDesk.seek(item, it) },
                            actions = {
                                if (onlineSong != null && controller != null) {
                                    TvChoice(
                                        if (isOnlineLiked) tx(Res.string.wct_liked) else tx(Res.string.wct_like),
                                        isOnlineLiked,
                                        if (isOnlineLiked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                                    ) { controller.toggleOnlineLike(onlineSong) }
                                    TvChoice(tx(Res.string.wct_radio), false, Icons.Outlined.Radio) {
                                        controller.startRadio(onlineSong)
                                        tab = MusicNowTab.Queue
                                    }
                                }
                                TvChoice(
                                    tx(Res.string.wct_repeat_x, shown(repeat.label).lowercase()),
                                    repeat != MusicRepeatMode.Off,
                                    if (repeat == MusicRepeatMode.One) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
                                ) { MediaDesk.cycleRepeat(host.settings.id) }
                                TvChoice(tx(Res.string.wct_shuffle), owned.shuffled, Icons.Outlined.Shuffle) {
                                    MediaDesk.toggleShuffle(host.settings.id)
                                }
                                if (canWatchVideo) {
                                    TvChoice(tx(Res.string.wct_music_video), false, Icons.Outlined.Videocam) {
                                        videoStartPositionMs = MediaDesk.currentPositionMs
                                        videoResumePosMs = videoStartPositionMs
                                        MediaDesk.paused.value = true
                                        watchingVideo = true
                                    }
                                }
                                if (onlineSong == null) {
                                    if (mixLoading) Text(tx(Res.string.wct_building_mix), color = Color.White, modifier = Modifier.align(Alignment.CenterVertically))
                                    else if (mix.isNotEmpty() || mixServer != null) {
                                        TvChoice(tx(Res.string.wct_start_mix), false, Icons.Outlined.Radio) { mixLoading = true }
                                    }
                                }
                                if (known != null) {
                                    TvChoice(
                                        if (known.liked) tx(Res.string.wct_liked) else tx(Res.string.wct_like),
                                        known.liked,
                                        if (known.liked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                                    ) { library.like(known.id) }
                                    TvChoice(tx(Res.string.wct_add_to_playlist), false, Icons.AutoMirrored.Outlined.PlaylistAdd) { playlistTrack = known }
                                }
                                if (onlineSong == null) {
                                    val transfer = track?.id?.let(transfers::get)
                                    when {
                                        known?.copy != null -> Text(tx(Res.string.wct_downloaded), color = accent, modifier = Modifier.align(Alignment.CenterVertically))
                                        transfer != null -> TransferControl(transfer, library)
                                        source != null && remote != null -> TvChoice(tx(Res.string.wct_download), false, Icons.Outlined.Download) {
                                            library.save(source, listOf(remote))
                                        }
                                        known?.source != null -> TvChoice(tx(Res.string.wct_save_offline), false, Icons.Outlined.Download) {
                                            library.save(listOf(known))
                                        }
                                    }
                                }
                            },
                        )
                    }

                    val sidePanel: @Composable ColumnScope.() -> Unit = {
                        LibraryMessage(library)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MusicNowTab.entries.forEach { page ->
                                TvChoice(shown(page.title), tab == page) { tab = page }
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            when (tab) {
                                MusicNowTab.Queue -> MusicPlayingQueue(host, owned, item, shelf)
                                MusicNowTab.Lyrics -> key(item) {
                                    MusicPlayingLyrics(
                                        file = item.file,
                                        title = title,
                                        artist = artist,
                                        duration = duration,
                                        position = playing?.position ?: 0,
                                        expanded = false,
                                        autoLookup = onlineSong != null,
                                        seek = if (playing != null && duration > 0) ({ MediaDesk.seek(item, it) }) else null,
                                    )
                                }
                                MusicNowTab.Info -> MusicPlayingInfo(item, title, artist, resolvedAlbumName, duration, known?.liked ?: isOnlineLiked)
                                MusicNowTab.Playback -> MusicOptions(host.settings)
                            }
                        }
                    }

                    if (wide) {
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                            Column(
                                Modifier.weight(1.05f).fillMaxHeight().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                            ) { playerColumn(true) }
                            Column(
                                Modifier.weight(0.95f).fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                content = sidePanel,
                            )
                        }
                    } else {
                        playerColumn(false)
                        Column(
                            Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = sidePanel,
                        )
                    }
                }
            }
            LaunchedEffect(back) { runCatching { back.requestFocus() } }
        }
    }

    playlistTrack?.let { selected ->
        MusicPlaylistPicker(selected, shelf, dismiss = { playlistTrack = null }) { target ->
            library.addToPlaylist(target, selected.id)
            playlistTrack = null
        }
    }
}

/**
 * Stateless visual renderer for the upgraded Now Playing surface (aurora backdrop, spinning vinyl,
 * clickable Artist & Album, download ring, Music Video toggle, and Lyrics/Up Next/Info tabs).
 * Used directly by offscreen UI/screenshot tests.
 */
@Composable
internal fun MusicNowPlayingPreviewSurface(
    title: String,
    artist: String,
    album: String,
    sourceLabel: String = "YOUTUBE MUSIC",
    artworkUrl: String? = null,
    playing: Boolean = true,
    positionSec: Int = 64,
    durationSec: Int = 214,
    downloadProgress: Float? = 0.65f,
    lyricsLines: List<String> = listOf(
        "Drifting through the midnight static",
        "Neon rivers on the glass",
        "Every groove keeps spinning faster",
        "Holding onto moments as they pass",
    ),
    activeLyricIndex: Int = 1,
    lyricsExpanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val vinylColors = remember(artworkUrl, title, accent) { musicAuroraColors(artworkUrl ?: title, accent) }
    Box(modifier.fillMaxSize().background(MusicSurfaceCanvas)) {
        MusicAuroraBackground(seed = artworkUrl ?: title, modifier = Modifier.matchParentSize())
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MusicSurfaceCanvas.copy(alpha = 0.30f),
                            MusicSurfaceCanvas.copy(alpha = 0.78f),
                            MusicSurfaceCanvas,
                        ),
                    ),
                ),
        )
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HeaderCircleButton(Icons.Outlined.KeyboardArrowDown, "Close", onClick = {})
                Text("NOW PLAYING", color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp, letterSpacing = 2.2.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                DownloadProgressRingButton(
                    progress = downloadProgress,
                    downloaded = false,
                    failed = false,
                    active = downloadProgress != null,
                    onClick = {},
                )
                HeaderCircleButton(Icons.Outlined.Videocam, "Watch Music Video", onClick = {})
                HeaderCircleButton(if (lyricsExpanded) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen, "Canvas Lyrics", active = lyricsExpanded, onClick = {})
                HeaderCircleButton(Icons.Outlined.Settings, "Music Settings", onClick = {})
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1.05f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.width(280.dp), contentAlignment = Alignment.CenterStart) {
                        Box(Modifier.size(230.dp), contentAlignment = Alignment.Center) {
                            MusicVinyl(vinylColors, Modifier.size(196.dp).offset(x = 56.dp, y = 6.dp), spinning = playing)
                            MusicArtworkBox(artworkUrl, modifier = Modifier.size(230.dp), cornerRadius = 18.dp)
                        }
                    }
                    Text("PLAYING FROM $sourceLabel", color = accent, fontSize = 10.sp, letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold)
                    Text(title, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(artist, color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp)
                        Icon(Icons.Outlined.ChevronRight, null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(18.dp))
                    }
                    if (album.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(album, color = MusicTextSecondary, fontSize = 13.sp)
                            Icon(Icons.Outlined.ChevronRight, null, tint = MusicTextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvChoice("Like", true, Icons.Outlined.Favorite) {}
                        TvChoice("Radio", false, Icons.Outlined.Radio) {}
                        TvChoice("Music Video", false, Icons.Outlined.Videocam) {}
                    }
                    LinearProgressIndicator(
                        progress = { (positionSec.toFloat() / durationSec.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(mediaTime(positionSec), color = MusicTextMuted, fontSize = 11.sp)
                        Text(mediaTime(durationSec), color = MusicTextMuted, fontSize = 11.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IconButton(onClick = {}) { Icon(Icons.Outlined.SkipPrevious, "Previous", tint = Color.White) }
                        FilledIconButton(onClick = {}) { Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, "Play/Pause") }
                        IconButton(onClick = {}) { Icon(Icons.Outlined.SkipNext, "Next", tint = Color.White) }
                    }
                }
                Column(Modifier.weight(0.95f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvChoice("Lyrics", true) {}
                        TvChoice("Up Next", false) {}
                        TvChoice("Info", false) {}
                        TvChoice("Playback", false) {}
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        lyricsLines.forEachIndexed { idx, line ->
                            val isActive = idx == activeLyricIndex
                            Text(
                                line,
                                color = if (isActive) accent else Color.White.copy(alpha = 0.42f),
                                fontSize = if (isActive) 22.sp else 16.sp,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MusicNowPlayingLayout(
    close: () -> Unit,
    modifier: Modifier = Modifier,
    lyricsExpanded: Boolean = false,
    openLibrary: (() -> Unit)? = null,
    player: @Composable (Boolean) -> Unit,
    panel: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope {
        while (true) awaitPointerEvent()
    } }, color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 8.dp)) {
            val wide = maxWidth >= 760.dp && maxHeight >= 440.dp
            val back = remember { FocusRequester() }
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NowIcon(Icons.AutoMirrored.Outlined.ArrowBack, tx(Res.string.wct_back), modifier = Modifier.focusRequester(back), click = close)
                    Text(tx(Res.string.wct_now_playing_2), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (openLibrary != null) TextButton(openLibrary, Modifier.tvTarget(tx(Res.string.wct_my_music))) { Text(tx(Res.string.wct_my_music)) }
                }
                when {
                    lyricsExpanded -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), content = panel)
                    wide -> Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { player(true) }
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp), content = panel)
                    }
                    else -> {
                        player(false)
                        Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), content = panel)
                    }
                }
            }
            LaunchedEffect(back) { back.requestFocus() }
        }
    }
}

@Composable
private fun HeaderCircleButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(
                when {
                    focused -> MusicSurfaceRaised
                    active -> accent
                    else -> Color.White.copy(alpha = 0.09f)
                },
            )
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) accent else Color.White.copy(alpha = 0.14f),
                shape = CircleShape,
            )
            .tvTarget(label)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                focused -> Color.White
                active -> onAccent
                else -> Color.White.copy(alpha = 0.86f)
            },
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun MusicPlayingTrackEnhanced(
    item: MusicEntry,
    sourceLabel: String,
    title: String,
    artist: String,
    album: String,
    artwork: ImageBitmap?,
    artworkUrl: String?,
    vinylColors: Pair<Color, Color>,
    wide: Boolean,
    paused: Boolean,
    duration: Int,
    position: Int,
    seekable: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onArtistClick: (() -> Unit)?,
    onAlbumClick: (() -> Unit)?,
    previous: () -> Unit,
    next: () -> Unit,
    pause: () -> Unit,
    seek: (Float) -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val names: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    tx(Res.string.wct_playing_from_x, sourceLabel),
                    color = accent,
                    fontSize = 10.sp,
                    letterSpacing = 1.8.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = Color.White,
                    fontSize = if (wide) 32.sp else 22.sp,
                    lineHeight = if (wide) 36.sp else 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (artist.isNotBlank()) {
                    ClickableMetaLine(
                        text = artist,
                        clickable = onArtistClick != null,
                        fontSize = 16f,
                        color = Color.White.copy(alpha = 0.84f),
                        onClick = { onArtistClick?.invoke() },
                    )
                }
                if (album.isNotBlank()) {
                    ClickableMetaLine(
                        text = album,
                        clickable = onAlbumClick != null,
                        fontSize = 13f,
                        color = MusicTextSecondary,
                        onClick = { onAlbumClick?.invoke() },
                    )
                }
            }
        }
        if (wide) {
            Box(Modifier.width(292.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.size(234.dp), contentAlignment = Alignment.Center) {
                    MusicVinyl(
                        colors = vinylColors,
                        modifier = Modifier.size(198.dp).offset(x = 58.dp, y = 6.dp),
                        spinning = !paused,
                    )
                    if (!artworkUrl.isNullOrBlank()) {
                        MusicArtworkBox(
                            url = artworkUrl,
                            localFile = item.file,
                            modifier = Modifier.size(234.dp),
                            cornerRadius = 18.dp,
                        )
                    } else {
                        MusicArt(artwork, Modifier.size(234.dp))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            names()
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!artworkUrl.isNullOrBlank()) {
                    MusicArtworkBox(artworkUrl, item.file, Modifier.size(68.dp), cornerRadius = 10.dp)
                } else {
                    MusicArt(artwork, Modifier.size(68.dp))
                }
                Box(Modifier.weight(1f)) { names() }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) { actions() }
        if (seekable && duration > 0) key(item) { MediaSeek(position, duration, seek) }
        else if (duration > 0) Text(mediaTime(duration), color = MusicTextSecondary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NowIcon(Icons.Outlined.SkipPrevious, tx(Res.string.wct_previous_track), enabled = canGoBack, click = previous)
            FilledIconButton(pause, Modifier.size(48.dp).tvTarget(if (paused) tx(Res.string.wct_play) else tx(Res.string.wct_pause))) {
                Icon(if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (paused) tx(Res.string.wct_play) else tx(Res.string.wct_pause))
            }
            NowIcon(Icons.Outlined.SkipNext, tx(Res.string.wct_next_track), enabled = canGoForward, click = next)
        }
    }
}

@Composable
private fun ClickableMetaLine(
    text: String,
    clickable: Boolean,
    fontSize: Float,
    color: Color,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused && clickable) MusicSurfaceRaised else Color.Transparent)
            .then(
                if (clickable) {
                    Modifier
                        .tvTarget(text)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable(onClick = onClick)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                } else Modifier,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (focused && clickable) accent else color,
            fontSize = fontSize.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (clickable) {
            Spacer(Modifier.width(3.dp))
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = if (focused) accent else Color.White.copy(alpha = 0.40f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun MusicArt(artwork: ImageBitmap?, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (artwork == null) Icon(Icons.Outlined.MusicNote, null, Modifier.fillMaxSize(.35f))
            else Image(artwork, tx(Res.string.wct_album_artwork), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun MusicPlayingQueue(host: WindowsDownloads, queue: MusicPlaybackQueue, item: MusicEntry, shelf: MusicShelf) {
    val tracksByPath = remember(shelf.tracks) {
        buildMap {
            shelf.tracks.values.forEach { track ->
                track.source?.let { put(it, track) }
                track.copy?.let { put(it, track) }
            }
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(item) {
        val index = queue.entries.indexOf(item)
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${queue.entries.size} ${if (queue.entries.size == 1) "track" else "tracks"}",
                color = MusicTextSecondary,
                modifier = Modifier.weight(1f),
            )
            if (queue.entries.size > 1) TextButton(host::clearUpcoming, Modifier.tvTarget(tx(Res.string.wct_clear_upcoming))) {
                Text(tx(Res.string.wct_clear_upcoming))
            }
        }
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(queue.entries, key = { _, row -> row }) { index, row ->
                val track = tracksByPath[row.path] ?: row.remote?.song
                val title = row.onlineSong?.title ?: track?.title ?: row.title
                val subtitle = row.onlineSong?.artist ?: track?.artist.orEmpty()
                MusicLine(title, subtitle, row === item, open = { host.playQueued(row) }) {
                    if (row !== item) {
                        if (index > 0) NowIcon(Icons.Outlined.KeyboardArrowUp, tx(Res.string.wct_move_x_up, title)) { host.moveQueueItem(row, -1) }
                        if (index < queue.entries.lastIndex) {
                            NowIcon(Icons.Outlined.KeyboardArrowDown, tx(Res.string.wct_move_x_down, title)) { host.moveQueueItem(row, 1) }
                        }
                        NowIcon(Icons.Outlined.Close, tx(Res.string.wct_remove_x_from_queue, title)) { host.removeQueueItem(row) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicPlayingLyrics(
    file: java.io.File?,
    title: String,
    artist: String,
    duration: Int,
    position: Int,
    expanded: Boolean = false,
    autoLookup: Boolean = false,
    seek: ((Float) -> Unit)?,
) {
    val sidecar by produceState<List<MusicLyric>?>(if (file == null) emptyList() else null, file) {
        value = withContext(Dispatchers.IO) { file?.let(::readLocalMusicLyrics).orEmpty() }
    }
    var search by remember(title, artist) { mutableStateOf(autoLookup) }
    val online by produceState<LyricsLookup?>(null, search, title, artist) {
        if (search && title.isNotBlank() && artist.isNotBlank()) {
            value = lookupMusicLyrics(title, artist, duration)
        }
    }
    val lines = sidecar?.takeIf { it.isNotEmpty() } ?: (online as? LyricsLookup.Found)?.lines
    if (lines == null) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = if (expanded) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                when {
                    online == LyricsLookup.Unavailable -> tx(Res.string.wct_lyrics_lookup_is_unavailable)
                    online == LyricsLookup.Missing -> tx(Res.string.wct_no_matching_lyrics_found)
                    search || sidecar == null -> tx(Res.string.wct_looking_up_lyrics)
                    else -> tx(Res.string.wct_no_lyrics_available_for_this_track)
                },
                color = MusicTextSecondary,
            )
            if (!search && sidecar != null && artist.isNotBlank() && title.isNotBlank()) {
                Text(
                    tx(Res.string.wct_online_lookup_sends_the_title_artist_and),
                    style = MaterialTheme.typography.bodySmall,
                    color = MusicTextMuted,
                )
                TvChoice(tx(Res.string.wct_find_lyrics_online), false, Icons.Outlined.Search) { search = true }
            }
        }
        return
    }
    val list = rememberLazyListState()
    val active = remember(lines, position) { activeMusicLyric(lines, position * 1000L) }
    LaunchedEffect(active, expanded) {
        if (active >= 0) {
            val viewport = list.layoutInfo.viewportSize.height
            val offset = if (expanded && viewport > 0) -(viewport / 2 - 48) else 0
            if (expanded || list.layoutInfo.visibleItemsInfo.none { it.index == active }) {
                runCatching { list.animateScrollToItem(active, scrollOffset = offset) }
            }
        }
    }
    val accent = MaterialTheme.colorScheme.primary
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(vertical = if (expanded) 48.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 16.dp else 6.dp),
        horizontalAlignment = if (expanded) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        itemsIndexed(lines) { index, line ->
            val start = line.startMs
            val isActive = active == index
            val clickable = if (start != null && seek != null) {
                Modifier.clickable { seek((start / (duration * 1000f)).coerceIn(0f, 1f)) }
            } else Modifier
            Text(
                text = line.text,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .then(clickable)
                    .padding(horizontal = if (expanded) 32.dp else 6.dp, vertical = 4.dp),
                fontSize = when {
                    expanded && isActive -> 36.sp
                    expanded -> 22.sp
                    isActive -> 20.sp
                    else -> 15.sp
                },
                lineHeight = when {
                    expanded && isActive -> 44.sp
                    expanded -> 30.sp
                    else -> 24.sp
                },
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                textAlign = if (expanded) TextAlign.Center else TextAlign.Start,
                color = when {
                    isActive -> accent
                    active >= 0 && index < active -> Color.White.copy(alpha = 0.28f)
                    else -> Color.White.copy(alpha = 0.52f)
                },
            )
        }
    }
}

@Composable
private fun MusicPlayingInfo(item: MusicEntry, title: String, artist: String, album: String, duration: Int, liked: Boolean?) {
    val fields = listOf(
        tx(Res.string.wct_title) to title,
        tx(Res.string.wct_artist) to artist,
        tx(Res.string.wct_album) to album,
        tx(Res.string.wct_duration) to if (duration > 0) mediaTime(duration) else "",
        tx(Res.string.wct_source) to when {
            item.onlineSong != null -> "YouTube Music"
            item.source is MusicServer -> "Navidrome"
            item.source is MusicWebDav -> "WebDAV"
            else -> tx(Res.string.wct_this_pc_2)
        },
        tx(Res.string.wct_format) to (
            item.remote?.suffix
                ?: item.file?.extension
                ?: if (item.onlineSong?.isVideo == true) "VIDEO" else if (item.onlineSong != null) "STREAM" else ""
            ).uppercase(),
        tx(Res.string.wct_library) to when (liked) {
            true -> tx(Res.string.wct_liked)
            false -> tx(Res.string.wct_in_library)
            null -> ""
        },
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        fields.filter { it.second.isNotBlank() }.forEach { (label, value) ->
            Column {
                Text(label.uppercase(), fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold, color = MusicTextMuted)
                Text(value, color = Color.White, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun TransferControl(transfer: MusicTransfer, library: MusicLibrary) {
    val id = transfer.track.id
    when (transfer.state) {
        MusicTransferState.Queued -> TvChoice(tx(Res.string.wct_cancel_queued_download), false, Icons.Outlined.Close) { library.cancel(id) }
        MusicTransferState.Saving -> TvChoice(
            tx(Res.string.wct_pause_download_x, transfer.percent?.let { " ($it%)" }.orEmpty()),
            false,
            Icons.Outlined.Pause,
        ) { library.cancel(id, pause = true) }
        MusicTransferState.Paused -> TvChoice(tx(Res.string.wct_resume_download), false, Icons.Outlined.Download) { library.resume(id) }
        MusicTransferState.Failed -> TvChoice(tx(Res.string.wct_retry_download), false, Icons.Outlined.Refresh) { library.resume(id) }
    }
}

@Composable
private fun NowIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, click: () -> Unit) {
    IconButton(click, modifier.tvTarget(label), enabled = enabled) {
        Icon(icon, label, tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f))
    }
}

internal fun decodeMusicArtwork(bytes: ByteArray): ImageBitmap? = runCatching {
    SkiaImage.makeFromEncoded(bytes).use { image ->
        check(image.width in 1..2400 && image.height in 1..2400)
        Bitmap.makeFromImage(image).asComposeImageBitmap()
    }
}.getOrNull()

internal suspend fun loadMusicArtwork(item: MusicEntry, server: MusicServer?): ImageBitmap? {
    val local = item.file
    if (local != null) return withContext(Dispatchers.IO) {
        localArtworkFiles(local).firstNotNullOfOrNull { readMusicSidecar(it, musicArtworkLimit)?.let(::decodeMusicArtwork) }
    }
    val call = item.remote?.let { server?.artwork(it) } ?: return null
    return call.readMusicResponse<ImageBitmap?>(null) { response ->
        if (!response.isSuccessful) return@readMusicResponse null
        val bytes = response.body.byteStream().readNBytes(musicArtworkLimit + 1)
        bytes.takeIf { it.size in 1..musicArtworkLimit }?.let(::decodeMusicArtwork)
    }
}
