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
import com.nuvio.app.features.player.LocalOverVideo
import com.nuvio.app.features.player.LivePane
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveTvClock
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.*
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.multiview.WindowsMultiviewPlayer
import com.nuvio.app.features.livetv.parental.ParentalControls
import com.nuvio.app.features.livetv.ui.*
import com.nuvio.app.features.livetv.ui.sports.SportsChannelPreview
import com.nuvio.app.features.livetv.ui.sports.stopSportsChannelPreview
import com.nuvio.app.tv.music.MusicAudioQuality
import com.nuvio.app.tv.music.UnifiedMusicController
import com.nuvio.app.tv.music.UnifiedMusicScreen
import com.nuvio.app.tv.music.UnifiedMusicTab
import androidx.compose.foundation.selection.toggleable
import java.io.File
import kotlinx.coroutines.*
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.windows_music_now_playing
import org.jetbrains.compose.resources.stringResource

internal class DeskSettings(val id: String, val profile: Int) {
    private val local = DesktopStorage.store("windows-menu-$id")
    private val store = DesktopStorage.store("windows_tv_menu")
    private fun read(key: String, fallback: Boolean = false) = store.getBoolean("${key}_$profile") ?: fallback
    var music by mutableStateOf(LiveTvPreferences.mediaMenuSettings(profile)?.musicEnabled == true)
        private set
    var videos by mutableStateOf(LiveTvPreferences.mediaMenuSettings(profile)?.videosEnabled == true)
        private set
    var keepMusicTransfers by mutableStateOf(local.getBoolean("keep_music_transfers") == true)
        private set
    var nuTubeColumns by mutableStateOf(readNuTubeColumns())
        private set
    var nuTubeClock by mutableStateOf(read("nutube_clock", true))
        private set
    var nuTubeHideShorts by mutableStateOf(read("nutube_hide_shorts"))
        private set
    val nuTubeBrowse get() = NuTubeBrowseOptions(nuTubeColumns, nuTubeClock, nuTubeHideShorts)
    var background by mutableStateOf(read("background", true))
    var musicBackgroundPlay by mutableStateOf(read("music_background_play", true))
        private set
    fun changeMusicBackgroundPlay(value: Boolean) {
        store.putBoolean("music_background_play_$profile", value)
        refresh()
    }
    var musicAudioQuality by mutableStateOf(readMusicAudioQuality())
        private set
    private fun readMusicAudioQuality() = MusicAudioQuality.entries.firstOrNull {
        it.name == store.getString("music_audio_quality_$profile")
    } ?: MusicAudioQuality.HIGH
    fun changeMusicAudioQuality(value: MusicAudioQuality) {
        store.putString("music_audio_quality_$profile", value.name)
        refresh()
    }
    var musicDownloadQuality by mutableStateOf(readMusicDownloadQuality())
        private set
    private fun readMusicDownloadQuality() = MusicAudioQuality.entries.firstOrNull {
        it.name == store.getString("music_download_quality_$profile")
    } ?: MusicAudioQuality.HIGH
    fun changeMusicDownloadQuality(value: MusicAudioQuality) {
        store.putString("music_download_quality_$profile", value.name)
        refresh()
    }
    var musicWifiOnlyDownloads by mutableStateOf(read("music_wifi_only_downloads", false))
        private set
    fun changeMusicWifiOnlyDownloads(value: Boolean) {
        store.putBoolean("music_wifi_only_downloads_$profile", value)
        refresh()
    }
    var openMusicIntegrations by mutableStateOf(false)
    var firstClick by mutableStateOf(read("first_click", true))
    var sportsSplit by mutableStateOf(read("sports_split", true))
    var sportsRows by mutableStateOf(read("sports_rows", true))
    var sportsHero by mutableStateOf(read("sports_hero", true))
    var sportsClock by mutableStateOf(read("sports_clock", true))
    var tvDetails by mutableStateOf(read("tv_details", true))
    var modern by mutableStateOf(read("modern"))
    var discoverPlace by mutableStateOf(readDiscovery())
        private set
    private fun readDiscovery() = DiscoverPlace.entries.find {
        it.name == store.getString("discover_$profile")
    } ?: DiscoverPlace.Search
    fun placeDiscover(place: DiscoverPlace) {
        store.putString("discover_$profile", place.name)
        discoverPlace = place
    }
    var autoplay by mutableStateOf(read("autoplay", true))
    var streamQuality by mutableStateOf(readStreamQuality())
        private set
    var fadeSeconds by mutableIntStateOf(readFadeSeconds())
        private set
    private fun readFadeSeconds() = store.getInt("fade_seconds_$profile")?.takeIf { it in listOf(0, 2, 4) } ?: 0
    fun changeFadeSeconds(value: Int) {
        if (value !in listOf(0, 2, 4)) return
        store.putInt("fade_seconds_$profile", value)
        refresh()
    }
    private fun readStreamQuality() = MusicStreamQuality.entries.firstOrNull {
        it.name == store.getString("stream_quality_$profile")
    } ?: MusicStreamQuality.Original
    fun changeStreamQuality(value: MusicStreamQuality) {
        store.putString("stream_quality_$profile", value.name)
        refresh()
    }
    var skipSilence by mutableStateOf(read("skip_silence"))
    var speed by mutableStateOf(readSpeed())
    var tone by mutableStateOf(readTone())
    var videoToResume by mutableStateOf<MediaTile?>(null)
    private fun readTone(): MusicTone {
        val saved = store.getString("equalizer_$profile")
        return MusicTone.entries.firstOrNull { it.name == saved } ?: MusicTone.Flat
    }
    fun changeTone(next: MusicTone) {
        store.putString("equalizer_$profile", next.name)
        refresh()
    }
    private fun readSpeed() = store.getFloat("speed_$profile")?.takeIf { it in 0.5f..2f } ?: 1f
    private fun readNuTubeColumns() = store.getInt("nutube_columns_$profile")?.takeIf { it in nuTubeColumnChoices } ?: 5

    fun changeNuTubeColumns(value: Int) {
        if (value !in nuTubeColumnChoices) return
        store.putInt("nutube_columns_$profile", value)
        nuTubeColumns = value
    }

    fun migrateMediaMenu() {
        if (local.getBoolean("media_menu_migrated") == true) return
        if (LiveTvPreferences.seedMediaMenu(profile, store.getBoolean("music_$profile"), store.getBoolean("videos_$profile"))) {
            local.putBoolean("media_menu_migrated", true)
        }
    }

    fun setMediaEnabled(music: Boolean, enabled: Boolean) {
        LiveTvPreferences.setMediaMenuEnabled(profile, music, enabled)
        refresh()
    }

    fun keepMusicTransfersInTray(enabled: Boolean) {
        local.putBoolean("keep_music_transfers", enabled)
        keepMusicTransfers = enabled
        WindowsMusicTransferTray.setConsent(id, enabled)
    }

