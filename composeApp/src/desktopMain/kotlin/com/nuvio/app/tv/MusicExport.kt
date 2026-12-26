/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import kotlinx.coroutines.*
import java.io.File

import com.nuvio.app.features.downloads.pickDesktopDownloadFolder
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import java.nio.file.Files
import java.nio.file.LinkOption
import java.io.IOException

// Windows counterpart to Nuvio One's MusicDriveUploader. The user can select a
// mounted Drive folder. Only explicitly confirmed copies go to the selected location.
internal data class MusicCopyProgress(
    val total: Int, val copied: Int = 0, val unchanged: Int = 0,
    val conflicts: Int = 0, val failed: Int = 0, val cancelled: Boolean = false
) {
    val done get() = copied + unchanged + conflicts + failed
}

internal suspend fun copyMusic(
    songs: List<LibraryTrack>, folder: File, update: (MusicCopyProgress) -> Unit = {}
): MusicCopyProgress = withContext(Dispatchers.IO) {
    val base = folder.toPath().toRealPath()
    val target = base.resolve("Nuvio Music")
    if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(target)
    require(Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS) && target.toRealPath() == target)
    var result = MusicCopyProgress(songs.size)
    val buffer = ByteArray(128 * 1024)
    for (song in songs) {
        ensureActive()
        try {
            val source = listOfNotNull(song.copy, song.source).asSequence().map(::File)
                .firstOrNull { supportedAudio(it) && Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
                ?: throw IOException()
            val title = listOf(song.artist, song.title).filter { it.isNotBlank() }.joinToString(" - ")
                .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").take(100).trim().trimEnd('.')
            val name = "Track " + mediaProfile(song.id, 0).take(10) + " - " + title + "." + source.extension
            val dest = target.resolve(name)
            if (Files.exists(dest, LinkOption.NOFOLLOW_LINKS)) {
                result = if (Files.isRegularFile(dest, LinkOption.NOFOLLOW_LINKS) &&
                    source.length() == Files.size(dest) && Files.mismatch(source.toPath(), dest) == -1L)
                    result.copy(unchanged = result.unchanged + 1)
                else result.copy(conflicts = result.conflicts + 1)
            } else {
                val part = Files.createTempFile(target, ".copy-", ".part")
                try {
                    val size = source.length()
                    source.inputStream().use { input ->
                        Files.newOutputStream(part).use { output ->
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count == -1) break
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    ensureActive()
                    if (size <= 0 || size != Files.size(part) || size != source.length()) throw IOException()
                    Files.move(part, dest)
                    result = result.copy(copied = result.copied + 1)
                } finally { Files.deleteIfExists(part) }
            }
        } catch (_: IOException) { result = result.copy(failed = result.failed + 1) }
        update(result)
    }
    result
}

@Composable internal fun MusicCopyOptions(lib: MusicLibrary) {
    val scope = rememberCoroutineScope()
    var target by remember(lib) { mutableStateOf<File?>(null) }
    val shelf by lib.shelf.collectAsState()
    val progress by lib.export.collectAsState()
    val active by lib.exporting.collectAsState()
    Text(tx(Res.string.wct_copy_music), style = MaterialTheme.typography.titleMedium)
    Text(tx(Res.string.wct_choose_a_local_folder_or_your_mounted_go))
    if (active) TvChoice(tx(Res.string.wct_cancel_copy), false) { lib.cancelExport() }
    else if (shelf.tracks.isNotEmpty()) TvChoice(tx(Res.string.wct_choose_destination), false, Icons.Outlined.Folder) {
        scope.launch {
            pickDesktopDownloadFolder(null, tx(Res.string.wct_folder_picker_unavailable)).onSuccess { target = it }
                .onFailure { lib.problem.value = tx(Res.string.wct_could_not_open_the_folder_picker) }
        }
    } else Text(tx(Res.string.wct_add_or_download_music_first))
    progress?.let {
        Text((if (it.cancelled) tx(Res.string.wct_stopped) + "   ·   " else "") + it.done + " / " + it.total +
            "   ·   " + tx(Res.string.wct_x_copied, it.copied) + "   ·   " + tx(Res.string.wct_x_unchanged, it.unchanged) + "   ·   " +
            tx(Res.string.wct_x_conflicts, it.conflicts) + "   ·   " + tx(Res.string.wct_x_failed, it.failed))
    }
    target?.let { folder ->
        val tracks = remember(folder) { shelf.tracks.values.filter { it.path != null } }
        val focus = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(tx(Res.string.wct_copy_x_tracks, tracks.size)) },
            text = { Text(tx(Res.string.wct_copy_local_and_downloaded_audio_to_x_a_c, File(folder, "Nuvio Music").path)) },
            dismissButton = { TextButton({ target = null }, Modifier.focusRequester(focus)) { Text(tx(Res.string.wct_cancel)) } },
            confirmButton = { TextButton({ target = null; lib.exportTo(tracks, folder) }) { Text(tx(Res.string.wct_copy)) } }
        )
        LaunchedEffect(focus) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    }
}
