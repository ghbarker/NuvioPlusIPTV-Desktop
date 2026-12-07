package com.nuvio.app.features.livetv.ui

import com.nuvio.app.core.diagnostics.DesktopCrashReports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual object CrashReportPlatform {
    actual val supported: Boolean get() = DesktopCrashReports.supported
    actual suspend fun load(): String? = withContext(Dispatchers.IO) { DesktopCrashReports.load() }
}