    fun refresh() {
        val shared = LiveTvPreferences.mediaMenuSettings(profile)
        music = shared?.musicEnabled == true
        videos = shared?.videosEnabled == true
        nuTubeColumns = readNuTubeColumns()
        nuTubeClock = read("nutube_clock", true)
        nuTubeHideShorts = read("nutube_hide_shorts")
        background = read("background", true)
        musicBackgroundPlay = read("music_background_play", true)
        musicAudioQuality = readMusicAudioQuality()
        musicDownloadQuality = readMusicDownloadQuality()
        musicWifiOnlyDownloads = read("music_wifi_only_downloads", false)
        firstClick = read("first_click", true)
        sportsSplit = read("sports_split", true)
        sportsRows = read("sports_rows", true)
        sportsHero = read("sports_hero", true)
        sportsClock = read("sports_clock", true)
        tvDetails = read("tv_details", true)
        modern = read("modern")
        discoverPlace = readDiscovery()
        autoplay = read("autoplay", true)
        streamQuality = readStreamQuality()
        fadeSeconds = readFadeSeconds()
        skipSilence = read("skip_silence")
        speed = readSpeed()
        tone = readTone()
        if (!videos) videoToResume = null
        MediaDesk.updatePlaybackSettings(
            id, autoplay, speed, skipSilence, tone, streamQuality, fadeSeconds,
            audioQuality = musicAudioQuality, onlineAddonProfile = id,
        )
    }
    var queue by mutableStateOf(local.getString("queue").orEmpty().lines().filter(String::isNotBlank)
        .map(::File).filter(::supportedAudio).distinct().take(2000))
        private set
    fun change(key: String, value: Boolean) {
        store.putBoolean("${key}_$profile", value)
        refresh()
    }
    fun changeSpeed(value: Float) {
        store.putFloat("speed_$profile", value)
        refresh()
    }
    fun replaceQueue(files: List<File>) {
        queue = files.filter(::supportedAudio).distinct().take(2000)
        local.putString("queue", queue.joinToString("\n") { it.absolutePath })
    }
    fun removeQueueFiles(paths: Set<String>) {
        replaceQueue(MediaDesk.editSavedQueue(id, queue) { it.path !in paths })
    }
    fun clearQueue() {
        replaceQueue(MediaDesk.editSavedQueue(id, queue) { false })
    }
}

private enum class Panel { Settings, Hook, InlineHook, Music, NowPlaying }
private val ink = Color(0xff10131a)
private val tile = Color(0xff1c222e)
private val accent = Color(0xff87dcfb)

internal object WindowsTv : TvExtensions {
    override fun movieFolder() = com.nuvio.app.features.downloads.playlistDownloadFolder(
        com.nuvio.app.features.profiles.ProfileRepository.activeProfileId)

    @Composable override fun rememberDownloads(account: String, profile: Int): TvDownloads = key(account, profile) {
        val settings = remember { DeskSettings(mediaProfile(account, profile), profile) }
        LaunchedEffect(settings) {
            com.nuvio.app.features.sharing.SharingPlatform.changes.collect { settings.refresh() }
        }
        LaunchedEffect(settings) {
            combine(LiveTvPreferences.activeProfile, LiveTvPreferences.settings) { active, _ -> active }
                .collect { active ->
                    if (active == profile) settings.migrateMediaMenu()
                    settings.refresh()
                }
        }
        val library = if (settings.music) remember {
            WindowsMusicTransferTray.open(settings.id, profile, settings.keepMusicTransfers) {
                MusicLibrary(settings.id, settings.queue)
            }
        } else null
        DisposableEffect(library) {
            onDispose {
                if (library != null) {
                    val hidden = !com.nuvio.app.features.menubar.DesktopMenuBarMode.windowOpen.value
                    WindowsMusicTransferTray.detach(library, hidden)
                }
            }
        }
        remember(settings, library) { WindowsDownloads(settings, library) }
    }

    @Composable override fun homeContinueVideos(sectionPadding: Dp): (@Composable () -> Unit)? {
        val settings = (LocalTvDownloads.current as? WindowsDownloads)?.settings ?: return null
        if (!settings.videos) return null
        val preferences = remember(settings.id) { NuTubeSettings.forProfile(settings.id) }
        if (!preferences.continueWatchingOnHome) return null
        val loaded = key(settings.id) {
            produceState<NuTubeHistory?>(null) {
                value = withContext(Dispatchers.IO) { NuTubeHistory.forProfile(settings.id) }
            }.value
        }
        val history = loaded ?: return null
        val entries by history.continueWatching.collectAsState()
        val visible = remember(entries, settings.nuTubeHideShorts) {
            if (settings.nuTubeHideShorts) entries.filterNot { it.tile.isShort } else entries
        }
        if (visible.isEmpty()) return null
        val scope = rememberCoroutineScope()
        return {
            WindowsNuTubeHomeRow(
                visible, sectionPadding,
                onResume = { entry ->
                    if (settings.videos && preferences.continueWatchingOnHome &&
                        !(settings.nuTubeHideShorts && entry.tile.isShort)) {
                        settings.videoToResume = history.continueWatching.value
                            .firstOrNull { it.tile.path == entry.tile.path }?.tile
                    }
                },
                onRemove = { entry -> scope.launch(Dispatchers.IO) { history.remove(entry.tile) } },
            )
        }
    }

    override val sportsSearch by lazy { com.nuvio.app.features.livetv.sports.WindowsSportsSearch() }
    override fun canPlayExternally(request: com.nuvio.app.features.player.ExternalPlayerPlaybackRequest, playerId: String?): Boolean =
        com.nuvio.app.features.player.ExternalPlayerPlatform.buildIntent(request, playerId) is
            com.nuvio.app.features.player.ExternalPlayerIntentResult.Success

    private val layout = DesktopStorage.store("windows_layout")
    override fun splitSports(profile: Int) =
        DesktopStorage.store("windows_tv_menu").getBoolean("sports_split_$profile") ?: true
    override fun fitDetails(profile: Int) =
        DesktopStorage.store("windows_tv_menu").getBoolean("tv_details_$profile") ?: true
    override var diskRewind: Boolean
        get() = com.nuvio.app.features.player.desktop.WindowsRewindDisk.enabled
        set(value) { com.nuvio.app.features.player.desktop.WindowsRewindDisk.enabled = value }
    override var useTvMode by mutableStateOf(layout.getBoolean("tv") ?: true)
        private set
    fun setLayout(enabled: Boolean) {
        useTvMode = enabled
        layout.putBoolean("tv", enabled)
    }
    private var pinned by mutableStateOf<LiveChannel?>(null)
    private var owner: DeskSettings? = null
    private var ownerProfile = -1
    private var wideGuide = false

    override fun session(): PlaybackObserver? {
        if (LivePane.startingSession) LivePane.startingSession = false else stopPreview()
        MediaDesk.stop()
        return PlaybackHooks.load().takeIf { it.options.enabled }?.let(::WindowsPlaybackObserver)
    }
    override var previewFillsWindow by mutableStateOf(false)
        private set
    private var previewPlayable = false
    /** The preview's own volume, kept from one channel to the next while the app runs. */
    private var previewVolume by mutableIntStateOf(100)
    override fun stopPreview() {
        pinned = null
        previewFillsWindow = false
    }
    override fun expandPreview(channel: LiveChannel): Boolean {
        if (pinned?.key != channel.key || !previewPlayable || !permitted(channel)) return false
        // As the full player does; adult channels never go in Recently watched.
        LiveTvPreferences.recordWatched(channel.key, sourceId = channel.sourceId,
            addToRecent = !ParentalControls.isAdultChannel(channel))
        previewFillsWindow = true
        return true
    }
    private fun permitted(channel: LiveChannel): Boolean =
        ownerProfile == LiveTvPreferences.activeProfile.value && !ParentalControls.isLocked(channel) &&
            LiveTvViewState.list.value.shows(channel)

    override fun holdPreview(channel: LiveChannel): Boolean {
        if (wideGuide) {
            val guide = LiveTvPreferences.settings.value
            if (!guide.showPreview || guide.openFullscreenOnSelect) return false
        }
        return preview(channel) || pinned?.key == channel.key && permitted(channel)
    }

