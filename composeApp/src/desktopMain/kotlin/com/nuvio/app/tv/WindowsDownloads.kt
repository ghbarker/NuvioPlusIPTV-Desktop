/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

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
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

internal class WindowsDownloads(val settings: DeskSettings, val library: MusicLibrary?) : TvDownloads {
    override val hasMusic get() = library != null

    @Composable override fun Options() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val picker = rememberPlaylistDownloadFolderPicker(settings.profile) {}
            Text("Movies & shows", style = MaterialTheme.typography.titleLarge)
            Text("Choose where to save new direct downloads and On Demand titles. Existing files stay where they are.")
            if (picker != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvChoice(picker.folder?.label ?: "Choose folder", false, Icons.Outlined.Folder, click = picker.choose)
                    if (picker.folder != null) TvChoice("Reset folder", false) {
                        resetPlaylistDownloadFolder(settings.profile)
                    }
                }
            }
            library?.let { MusicDestination(it) }
        }
    }

    fun chooseMusic() {
        val picker = JFileChooser().apply {
            isMultiSelectionEnabled = true
            fileFilter = FileNameExtensionFilter("Music", "mp3", "wav", "flac", "aac", "ogg", "opus", "m4a", "wma", "aiff")
        }
        if (picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            val files = picker.selectedFiles.filter(::supportedAudio)
            library?.add(files)
            settings.replaceQueue(settings.queue + files)
        }
    }

    private fun playStream(source: MusicSource, list: List<ServerTrack>, index: Int) {
        stream(index, list.mapIndexed { position, track -> MusicEntry(source, track, position) })
    }

    private fun stream(index: Int, streaming: List<MusicEntry> = MediaDesk.streaming.value) {
        val lib = library ?: return
        val source = streaming.getOrNull(index)?.source ?: return
        if (source !== lib.server.value && source !== lib.dav.value) return
        WindowsTv.stopPreview()
        MediaDesk.playEntries(streaming, index, settings.autoplay, settings.speed, settings.skipSilence,
            tone = settings.tone)
    }

    private fun play(index: Int) {
        WindowsTv.stopPreview()
        MediaDesk.play(settings.queue, index, settings.autoplay, settings.speed, settings.skipSilence,
            tone = settings.tone, started = { library?.played(it) })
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

    @Composable fun Library(downloadsOnly: Boolean = false) {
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
        val streaming by MediaDesk.streaming.collectAsState()
        MusicTransport(settings, titles, streaming.size) { index ->
            if (current?.source == null) play(index) else stream(index)
        }
        LibraryMessage(lib)
        MusicBrowser(lib, downloadsOnly, ::playTracks, ::playStream,
            queue = {
                if (current?.source != null && streaming.isNotEmpty()) {
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(streaming) { index, row ->
                            MusicLine(row.title, row.remote?.song?.byline.orEmpty(), current === row, { stream(index) })
                        }
                    }
                } else MusicQueue(settings, titles, ::play)
            },
            options = { MusicOptions(settings) },
            remove = { songs ->
                lib.removeCopies(songs, onRemoved = { removed ->
                    settings.replaceQueue(settings.queue.filter { it.path !in removed })
                })
            })
    }
}

@Composable internal fun LibraryMessage(lib: MusicLibrary) {
    val message by lib.problem.collectAsState()
    message?.let { text ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton({ lib.problem.value = null }) { Text("Dismiss") }
        }
    }
}

@Composable internal fun MusicDestination(lib: MusicLibrary) {
    val shelf by lib.shelf.collectAsState()
    val scope = rememberCoroutineScope()
    HorizontalDivider()
    Text("Music", style = MaterialTheme.typography.titleLarge)
    Text(shelf.folder ?: "Default music folder on this PC", style = MaterialTheme.typography.bodyMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvChoice("Choose folder", false, Icons.Outlined.Folder) {
            scope.launch {
                val current = shelf.folder?.let { DownloadFolder(File(it).toURI().toString(), it) }
                pickDesktopDownloadFolder(current, "Folder picker unavailable").onSuccess {
                    if (it != null) lib.destination(it)
                }.onFailure { lib.problem.value = "Could not open the folder picker." }
            }
        }
        if (shelf.folder != null) TvChoice("Use default", false) { lib.destination(null) }
    }
    MusicCopyOptions(lib)
    Text("Download quality", style = MaterialTheme.typography.titleMedium)
    Text("New Navidrome downloads use the selected quality if the server supports conversion. Local copies keep the original format.")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicQuality.entries.forEach { entry ->
            TvChoice(entry.label, entry == shelf.quality) { lib.quality(entry) }
        }
    }
    LibraryMessage(lib)
}
