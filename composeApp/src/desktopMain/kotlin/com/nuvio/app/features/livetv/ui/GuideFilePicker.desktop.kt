package com.nuvio.app.features.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.nuvio.app.core.ui.pickDesktopFile
import com.nuvio.app.features.livetv.data.GuideFiles
import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberGuideFilePicker(onResult: (Result<String?>) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(onResult)
    return {
        scope.launch {
            val file = pickDesktopFile("Open an XMLTV guide")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    file?.inputStream()?.use { input ->
                        val id = UUID.randomUUID().toString().replace("-", "").take(24)
                        check(LiveTvFiles.storeGuideFile(input, LiveTvDirs.EPG, GuideFiles.pendingName(id), GuideFiles.MAX_BYTES)) {
                            "The file is not an XMLTV guide or could not be read"
                        }
                        GuideFiles.SCHEME + id
                    }
                }
            }
            latest.value(result)
        }
    }
}