    override fun preview(channel: LiveChannel): Boolean {
        if (wideGuide) {
            val guide = LiveTvPreferences.settings.value
            if (!guide.showPreview || guide.openFullscreenOnSelect) return false
        }
        if (!com.nuvio.app.features.livetv.multiview.isMultiviewSupported || owner?.firstClick != true || pinned?.key == channel.key || !permitted(channel)) return false
        MediaDesk.stop()
        pinned = channel
        return true
    }

    @Composable override fun Toolbar(
        account: String, profile: Int, guide: Boolean, tab: AppScreenTab?,
        navigate: (AppScreenTab) -> Unit, openGuide: () -> Unit, play: (LiveChannel) -> Unit
    ) {
        val host = LocalTvDownloads.current as? WindowsDownloads ?: return
        key(account, profile) {
            val settings = host.settings
            val latestHost by rememberUpdatedState(host)
            DisposableEffect(settings) {
                owner = settings
                ownerProfile = profile
                onDispose {
                    owner = null
                    ownerProfile = -1
                    stopPreview()
                    MediaDesk.stop()
                }
            }
            val scope = rememberCoroutineScope()
            var panel by remember { mutableStateOf<Panel?>(null) }
            var nowPlayingBack by remember { mutableStateOf<Panel?>(null) }
            var openMusicSettingsSheet by remember { mutableStateOf(false) }
            val musicController = if (settings.music && host.library != null) {
                remember(settings.id, host) { UnifiedMusicController(settings.id, settings, host) }
            } else null
            DisposableEffect(musicController) {
                onDispose { musicController?.close() }
            }
            val windowOpen = com.nuvio.app.features.menubar.DesktopMenuBarMode.windowOpen.value
            LaunchedEffect(windowOpen, settings.musicBackgroundPlay) {
                if (!windowOpen && !settings.musicBackgroundPlay && MediaDesk.current.value != null) {
                    MediaDesk.paused.value = true
                }
            }
            LaunchedEffect(settings.music, settings.videos) {
                if (!settings.music) {
                    if (panel == Panel.Music || panel == Panel.NowPlaying) panel = null
                    openMusicSettingsSheet = false
                    if (MediaDesk.current.value != null) MediaDesk.stop()
                }
            }
            var expanded by remember(tab, guide) { mutableStateOf(false) }
            var browserGroup by remember { mutableStateOf<String?>(null) }
            val current by MediaDesk.current.collectAsState()
            val activeMusicQueue by MediaDesk.queue.collectAsState()
            val hasNowPlaying = current != null && activeMusicQueue?.profile == settings.id
            val room by MediaDesk.room.collectAsState()
            val online = room != null
            var inBackground by remember { mutableStateOf(false) }
            val visibleRoom = room?.takeUnless { inBackground }
            val error by MediaDesk.status.collectAsState()
            val paused by MediaDesk.paused.collectAsState()
            val lineup by LiveTvViewState.list.collectAsState()
            val channel = pinned?.takeIf { permitted(it) }
            LaunchedEffect(channel, lineup, tab) {
                if (channel == null || tab == AppScreenTab.Sports || tab == AppScreenTab.Settings) stopPreview()
            }
            fun browse(music: Boolean) {
                stopPreview()
                inBackground = false
                expanded = false
                panel = null
                MediaDesk.browse(settings.id, music, settings.background, host.library?.lastFm)
            }
            fun openMusic() {
                stopPreview()
                inBackground = false
                expanded = false
                panel = Panel.Music
                if (MediaDesk.current.value == null) {
                    MediaDesk.browse(settings.id, music = true, background = settings.background, host.library?.lastFm)
                }
            }
            LaunchedEffect(settings.openMusicIntegrations, settings.music) {
                if (settings.openMusicIntegrations && settings.music) {
                    settings.openMusicIntegrations = false
                    stopPreview()
                    inBackground = false
                    expanded = false
                    openMusicSettingsSheet = true
                    panel = Panel.Music
                    if (MediaDesk.current.value == null) {
                        MediaDesk.browse(settings.id, music = true, background = settings.background, host.library?.lastFm)
                    }
                }
            }
            val requestedVideo = settings.videoToResume
            LaunchedEffect(settings, requestedVideo, settings.videos) {
                val selected = requestedVideo ?: return@LaunchedEffect
                settings.videoToResume = null
                if (!settings.videos || owner !== settings) return@LaunchedEffect
                browse(false)
                MediaDesk.room.value?.takeIf { it.profile == settings.id && !it.music }
                    ?.catalog?.playFromHistory(selected)
            }
            fun closeNowPlaying() {
                if (nowPlayingBack == null && !settings.background && hasNowPlaying) {
                    MediaDesk.paused.value = true
                }
                panel = nowPlayingBack
            }
            fun openNowPlaying() {
                if (!hasNowPlaying || panel == Panel.NowPlaying) return
                nowPlayingBack = panel.takeIf { it == Panel.Music }
                panel = Panel.NowPlaying
            }
            LaunchedEffect(hasNowPlaying, panel) {
                if (panel == Panel.NowPlaying && !hasNowPlaying) closeNowPlaying()
            }
            fun leaveMedia() {
                if (visibleRoom?.background == true && settings.background) inBackground = true
                else if (visibleRoom != null) MediaDesk.stop()
                if (panel == Panel.Music || panel == Panel.NowPlaying) {
                    if (!settings.background && current != null) MediaDesk.paused.value = true
                    openMusicSettingsSheet = false
                    panel = null
                }
            }
            LaunchedEffect(room, settings.music, settings.videos, settings.background) {
                val active = room ?: return@LaunchedEffect
                if ((active.music && !settings.music) || (!active.music && !settings.videos) ||
                    (active.background && !settings.background)) MediaDesk.stop()
            }
            fun tune(selected: LiveChannel) {
                if (!permitted(selected)) return
                if (selected.key == channel?.key) {
                    if (!expandPreview(selected)) scope.launch {
                        stopSportsChannelPreview()
                        if (permitted(selected)) play(selected)
                    }
                } else {
                    MediaDesk.stop()
                    pinned = selected
                }
            }
            val shell = LocalTvSurface.current
            val mediaMusic = if (panel == Panel.Music || panel == Panel.NowPlaying) true else visibleRoom?.music
            com.nuvio.app.core.ui.PlatformBackHandler(enabled = mediaMusic != null && shell?.expanded != true) {
                val currentRoom = visibleRoom
                if (panel == Panel.NowPlaying) closeNowPlaying()
                else if (panel != Panel.Music && currentRoom != null &&
                    currentRoom.catalog.canReturn) currentRoom.goBack()
                else leaveMedia()
            }
            val full = previewFillsWindow && channel != null
            // Windows uses the full player itself as the preview (one stream for both).
            val nativePane = LocalOverVideo.current != null
            LaunchedEffect(nativePane, channel?.key) {
                if (nativePane) previewPlayable = channel != null
                if (nativePane && channel != null && !permitted(channel)) stopPreview()
            }
            var previewMuted by remember(full) { mutableStateOf(false) }
            LaunchedEffect(tab, guide) { previewFillsWindow = false }
            // Added only while full screen, so Back and Escape reach it before the page's own.
            if (full) com.nuvio.app.core.ui.PlatformBackHandler(enabled = true) { previewFillsWindow = false }
            var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            DisposableEffect(shell, settings) {
                shell?.windowsOptions = { option ->
                    when (option) {
                        TvOption.Menu -> MenuContent(settings, latestHost) { panel = Panel.InlineHook }
                        TvOption.Music, TvOption.NuTube -> WindowsMediaOptions(settings, option, latestHost)
                        TvOption.Controls -> WindowsControls()
                        else -> Unit
                    }
                }
                onDispose {
                    shell?.playing = false
                    shell?.previewChannel = null
                    wideGuide = false
                    shell?.menu = false
                    shell?.previous = null
                    shell?.windowsOptions = null
                    shell?.stop = {}
                    shell?.fullscreen = {}
                }
            }
            val guideSettings by LiveTvPreferences.settings.collectAsState()
            val inWideGuide = guide && shell != null
            // Only a preview carried out of the Guide: one started from Home's own channels stays.
            var cameFromGuide by remember { mutableStateOf(false) }
            LaunchedEffect(guide, tab, guideSettings.keepLiveOnHome) {
                if (guide) cameFromGuide = true
                else if (tab != null) {
                    if (cameFromGuide && tab == AppScreenTab.Home && !guideSettings.keepLiveOnHome) stopPreview()
                    if (tab != AppScreenTab.Home) cameFromGuide = false
                }
            }
            LaunchedEffect(inWideGuide, guideSettings.showPreview) {
                if (inWideGuide && !guideSettings.showPreview) stopPreview()
            }
            SideEffect {
                wideGuide = inWideGuide
                shell?.playing = channel != null
                shell?.discoverPlace = settings.discoverPlace
                if (settings.discoverPlace != DiscoverPlace.Sidebar || tab != null && tab != AppScreenTab.Search)
                    shell?.exploring = false
                shell?.sportsRows = settings.sportsRows
                shell?.sportsHero = settings.sportsHero
                shell?.sportsClock = settings.sportsClock
                shell?.previewChannel = channel?.key
                shell?.stop = ::stopPreview
                shell?.fullscreen = { if (channel != null) tune(channel) }
            }
            Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
                if (shell == null) Row(Modifier.fillMaxWidth().height(48.dp).background(ink).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (tab != AppScreenTab.Sports) {
                            Action(if (expanded) "Back to browsing" else "TV view") { expanded = !expanded }
                        }
                        if (!guide) Action("Guide") { expanded = false; openGuide() }
                        if (tab != null && settings.modern) {
                            for (page in listOf(AppScreenTab.Home, AppScreenTab.Sports, AppScreenTab.Library, AppScreenTab.Search)) {
                                Action(page.name) { expanded = false; navigate(page) }
                            }
                        }
                        if (tab == AppScreenTab.Home && settings.firstClick && !expanded) {
                            HomeChannels(profile, lineup, channel, ::tune)
                        }
                        if (settings.music) Action("Music") { openMusic() }
                        if (settings.videos) Action("NuTube") { browse(false) }
                        if (current != null) {
                            Text(current?.title.orEmpty(), Modifier.widthIn(max = 220.dp),
                                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Action(if (paused) "Resume" else "Pause") { MediaDesk.paused.value = !paused }
                            if (hasNowPlaying) Action(stringResource(Res.string.windows_music_now_playing), ::openNowPlaying)
                        }
                        if (current != null || online) Action("Stop") { MediaDesk.stop() }
                        if (error.isNotBlank()) Action(error + "  ×") { MediaDesk.stop() }
                    }
                    Action("Menu & features") { panel = Panel.Settings }
                    Clock()
                }
                if (expanded || channel != null) {
                    BoxWithConstraints(Modifier.fillMaxSize().zIndex(if (full) 1f else 0f).padding(
                        top = if (shell == null && !full) 48.dp else 0.dp,
                        start = if (shell != null && expanded && !full) 64.dp else 0.dp)) {
                        val wide = maxWidth >= 820.dp
                        val width = if (expanded && wide) (maxWidth * 0.47f).coerceAtMost(600.dp) else 370.dp
                        if (expanded && !full) {
                            ChannelBrowser(lineup, channel, if (wide && channel != null) width else 0.dp,
                                group = browserGroup, onGroup = { browserGroup = it },
                                onClose = { expanded = false }, onTune = {
                                    tune(it)
                                    if (!wide) expanded = false
                                })
                        }
                        if (channel != null && (!expanded || wide || full)) {
                            val slot = shell?.slot?.takeIf { !expanded && !full && it.width > 1 && it.height > 1 }
                            val placement = when {
                                full -> Modifier.fillMaxSize()
                                slot == null -> Modifier.align(if (expanded) Alignment.TopEnd else Alignment.BottomEnd)
                                    .width(width).padding(10.dp)
                                else -> with(LocalDensity.current) {
                                    Modifier.offset { IntOffset((slot.left - origin.x).toInt(), (slot.top - origin.y).toInt()) }
                                        .size(slot.width.toDp(), slot.height.toDp())
                                }
                            }
                            // One Surface and one preview for every size, so the stream carries on.
                            Surface(placement, shape = RoundedCornerShape(if (full) 0.dp else 14.dp),
                                color = if (full) Color.Black else tile,
                                contentColor = Color.White, shadowElevation = if (full) 0.dp else 6.dp) {
                                Column(when {
                                    full || slot != null -> Modifier.fillMaxSize()
                                    else -> Modifier.padding(10.dp).verticalScroll(rememberScrollState())
                                }) {
                                    if (nativePane) LivePlayerPane(channel, full,
                                        onExpand = { expandPreview(channel) },
                                        onCollapse = { previewFillsWindow = false },
                                        onPlaying = { key ->
                                            lineup.sections.asSequence().flatMap { it.channels.asSequence() }
                                                .firstOrNull { it.key == key }?.takeIf(::permitted)?.let { pinned = it }
                                        },
                                        onStop = ::stopPreview,
                                        modifier = if (full || slot != null) Modifier.fillMaxSize()
                                            else Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                                    else SportsChannelPreview(null, channel, true, ::permitted,
                                        onFullscreen = { if (permitted(channel)) play(channel) },
                                        onClose = ::stopPreview, embedded = full || slot != null,
                                        muted = previewMuted, fullScreen = full,
                                        onExpand = { expandPreview(channel) },
                                        onPlayable = { previewPlayable = it },
                                        over = { player ->
                                            val windows = player as? WindowsMultiviewPlayer
                                            LaunchedEffect(player, previewVolume) { windows?.setVolume(previewVolume) }
                                            if (full) FullScreenPreviewControls(windows, channel, lineup, previewMuted,
                                                previewVolume, onVolume = { previewVolume = it; previewMuted = false },
                                                onMute = { previewMuted = !previewMuted },
                                                onChannel = { step ->
                                                    neighbour(lineup, channel, step)?.takeIf(::permitted)?.let { next ->
                                                        previewPlayable = false
                                                        LiveTvPreferences.recordWatched(next.key, sourceId = next.sourceId,
                                                            addToRecent = !ParentalControls.isAdultChannel(next))
                                                        pinned = next
                                                    }
                                                },
                                                onBack = { previewFillsWindow = false },
                                                onAllControls = {
                                                    // The full player opens its own connection.
                                                    stopPreview()
                                                    play(channel)
                                                })
                                        })
                                    if (expanded && !full) Programme(channel, lineup)
                                }
                            }
                        }
                    }
                }
                // The rail opens over NuTube and Music. A playing video or web page is a native window
                // that draws over Compose, so only those move aside to keep the rail usable.
                val nativeSurface = panel == null && !inBackground &&
                    room?.takeUnless { it.music }?.catalog?.let { it.playing != null || it.web } == true
                val mediaStart by animateDpAsState(
                    when {
                        shell == null -> 0.dp
                        shell.expanded && nativeSurface -> 230.dp
                        else -> 64.dp
                    },
                    tween(180, easing = FastOutSlowInEasing), label = "media beside sidebar",
                )
                val mediaBounds = Modifier.fillMaxSize().padding(start = mediaStart)
                room?.takeUnless { it.music }?.let { section ->
                    key(section) {
                        EmbeddedMedia(section, inBackground, mediaBounds, settings.autoplay, settings.nuTubeBrowse) {
                            leaveMedia()
                            openMusic()
                        }
                    }
                }
                if (panel == Panel.Music && host.library != null && musicController != null) {
                    LaunchedEffect(room) {
                        room?.takeIf { it.music }?.let { active ->
                            if (active.attached.value == 0L) active.attached.value = 1L
                        }
                    }
                    UnifiedMusicScreen(
                        controller = musicController,
                        onOpenNowPlaying = ::openNowPlaying,
                        openSettingsInitially = openMusicSettingsSheet,
                        onSettingsInitiallyConsumed = { openMusicSettingsSheet = false },
                        modifier = mediaBounds,
                    )
                }
                if (panel == Panel.NowPlaying && hasNowPlaying) {
                    MusicNowPlaying(
                        host = host,
                        close = ::closeNowPlaying,
                        modifier = mediaBounds.background(ink),
                        openLibrary = { panel = Panel.Music },
                        controller = musicController,
                        onOpenArtist = { song ->
                            panel = Panel.Music
                            musicController?.openArtistBySong(song)
                        },
                        onOpenAlbum = { song ->
                            panel = Panel.Music
                            musicController?.openAlbumBySong(song)
                        },
                        onOpenSettings = {
                            panel = Panel.Music
                            openMusicSettingsSheet = true
                        },
                    )
                }
                if (error.isNotBlank() && shell != null) {
                    Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp), color = tile, shape = RoundedCornerShape(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(error, Modifier.padding(14.dp), color = Color.White)
                            if (settings.music) Action("My music") { MediaDesk.stop(); panel = Panel.Music }
                            Action("Dismiss") { MediaDesk.stop() }
                        }
                    }
                }
                if (shell != null) {
                    TvRail(shell, tab, guide, navigate, { if (!guide) openGuide() },
                        { expanded = !expanded },
                        if (settings.music) ({ openMusic() }) else null,
                        if (settings.videos) ({ browse(false) }) else null,
                        if (current != null) ({ MediaDesk.paused.value = !paused }) else null, paused,
                        if (current != null || online) ({ MediaDesk.stop() }) else null,
                        mediaMusic = mediaMusic, leaveMedia = ::leaveMedia,
                        searchMedia = when {
                            panel == Panel.Music && musicController != null -> ({ musicController.selectTab(UnifiedMusicTab.Search) })
                            panel == null && visibleRoom?.catalog?.let { it.playing == null && !it.web } == true ->
                                visibleRoom.catalog.let { catalog -> { catalog.search = true } }
                            else -> null
                        })
                }
            }
            when (panel) {
                Panel.Settings -> Menu(settings, host, { panel = null }, { panel = Panel.Hook })
                Panel.Hook -> Hooks { panel = Panel.Settings }
                Panel.InlineHook -> Hooks { panel = null }
                Panel.Music, Panel.NowPlaying, null -> Unit
            }
        }
    }
}

