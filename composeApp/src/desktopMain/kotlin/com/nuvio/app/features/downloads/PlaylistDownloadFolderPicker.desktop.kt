package com.nuvio.app.features.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.playlist_download_folder_denied
import nuvio.composeapp.generated.resources.playlist_download_picker_failed
import org.jetbrains.compose.resources.stringResource
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlin.coroutines.resume

private val folderChanges = kotlinx.coroutines.flow.MutableStateFlow(0L)

internal fun resetPlaylistDownloadFolder(profile: Int) {
    if (profile != ProfileRepository.activeProfileId) return
    DesktopStorage.store("playlist_download_folders").removeAll(listOf("uri_$profile", "label_$profile"))
    folderChanges.value++
}

internal fun playlistDownloadFolder(profileId: Int): DownloadFolder? {
    val store = DesktopStorage.store("playlist_download_folders")
    val uri = store.rawGet("uri_$profileId") ?: return null
    return DownloadFolder(uri, store.rawGet("label_$profileId") ?: return null)
}

@Composable
internal actual fun rememberPlaylistDownloadFolderPicker(
    profileId: Int,
    onResult: (DownloadFolder?) -> Unit,
): PlaylistDownloadFolderPicker? {
    val store = remember { DesktopStorage.store("playlist_download_folders") }
    val revision by folderChanges.collectAsState()
    val folder = remember(profileId, revision) { playlistDownloadFolder(profileId) }
    var choosing by remember(profileId) { mutableStateOf(false) }
    val callback by rememberUpdatedState(onResult)
    val scope = rememberCoroutineScope()
    val denied = stringResource(Res.string.playlist_download_folder_denied)
    val pickerFailed = stringResource(Res.string.playlist_download_picker_failed)

    return PlaylistDownloadFolderPicker(folder) {
        if (!choosing) {
            choosing = true
            scope.launch {
                try {
                    val choice = pickDesktopDownloadFolder(folder, pickerFailed)
                    if (profileId != ProfileRepository.activeProfileId) return@launch
                    val selected = choice.getOrNull()?.let { file ->
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val path = file.toPath().toRealPath()
                                if (!Files.isDirectory(path) || !Files.isWritable(path)) return@runCatching null
                                DownloadFolder(path.toUri().toString(), path.fileName?.toString() ?: path.toString()).also { selected ->
                                    store.updateRaw(guard = { check(profileId == ProfileRepository.activeProfileId) }) { values ->
                                        values["uri_$profileId"] = selected.treeUri
                                        values["label_$profileId"] = selected.label
                                    }
                                }
                            }.getOrNull()
                        }
                    }
                    if (profileId != ProfileRepository.activeProfileId) return@launch
                    when {
                        choice.isFailure -> NuvioToastController.show(pickerFailed)
                        choice.getOrNull() != null && selected == null -> NuvioToastController.show(denied)
                        selected != null -> folderChanges.value++
                    }
                    callback(selected)
                } finally {
                    choosing = false
                }
            }
        }
    }
}

internal suspend fun pickDesktopDownloadFolder(current: DownloadFolder?, failureText: String): Result<File?> =
    suspendCancellableCoroutine { continuation ->
        SwingUtilities.invokeLater {
            if (!continuation.isActive) return@invokeLater
            val result = runCatching {
                JFileChooser(current?.let { writableDesktopDownloadFolder(it)?.toFile() }).apply {
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    isAcceptAllFileFilterUsed = false
                }.let { picker ->
                    val parent = Frame.getFrames().firstOrNull { it.isActive }
                    when (picker.showOpenDialog(parent)) {
                        JFileChooser.APPROVE_OPTION -> picker.selectedFile
                        JFileChooser.CANCEL_OPTION -> null
                        else -> error(failureText)
                    }
                }
            }
            if (continuation.isActive) continuation.resume(result)
        }
    }
