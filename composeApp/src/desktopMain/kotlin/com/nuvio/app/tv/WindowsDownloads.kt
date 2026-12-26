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
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import kotlinx.coroutines.*
import java.io.File

import com.nuvio.app.features.downloads.*
import com.nuvio.app.tv.music.MusicAudioQuality
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

internal class WindowsDownloads(val settings: DeskSettings, val library: MusicLibrary?) : TvDownloads {
    override val hasMusic get() = library != null

    @Composable override fun Options() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val picker = rememberPlaylistDownloadFolderPicker(settings.profile) {}
            Text(tx(Res.string.wct_movies_shows), style = MaterialTheme.typography.titleLarge)
            Text(tx(Res.string.wct_choose_where_to_save_new_direct_download))
            if (picker != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvChoice(picker.folder?.label ?: tx(Res.string.wct_choose_folder), false, Icons.Outlined.Folder, click = picker.choose)
                    if (picker.folder != null) TvChoice(tx(Res.string.wct_reset_folder), false) {
                        resetPlaylistDownloadFolder(settings.profile)
                    }
                }
            }
            library?.let { MusicDestination(it, settings) }
        }
    }

    fun chooseMusic() {
        val picker = JFileChooser().apply {
            isMultiSelectionEnabled = true
            fileFilter = FileNameExtensionFilter(tx(Res.string.wct_music), "mp3", "wav", "flac", "aac", "ogg", "opus", "m4a", "wma", "aiff")
        }
        if (picker.showOpenDialog(java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow) == JFileChooser.APPROVE_OPTION) {
            val files = picker.selectedFiles.filter(::supportedAudio)
            library?.add(files)
            settings.replaceQueue(settings.queue + files)
            MediaDesk.updateSavedQueue(settings.id, settings.queue)
        }
    }

    private fun playStream(source: MusicSource, list: List<ServerTrack>, index: Int) {
        playEntries(list.map { MusicEntry(source, it) }, index)
    }

    private fun playEntries(entries: List<MusicEntry>, index: Int, savedLocal: Boolean = false) {
        val lib = library ?: return
        val item = entries.getOrNull(index) ?: return
        val source = item.source
        if (!lib.owns(source)) return
        WindowsTv.stopPreview()
        MediaDesk.playEntries(entries, index, settings.autoplay, settings.speed, settings.skipSilence,
            tone = settings.tone, profile = settings.id, savedLocal = savedLocal, lastFm = lib.lastFm, quality = settings.streamQuality,
            fadeSeconds = settings.fadeSeconds, audioQuality = settings.musicAudioQuality, onlineAddonProfile = settings.id,
            started = { it.file?.let(lib::played) })
    }

    private fun play(index: Int) {
        WindowsTv.stopPreview()
        MediaDesk.play(settings.queue, index, settings.autoplay, settings.speed, settings.skipSilence,
            tone = settings.tone, profile = settings.id, lastFm = library?.lastFm, quality = settings.streamQuality,
            fadeSeconds = settings.fadeSeconds, started = { library?.played(it) })
    }

    fun playQueued(item: MusicEntry) = playQueued(item, expectedCurrent = null)

    private fun playQueued(item: MusicEntry, expectedCurrent: MusicEntry?) {
        val lib = library ?: return
        val source = item.source
        if (!lib.owns(source)) return
        WindowsTv.stopPreview()
        MediaDesk.playQueued(settings.id, item, expectedCurrent)
    }

    fun skip(direction: Int, from: MusicEntry? = MediaDesk.current.value) {
        val queue = MediaDesk.queue.value?.takeIf { it.profile == settings.id } ?: return
        val target = queue.skipTarget(from, direction, MediaDesk.repeatMode.value) ?: return
        playQueued(target, expectedCurrent = from)
    }

    fun moveQueueItem(item: MusicEntry, direction: Int) {
        MediaDesk.moveQueueItem(settings.id, item, direction)?.let(settings::replaceQueue)
    }

    fun applyMix(queue: MusicPlaybackQueue, item: MusicEntry, mix: List<MusicEntry>) {
        val lib = library ?: return
        if (queue.profile != settings.id) return
        if (!lib.owns(item.source)) return
        MediaDesk.applyMusicMix(queue, item, mix)?.let(settings::replaceQueue)
    }

    private fun enqueue(track: LibraryTrack, playNext: Boolean) {
        val file = track.path?.let(::File)?.takeIf(::supportedAudio) ?: return
        MediaDesk.enqueueMusicFile(settings.id, settings.queue, file, playNext)?.let(settings::replaceQueue)
    }

    fun removeQueueItem(item: MusicEntry) {
        val queue = MediaDesk.queue.value?.takeIf { it.profile == settings.id } ?: return
        if (item !in queue.entries) return
        if (queue.savedLocal) item.path?.let { settings.removeQueueFiles(setOf(it)) }
        else MediaDesk.removeQueueItem(settings.id, item)
    }

    fun clearUpcoming() {
        val queue = MediaDesk.queue.value?.takeIf { it.profile == settings.id } ?: return
        if (queue.savedLocal) settings.clearQueue() else MediaDesk.clearQueue(settings.id)
    }

    private fun playTracks(tracks: List<LibraryTrack>, index: Int) {
        val files = tracks.mapNotNull { it.path?.let(::File) }.filter(::supportedAudio)
        val first = tracks.getOrNull(index)?.path?.let(::File) ?: return
        if (first !in files) return
        settings.replaceQueue(if (files.indexOf(first) >= 2000) files.drop(files.indexOf(first)) else files)
        play(settings.queue.indexOf(first))
    }

    @Composable override fun Songs() {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) { Library(downloadsOnly = true) }
    }

    @Composable fun Integrations() {
        val lib = library ?: return
        TvChoice(tx(Res.string.wct_add_local_files), selected = false, Icons.Outlined.LibraryMusic, click = ::chooseMusic)
        WindowsMusicIntegrations(settings.id, lib, ::playTracks, ::playStream)
    }

    @Composable fun Library(downloadsOnly: Boolean = false, onNowPlaying: (() -> Unit)? = null) {
        val lib = library ?: return
        val shelf by lib.shelf.collectAsState()
        val titles = remember(shelf.tracks) {
            buildMap<String?, String> {
                for (song in shelf.tracks.values) {
                    song.source?.let { put(it, song.title) }
                    song.copy?.let { put(it, song.title) }
                }
            }
        }
        val current by MediaDesk.current.collectAsState()
        val active by MediaDesk.queue.collectAsState()
        val ownedQueue = active?.takeIf { it.profile == settings.id }
        MusicTransport(titles, ownedQueue, onNowPlaying = onNowPlaying, skip = ::skip)
        LibraryMessage(lib)
        MusicBrowser(lib, downloadsOnly, ::playTracks, ::playStream, ::enqueue,
            queue = {
                if (ownedQueue != null) {
                    Column {
                        Row {
                            if (ownedQueue.entries.size > 1 || ownedQueue.shuffled) {
                                TvChoice(tx(Res.string.wct_shuffle), ownedQueue.shuffled, Icons.Outlined.Shuffle) {
                                    MediaDesk.toggleShuffle(settings.id)
                                }
                            }
                            if (ownedQueue.entries.size > 1) {
                                TextButton(::clearUpcoming) { Text(tx(Res.string.wct_clear_upcoming)) }
                            }
                        }
                        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(ownedQueue.entries, key = { it }) { row ->
                                val playing = current === row
                                MusicLine(titles[row.path] ?: row.title, row.remote?.song?.byline.orEmpty(), playing, { playQueued(row) }) {
                                    if (!playing) {
                                        TextButton({ removeQueueItem(row) }) { Text(tx(Res.string.wct_remove)) }
                                    }
                                }
                            }
                        }
                    }
                } else MusicQueue(settings, titles, ::play)
            },
            options = { MusicOptions(settings) },
            remove = { songs ->
                lib.removeCopies(songs, onRemoved = settings::removeQueueFiles)
            })
    }
}

