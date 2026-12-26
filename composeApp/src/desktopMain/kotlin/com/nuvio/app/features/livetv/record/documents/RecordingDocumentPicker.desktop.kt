/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record.documents

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.runtime.*
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.record.DesktopRecordingFolders
import java.awt.KeyboardFocusManager
import javax.swing.JFileChooser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberRecordingDocumentPicker(
    expectedProfile: Int,
    onChosen: (RecordingDocumentChoice) -> Unit,
): RecordingDocumentPicker? {
    val scope = rememberCoroutineScope()
    val chosen by rememberUpdatedState(onChosen)
    return remember(expectedProfile) {
        object : RecordingDocumentPicker {
            override var busy by mutableStateOf(false)
            override fun launch(reconnectId: String?) {
                if (busy || LiveTvPreferences.activeProfile.value != expectedProfile) return
                busy = true
                scope.launch {
                    try {
                        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
                        val picker = JFileChooser().apply {
                            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                            dialogTitle = tx(Res.string.wct_choose_where_to_create_the_nuvio_recordi)
                        }
                        if (picker.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) return@launch
                        if (LiveTvPreferences.activeProfile.value != expectedProfile) return@launch
                        val folder = picker.selectedFile
                        val entry = withContext(Dispatchers.IO) { DesktopRecordingFolders.register(folder) }
                        if (LiveTvPreferences.activeProfile.value == expectedProfile) {
                            chosen(RecordingDocumentChoice(entry.id, entry.label, true, entry.freeBytes, null, 0))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        NuvioToastController.show(tx(Res.string.wct_cannot_save_recordings_here_choose_anoth))
                    } finally { busy = false }
                }
            }
        }
    }
}
