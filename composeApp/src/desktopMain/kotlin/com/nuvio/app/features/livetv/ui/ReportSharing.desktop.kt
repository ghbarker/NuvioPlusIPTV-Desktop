package com.nuvio.app.features.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.nuvio.app.core.ui.pickDesktopFile
import com.nuvio.app.features.livetv.model.LiveTvLoadReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberReportSharer(): ((title: String, text: String) -> Unit)? {
    val scope = rememberCoroutineScope()
    return { title, text ->
        scope.launch {
            val name = title.replace(Regex("[^a-zA-Z0-9 _-]"), "_").take(100)
            val file = pickDesktopFile("Save report", "$name.txt")
            if (file != null) withContext(Dispatchers.IO) {
                runCatching { writeDesktopExport(file, text) }
                    .onFailure { LiveTvLoadReport.add("Could not save the report to the selected folder.") }
            }
        }
    }
}