/** What lies over the enlarged preview. It takes every click, so nothing reaches the page underneath. */
@Composable private fun FullScreenPreviewControls(
    player: WindowsMultiviewPlayer?, channel: LiveChannel, lineup: LiveTvListState, muted: Boolean,
    volume: Int, onVolume: (Int) -> Unit, onMute: () -> Unit, onChannel: (Int) -> Unit,
    onBack: () -> Unit, onAllControls: () -> Unit
) {
    val surface = player?.surface?.collectAsState()?.value
    val tracks = surface?.tracks?.value.orEmpty()
    var menuOpen by remember { mutableStateOf(false) }
    com.nuvio.app.features.player.EnterImmersivePlayerMode(keepScreenAwake = true)
    var moved by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(moved) {
        shown = true
        delay(3_000L)
        shown = false
    }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Move || event.type == PointerEventType.Press) moved++
                // After the buttons have had their turn: what's left is not for the guide.
                if (event.type == PointerEventType.Scroll) event.changes.forEach { it.consume() }
            }
        }
    }) {
        // An open track list keeps the controls up.
        if (!shown && !menuOpen) return@Box
        val shade = Color.Black.copy(alpha = .6f)
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(shade).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Programme(channel, lineup)
            }
            TextButton(onClick = onMute) { Text(if (muted) tx(Res.string.wct_unmute) else tx(Res.string.wct_mute), color = Color.White) }
            TextButton(onClick = onAllControls) { Text(tx(Res.string.wct_all_player_controls), color = Color.White) }
            IconButton(onClick = onBack) { Icon(Icons.Outlined.Close, tx(Res.string.wct_back_to_preview), tint = Color.White) }
        }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(shade).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onChannel(1) }) { Text(tx(Res.string.wct_channel_up), color = Color.White) }
            TextButton(onClick = { onChannel(-1) }) { Text(tx(Res.string.wct_channel_down), color = Color.White) }
            Spacer(Modifier.weight(1f))
            val audio = tracks.filter { it.audio }
            if (audio.size > 1) TrackMenu(tx(Res.string.wct_audio), audio.map { Triple(it.id, it.label, it.selected) },
                onOpen = { menuOpen = it }) { player?.selectAudio(it) }
            val subtitles = tracks.filter { !it.audio }
            if (subtitles.isNotEmpty()) TrackMenu(tx(Res.string.wct_subtitles),
                listOf(Triple(0, tx(Res.string.wct_off), subtitles.none { it.selected })) +
                    subtitles.map { Triple(it.id, it.label, it.selected) },
                onOpen = { menuOpen = it }) { player?.selectSubtitle(it) }
            Text(tx(Res.string.wct_volume), color = Color.White, style = MaterialTheme.typography.labelLarge)
            Slider(value = if (muted) 0f else volume.toFloat(), onValueChange = { onVolume(it.toInt()) },
                valueRange = 0f..100f, modifier = Modifier.width(160.dp))
        }
    }
}

