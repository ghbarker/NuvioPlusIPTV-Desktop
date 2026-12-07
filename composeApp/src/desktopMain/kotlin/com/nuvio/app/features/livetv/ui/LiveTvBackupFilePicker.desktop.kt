package com.nuvio.app.features.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.nuvio.app.core.ui.pickDesktopFile
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberLiveTvBackupImporter(onResult: (Result<String?>) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val result = rememberUpdatedState(onResult)
    return {
        scope.launch {
            val file = pickDesktopFile("Open Live TV backup")
            val data = withContext(Dispatchers.IO) {
                runCatching {
                    file?.inputStream()?.use { input ->
                        val bytes = input.readNBytes(MAX_BACKUP_FILE_BYTES + 1)
                        require(bytes.size <= MAX_BACKUP_FILE_BYTES) { "This backup is too large" }
                        bytes.decodeToString(throwOnInvalidSequence = true)
                    }
                }
            }
            result.value(data)
        }
    }
}

@Composable
internal actual fun rememberLiveTvBackupExporter(text: () -> String, onResult: (Result<Boolean>) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val source = rememberUpdatedState(text)
    val result = rememberUpdatedState(onResult)
    return {
        scope.launch {
            val file = pickDesktopFile("Save Live TV backup", "Nuvio Live TV backup.json")
            val value = if (file == null) Result.success(false) else withContext(Dispatchers.IO) {
                runCatching { writeDesktopExport(file, source.value()); true }
            }
            result.value(value)
        }
    }
}

internal fun writeDesktopExport(file: File, text: String) {
    val target = file.toPath().toAbsolutePath()
    val temp = Files.createTempFile(target.parent, "nuvio-export-", ".tmp")
    try {
        Files.writeString(temp, text)
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}
