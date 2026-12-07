package com.nuvio.app.core.ui

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.SwingUtilities
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Native Windows file picker. It stays on the AWT event thread while I/O runs elsewhere. */
internal suspend fun pickDesktopFile(title: String, suggestedName: String? = null): File? =
    suspendCancellableCoroutine { continuation ->
        SwingUtilities.invokeLater {
            if (!continuation.isActive) return@invokeLater
            val parent = Frame.getFrames().firstOrNull { it.isActive }
            val mode = if (suggestedName == null) FileDialog.LOAD else FileDialog.SAVE
            val result = FileDialog(parent, title, mode).let { dialog ->
                try {
                    if (suggestedName != null) dialog.file = suggestedName
                    dialog.isVisible = true
                    dialog.files.firstOrNull()
                } finally {
                    dialog.dispose()
                }
            }
            if (continuation.isActive) continuation.resume(result)
        }
    }