/** One button that lists tracks as (libmpv number, name, chosen). */
@Composable private fun TrackMenu(
    title: String, tracks: List<Triple<Int, String, Boolean>>, onOpen: (Boolean) -> Unit, choose: (Int) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    fun show(value: Boolean) {
        open = value
        onOpen(value)
    }
    DisposableEffect(Unit) { onDispose { onOpen(false) } }
    // Escape closes the list first, not full screen.
    if (open) com.nuvio.app.core.ui.PlatformBackHandler(enabled = true) { show(false) }
    Box {
        TextButton(onClick = { show(true) }) { Text(shown(title), color = Color.White) }
        DropdownMenu(expanded = open, onDismissRequest = { show(false) }) {
            tracks.forEach { (id, label, chosen) ->
                DropdownMenuItem(text = { Text(if (chosen) "$label  ✓" else label) },
                    onClick = { show(false); choose(id) })
            }
        }
    }
}

/** The channel [step] places along in the list this one is in, going round at the ends. */
private fun neighbour(lineup: LiveTvListState, channel: LiveChannel, step: Int): LiveChannel? {
    // Recently watched reorders itself as you go, so it isn't a list to step through.
    val list = lineup.sections.firstOrNull { section ->
        section.group.id != com.nuvio.app.features.livetv.model.ChannelGroup.RECENT &&
            section.channels.any { it.key == channel.key }
    }?.channels ?: lineup.visible
    val at = list.indexOfFirst { it.key == channel.key }
    return if (at < 0 || list.size < 2) null else list[Math.floorMod(at + step, list.size)]
}