@Composable internal fun LibraryMessage(lib: MusicLibrary) {
    val message by lib.problem.collectAsState()
    message?.let { text ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton({ lib.problem.value = null }) { Text(tx(Res.string.wct_dismiss)) }
        }
    }
}

@Composable internal fun MusicDestination(lib: MusicLibrary, settings: DeskSettings? = null) {
    val shelf by lib.shelf.collectAsState()
    val scope = rememberCoroutineScope()
    HorizontalDivider()
    Text(tx(Res.string.wct_music), style = MaterialTheme.typography.titleLarge)
    Text(shelf.folder ?: tx(Res.string.wct_default_music_folder_on_this_pc), style = MaterialTheme.typography.bodyMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvChoice(tx(Res.string.wct_choose_folder), false, Icons.Outlined.Folder) {
            scope.launch {
                val current = shelf.folder?.let { DownloadFolder(File(it).toURI().toString(), it) }
                pickDesktopDownloadFolder(current, tx(Res.string.wct_folder_picker_unavailable)).onSuccess {
                    if (it != null) lib.destination(it)
                }.onFailure { lib.problem.value = tx(Res.string.wct_could_not_open_the_folder_picker) }
            }
        }
        if (shelf.folder != null) TvChoice(tx(Res.string.wct_use_default), false) { lib.destination(null) }
    }
    if (settings != null) {
        Text(tx(Res.string.wct_online_music_download_quality), style = MaterialTheme.typography.titleMedium)
        Text(tx(Res.string.wct_audio_bitrate_used_when_saving_tracks_fr))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MusicAudioQuality.entries.forEach { quality ->
                TvChoice(shown(quality.label), settings.musicDownloadQuality == quality) {
                    settings.changeMusicDownloadQuality(quality)
                }
            }
        }
        Toggle(tx(Res.string.wct_wi_fi_unmetered_downloads_only), settings.musicWifiOnlyDownloads) {
            settings.changeMusicWifiOnlyDownloads(it)
        }
    }
    MusicCopyOptions(lib)
    Text(tx(Res.string.wct_navidrome_download_quality), style = MaterialTheme.typography.titleMedium)
    Text(tx(Res.string.wct_new_navidrome_downloads_use_the_selected))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicQuality.entries.forEach { entry ->
            TvChoice(shown(entry.label), entry == shelf.quality) { lib.quality(entry) }
        }
    }
    LibraryMessage(lib)
}