@Composable private fun HomeChannels(
    profile: Int, lineup: LiveTvListState, current: LiveChannel?, tune: (LiveChannel) -> Unit
) {
    val config by LiveTvPreferences.settings.collectAsState()
    if (!config.homeRowEnabled || profile in config.homeRowHiddenProfiles) return
    val channels = remember(lineup, config.homeRowSource, config.homeRowLimit) {
        val recent = lineup.sections.firstOrNull {
            it.group.id == com.nuvio.app.features.livetv.model.ChannelGroup.RECENT
        }?.channels.orEmpty()
        val chosen = when (config.homeRowSource) {
            "favorites" -> lineup.favorites.ifEmpty { recent }
            "recent" -> recent
            else -> lineup.sections.firstOrNull { it.group.id == config.homeRowSource }?.channels.orEmpty()
        }
        val allowed = lineup.visible.mapTo(HashSet()) { it.key }
        chosen.filter { it.key in allowed }.take(config.homeRowLimit.takeIf { it > 0 } ?: Int.MAX_VALUE)
    }
    if (channels.isNotEmpty()) {
        var open by remember { mutableStateOf(false) }
        Box {
            Action(config.homeRowTitle.ifBlank { tx(Res.string.wct_live_tv) } + "  ▾") { open = true }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                channels.take(50).forEach { item ->
                    DropdownMenuItem(text = {
                        Text(if (item.key == current?.key) item.name + "  " + tx(Res.string.wct_full_screen) else item.name)
                    }, onClick = { open = false; tune(item) })
                }
            }
        }
    }
}

@Composable internal fun Clock() {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            val current = System.currentTimeMillis()
            value = current
            delay(60_000L - Math.floorMod(current, 60_000L))
        }
    }
    Text(formatClock(now), color = Color.White, style = MaterialTheme.typography.labelLarge)
}

@Composable private fun Action(label: String, click: () -> Unit) {
    val icon = when (label) {
        "Home" -> Icons.Outlined.Home
        "Sports" -> Icons.Outlined.EmojiEvents
        "Library" -> Icons.Outlined.LibraryMusic
        "Search" -> Icons.Outlined.Search
        "Guide" -> Icons.Outlined.ViewList
        "Music", "YouTube Music", "My music" -> Icons.Outlined.MusicNote
        "NuTube" -> Icons.Outlined.OndemandVideo
        "Menu & features" -> Icons.Outlined.Tune
        "Pause" -> Icons.Outlined.Pause
        "Resume" -> Icons.Outlined.PlayArrow
        "Stop" -> Icons.Outlined.Stop
        "Done", "Dismiss" -> Icons.Outlined.Close
        else -> null
    }
    TextButton(onClick = click) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(19.dp), tint = accent)
            Spacer(Modifier.width(7.dp))
        }
        Text(shown(label), color = accent, maxLines = 1)
    }
}

@Composable private fun Programme(channel: LiveChannel, lineup: LiveTvListState) {
    val listings by produceState<com.nuvio.app.features.livetv.data.NowNext?>(null, channel.key) {
        while (true) {
            value = withContext(Dispatchers.IO) { LiveTvRepository.nowNext(listOf(channel.key))[channel.key] }
            delay(30_000)
        }
    }
    val now = listings?.now
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ChannelLogo(channel, 48.dp)
        Column(Modifier.weight(1f)) {
            Text(channel.name, color = accent, style = MaterialTheme.typography.labelLarge)
            Text(now?.title ?: channel.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
    now?.description?.let { Text(it, maxLines = 5, overflow = TextOverflow.Ellipsis) }
    listings?.next?.let { Text(tx(Res.string.wct_up_next) + "   " + it.title, color = accent) }
    Action(if (channel.key in lineup.favoriteKeys) tx(Res.string.wct_remove_favorite) else tx(Res.string.wct_add_favorite)) {
        LiveTvPreferences.toggleFavorite(channel.key)
    }
}

@Composable internal fun ChannelBrowser(
    lineup: LiveTvListState, current: LiveChannel?, inset: androidx.compose.ui.unit.Dp,
    group: String?, onGroup: (String?) -> Unit,
    onClose: () -> Unit, onTune: (LiveChannel) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var unlockGroup by remember { mutableStateOf<com.nuvio.app.features.livetv.model.ChannelGroup?>(null) }
    fun selectGroup(id: String?) {
        val section = lineup.sections.firstOrNull { it.group.id == id }
        if (section?.group?.locked == true) unlockGroup = section.group else onGroup(id)
    }
    unlockGroup?.let { locked ->
        UnlockGroupDialog(locked.id, locked.title, onDismiss = { unlockGroup = null }, onUnlocked = {
            onGroup(locked.id)
            unlockGroup = null
        })
    }
    LaunchedEffect(group, lineup.sections) {
        if (group != null && lineup.sections.none { it.group.id == group }) onGroup(null)
    }
    val rows = remember(lineup, group, query) {
        val selected = lineup.sections.firstOrNull { it.group.id == group }?.channels ?: lineup.visible
        lineup.guideRows(selected).let { if (query.isBlank()) it else LiveTvViewState.search(it, query) }
    }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().background(ink).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        .onPreviewKeyEvent {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { onClose(); true } else false
        }.padding(start = 20.dp, end = inset + 20.dp, bottom = 12.dp)) {
        Text(tx(Res.string.wct_live_tv), color = Color.White, style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(query, { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(tx(Res.string.wct_find_a_channel)) })
        val sideGroups = inset.value == 0f
        if (!sideGroups) {
            var open by remember { mutableStateOf(false) }
            Box {
                com.nuvio.app.TvChoice(lineup.sections.firstOrNull { it.group.id == group }?.group?.title ?: tx(Res.string.wct_all),
                    false, Icons.Outlined.ArrowDropDown) { open = true }
                DropdownMenu(open, { open = false }) {
                    DropdownMenuItem(text = { Text(tx(Res.string.wct_all)) }, onClick = { selectGroup(null); open = false })
                    lineup.sections.forEach { section ->
                        DropdownMenuItem(text = { Text(section.group.title) }, onClick = { selectGroup(section.group.id); open = false })
                    }
                }
            }
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (sideGroups) LazyColumn(Modifier.width(190.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 8.dp)) {
            item { com.nuvio.app.TvChoice(tx(Res.string.wct_all), group == null, Icons.Outlined.ViewList) { selectGroup(null) } }
            items(lineup.sections, key = { it.group.id }) { section ->
                com.nuvio.app.TvChoice(section.group.title, group == section.group.id,
                    if (section.group.locked) Icons.Outlined.Lock else Icons.Outlined.Folder) {
                    selectGroup(section.group.id)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
        val minute by produceState(LiveTvClock.nowMs()) {
            while (true) {
                delay(30_000)
                value = LiveTvClock.nowMs()
            }
        }
        if (rows.isEmpty()) Text(if (!lineup.hasSources) tx(Res.string.wct_add_a_playlist_in_live_tv_to_get_started)
            else tx(Res.string.wct_no_matching_channels), color = Color.White)
        val list = rememberLazyListState()
        LaunchedEffect(group, query) { list.scrollToItem(0) }
        var schedule by remember(rows) { mutableStateOf<Map<String, List<EpgProgram>>>(emptyMap()) }
        LaunchedEffect(rows, minute) {
            snapshotFlow { list.firstVisibleItemIndex / 12 }.distinctUntilChanged().collectLatest { batch ->
                delay(80)
                val keys = rows.subList((batch * 12 - 8).coerceIn(0, rows.size),
                    (batch * 12 + 44).coerceAtMost(rows.size)).map { it.key }
                schedule = if (keys.isEmpty()) emptyMap() else try {
                    LiveTvRepository.programsIn(keys, minute, minute + 8 * 3600000L)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyMap() }
            }
        }
        val full = inset.value == 0f
        if (rows.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text(tx(Res.string.wct_channel), Modifier.weight(1f), color = accent)
            Text(tx(Res.string.wct_on_now), Modifier.weight(1.35f), color = accent)
            if (full) Text(tx(Res.string.wct_up_next_2), Modifier.weight(1.2f), color = accent)
            Spacer(Modifier.width(90.dp))
        }
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(rows) { channel ->
                val active = current?.key == channel.key
                val shows = schedule[channel.key].orEmpty()
                val now = shows.firstOrNull { minute >= it.startMs && minute < it.stopMs }
                val next = shows.firstOrNull { it.startMs > minute }
                var focused by remember(channel.key) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().background(if (active) Color(0xff123e58) else tile, RoundedCornerShape(9.dp))
                    .border(2.dp, if (focused) accent else Color.Transparent, RoundedCornerShape(9.dp))
                    .onFocusChanged { focused = it.isFocused }
                    .clickable { onTune(channel) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(channel, 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f).padding(end = 6.dp)) {
                        Text(channel.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(channel.sourceName, color = Color.LightGray, style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(Modifier.weight(1.35f).padding(end = 10.dp)) {
                        Text(now?.title ?: tx(Res.string.wct_no_listing), color = if (now != null) Color.White else Color.LightGray,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (now != null) {
                            Spacer(Modifier.height(6.dp))
                            val progress = (minute - now.startMs).toFloat() / (now.stopMs - now.startMs)
                            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, color = accent,
                                modifier = Modifier.fillMaxWidth().height(3.dp))
                        }
                    }
                    if (full) Text(next?.title ?: "—", Modifier.weight(1.2f).padding(end = 6.dp),
                        color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (active) tx(Res.string.wct_full_screen_2) else tx(Res.string.wct_preview), Modifier.width(90.dp),
                        color = accent, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
        }
        }
        }
    }
}

@Composable private fun PanelWindow(title: String, dismiss: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.width(530.dp).padding(12.dp).heightIn(max = 650.dp), shape = RoundedCornerShape(18.dp),
            color = tile, contentColor = Color.White) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(shown(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Action("Done", dismiss)
                }
                body()
            }
        }
    }
}

@Composable internal fun Toggle(label: String, value: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(tile, RoundedCornerShape(10.dp))
        .tvTarget(label).toggleable(value, role = androidx.compose.ui.semantics.Role.Switch,
        onValueChange = set).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, null)
    }
}

@Composable private fun Menu(s: DeskSettings, host: WindowsDownloads, close: () -> Unit, hook: () -> Unit) {
    PanelWindow("Menu & features", close) {
        MenuContent(s, host, hook)
    }
}

@Composable private fun MenuContent(s: DeskSettings, host: WindowsDownloads, hook: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (LocalTvSurface.current != null) TvMenuEditor(s)
        Text(tx(Res.string.wct_this_profile), color = accent)
        Toggle(tx(Res.string.wct_tv_layout_in_wide_windows), WindowsTv.useTvMode) { WindowsTv.setLayout(it) }
        Toggle(tx(Res.string.wct_modern_navigation_shortcuts), s.modern) { s.change("modern", it) }
        Toggle(tx(Res.string.wct_preview_first_in_guide_and_home), s.firstClick) { s.change("first_click", it) }
        Text(tx(Res.string.wct_select_a_channel_twice_to_open_full_scre))
        if (WindowsTv.useTvMode) {
            val guide by LiveTvPreferences.settings.collectAsState()
            Text(tx(Res.string.wct_sports_and_details_in_wide_windows), color = accent)
            Toggle(tx(Res.string.wct_show_sports_in_two_panes), s.sportsSplit) { s.change("sports_split", it) }
            Toggle(tx(Res.string.wct_show_all_events_in_horizontal_rows), s.sportsRows) { s.change("sports_rows", it) }
            Toggle(tx(Res.string.wct_show_featured_game_in_my_sports), s.sportsHero) { s.change("sports_hero", it) }
            Toggle(tx(Res.string.wct_show_clock_in_sports), s.sportsClock) { s.change("sports_clock", it) }
            Toggle(tx(Res.string.wct_fit_details_to_the_tv_window), s.tvDetails) { s.change("tv_details", it) }
            Text(tx(Res.string.wct_tv_guide_in_wide_windows), color = accent)
            Toggle(tx(Res.string.wct_show_preview_window), guide.showPreview) { on ->
                LiveTvPreferences.updateSettings { it.copy(showPreview = on) }
            }
            Toggle(tx(Res.string.wct_full_screen_when_a_channel_is_picked), guide.openFullscreenOnSelect) { on ->
                LiveTvPreferences.updateSettings { it.copy(openFullscreenOnSelect = on) }
            }
            Toggle(tx(Res.string.wct_show_info_panel), guide.showProgramDetails) { on ->
                LiveTvPreferences.updateSettings { it.copy(showProgramDetails = on) }
            }
            if (guide.showProgramDetails) {
                Toggle(tx(Res.string.wct_show_channel_logo_in_info_panel), guide.showChannelLogos) { on ->
                    LiveTvPreferences.updateSettings { it.copy(showChannelLogos = on) }
                }
                Toggle(tx(Res.string.wct_show_playlist_name_in_info_panel), guide.showPlaylistInInfo) { on ->
                    LiveTvPreferences.updateSettings { it.copy(showPlaylistInInfo = on) }
                }
            }
            Toggle(tx(Res.string.wct_show_times_under_program_titles), guide.showProgramTimes) { on ->
                LiveTvPreferences.updateSettings { it.copy(showProgramTimes = on) }
            }
            Toggle(tx(Res.string.wct_outline_the_playing_channel), guide.markPlayingChannel) { on ->
                LiveTvPreferences.updateSettings { it.copy(markPlayingChannel = on) }
            }
        }
        if (LocalTvSurface.current == null) {
            WindowsMediaOptions(s, TvOption.Music, host)
            WindowsMediaOptions(s, TvOption.NuTube)
        }
        HorizontalDivider()
        Text(tx(Res.string.wct_this_pc_all_profiles), color = accent)
        Action("Home Assistant playback webhooks", hook)
    }
}

internal val musicSleepTimerChoices = listOf(0, 15, 30, 45, 60, 90)

@Composable internal fun MusicSleepTimerOptions() {
    val current by MediaDesk.current.collectAsState()
    val sleep by MediaDesk.sleepMinutes.collectAsState()
    Text(
        if (sleep > 0) tx(Res.string.wct_sleep_timer_x_min_left, sleep) else tx(Res.string.wct_sleep_timer),
        style = MaterialTheme.typography.titleMedium,
    )
    if (current == null) {
        Text(
            tx(Res.string.wct_start_playing_music_to_arm_the_sleep_tim),
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            musicSleepTimerChoices.forEach { minutes ->
                val label = if (minutes == 0) tx(Res.string.wct_off) else "${minutes}m"
                val selected = (minutes == 0 && sleep == 0) || (minutes > 0 && sleep == minutes)
                TvChoice(label, selected) { MediaDesk.setSleep(minutes) }
            }
        }
    }
}

@Composable internal fun MusicPreferences(s: DeskSettings) {
    HorizontalDivider()
    Text(tx(Res.string.wct_playback), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Text(tx(Res.string.wct_audio_quality), style = MaterialTheme.typography.titleMedium)
    Text(tx(Res.string.wct_preferred_stream_bitrate_for_online_yout), style = MaterialTheme.typography.bodySmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicAudioQuality.entries.forEach { quality ->
            TvChoice(quality.label, s.musicAudioQuality == quality) { s.changeMusicAudioQuality(quality) }
        }
    }
    Text(tx(Res.string.wct_track_transitions), style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0, 2, 4).forEach { seconds ->
            TvChoice(if (seconds == 0) tx(Res.string.wct_gapless) else tx(Res.string.wct_fade_x_s, seconds), s.fadeSeconds == seconds) {
                s.changeFadeSeconds(seconds)
            }
        }
    }
    Text(tx(Res.string.wct_server_streaming_quality), style = MaterialTheme.typography.titleMedium)
    Text(tx(Res.string.wct_applies_to_the_next_track_on_navidrome_s),
        style = MaterialTheme.typography.bodySmall)
    MusicStreamQuality.entries.chunked(2).forEach { choices ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { quality ->
                TvChoice(quality.label, s.streamQuality == quality) { s.changeStreamQuality(quality) }
            }
        }
    }
    Toggle(tx(Res.string.wct_play_the_next_local_track), s.autoplay) { s.change("autoplay", it) }
    HorizontalDivider()
    Text(tx(Res.string.wct_sound_timer), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Text(tx(Res.string.wct_equalizer), style = MaterialTheme.typography.titleMedium)
    MusicTone.entries.chunked(3).forEach { tones ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tones.forEach { tone ->
                TvChoice(tone.label, s.tone == tone) { s.changeTone(tone) }
            }
        }
    }
    Toggle(tx(Res.string.wct_skip_silence), s.skipSilence) { s.change("skip_silence", it) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tx(Res.string.wct_speed_x, s.speed), Modifier.weight(1f))
        Action("Slower") { s.changeSpeed((s.speed - 0.25f).coerceAtLeast(0.5f)) }
        Action("Faster") { s.changeSpeed((s.speed + 0.25f).coerceAtMost(2f)) }
    }
    MusicSleepTimerOptions()
    HorizontalDivider()
    WindowsMusicAddonOptions(s.id)
}

@Composable internal fun MusicTransport(
    titles: Map<String?, String>, queue: MusicPlaybackQueue?, skip: (Int, MusicEntry?) -> Unit,
    onNowPlaying: (() -> Unit)? = null,
) {
    val current by MediaDesk.current.collectAsState()
    val paused by MediaDesk.paused.collectAsState()
    val repeat by MediaDesk.repeatMode.collectAsState()
    val shown = current
    if (shown != null) {
        val progress by MediaDesk.progress.collectAsState()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titles[shown.path] ?: shown.title, Modifier.weight(1f), maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = Color.White)
            if (queue != null && onNowPlaying != null) {
                Action(stringResource(Res.string.windows_music_now_playing), onNowPlaying)
            }
            if (queue?.skipTarget(shown, -1, repeat) != null) {
                IconButton({ skip(-1, shown) }, Modifier.tvTarget("localPrevious")) {
                    Icon(Icons.Outlined.SkipPrevious, tx(Res.string.wct_previous_track))
                }
            }
            Action(if (paused) "Resume" else "Pause") { MediaDesk.paused.value = !paused }
            if (queue?.skipTarget(shown, 1, repeat) != null) {
                IconButton({ skip(1, shown) }, Modifier.tvTarget("localNext")) {
                    Icon(Icons.Outlined.SkipNext, tx(Res.string.wct_next_track))
                }
            }
            Action("Stop") { MediaDesk.stop() }
        }
        progress?.takeIf { it.item === shown }?.let { track ->
            key(track.item) { MediaSeek(track.position, track.duration) { MediaDesk.seek(track.item, it) } }
        }
    }
}

@Composable internal fun MusicOptions(s: DeskSettings) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MusicPreferences(s)
    }
}

@Composable internal fun MusicQueue(s: DeskSettings, titles: Map<String?, String>, play: (Int) -> Unit) {
    val current by MediaDesk.current.collectAsState()
    val queue by MediaDesk.queue.collectAsState()
    val playing = current?.file?.takeIf { queue?.profile == s.id && queue?.savedLocal == true }
    Column {
        Row {
            if (s.queue.isNotEmpty()) {
                Action("Shuffle") { s.replaceQueue(s.queue.shuffled()); play(0) }
                if (playing == null || s.queue.size > 1) {
                    Action(if (playing == null) "Clear" else "Clear upcoming") { s.clearQueue() }
                }
            }
        }
        Text(tx(Res.string.wct_local_queue_x_tracks, s.queue.size), color = accent)
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(s.queue, key = { _, file -> file.path }) { index, file ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(titles[file.path] ?: file.nameWithoutExtension, Modifier.weight(1f).clickable { play(index) }.padding(10.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playing == file) accent else Color.White)
                    if (playing != file) {
                        Action("Remove") { s.removeQueueFiles(setOf(file.path)) }
                    }
                }
            }
        }
    }
}

@Composable private fun Hooks(close: () -> Unit) {
    var config by remember { mutableStateOf(PlaybackHooks.load()) }
    var url by remember { mutableStateOf(config.url) }
    val o = config.options
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun save(value: HookConfig) {
        message = try {
            PlaybackHooks.save(value)
            config = PlaybackHooks.load()
            url = config.url
            if (url.isBlank()) tx(Res.string.wct_disconnected) else tx(Res.string.wct_saved_on_this_pc)
        } catch (_: Exception) { tx(Res.string.wct_could_not_save_check_the_url_and_file_pe) }
    }
    fun update(value: WebhookOptions) = save(HookConfig(config.url, value))
    PanelWindow(tx(Res.string.wct_playback_webhooks), close) {
        Text(tx(Res.string.wct_shares_titles_channels_chapters_and_view))
        OutlinedTextField(url, { url = it; message = "" }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), singleLine = true, label = { Text(tx(Res.string.wct_webhook_url)) })
        Row {
            Action("Save URL") {
                if (validWebhook(url.trim())) save(HookConfig(url.trim(), o))
                else message = tx(Res.string.wct_enter_https_or_a_private_lan_url)
            }
            if (config.url.isNotEmpty()) Action("Disconnect") { save(HookConfig("", WebhookOptions())) }
        }
        if (message.isNotBlank()) Text(message, color = accent)
        if (config.url.isNotBlank() && config.url == url) {
            Button(enabled = !busy, onClick = {
                val target = config
                busy = true
                scope.launch {
                    val ok = PlaybackHooks.test(target)
                    if (target.url == config.url) message = if (ok) tx(Res.string.wct_test_accepted) else tx(Res.string.wct_test_failed_check_the_receiver)
                    busy = false
                }
            }) { Text(tx(Res.string.wct_test_webhook)) }
            Toggle(tx(Res.string.wct_send_playback_events), o.enabled) { update(o.copy(enabled = it)) }
            Toggle(tx(Res.string.wct_movies), o.movies) { update(o.copy(movies = it)) }
            Toggle(tx(Res.string.wct_episodes), o.episodes) { update(o.copy(episodes = it)) }
            Toggle(tx(Res.string.wct_live_tv), o.live) { update(o.copy(live = it)) }
            Toggle(tx(Res.string.wct_chapters), o.chapters) { update(o.copy(chapters = it)) }
            Toggle(tx(Res.string.wct_credits), o.credits) { update(o.copy(credits = it)) }
            Toggle(tx(Res.string.wct_continuous_episodes), o.continuous) { update(o.copy(continuous = it)) }
        }
    }
}
