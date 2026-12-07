package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.player.desktop.DesktopHostOs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

internal actual object OfflineRecordings {
    actual val available: Boolean get() = DesktopHostOs.current == DesktopHostOs.WINDOWS
    private val store by lazy {
        OfflineRecordingStore(
            root = { DesktopStorage.rootDir.resolve("offline-network-recordings").toFile() },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            configuredFolder = { NetworkFolderConfig.fromJson(LiveTvPreferences.currentNetworkFolderJson()) },
            copyMedia = OfflineRecordingCopy.Companion::copy,
        )
    }

    actual val state: StateFlow<OfflineRecordingState> get() = store.state
    actual fun start() { if (available) store.start() }
    actual fun save(key: OfflineRecordingKey, recording: LiveTvRecording) { if (available) store.save(key, recording) }
    actual fun cancel(key: OfflineRecordingKey) { if (available) store.cancel(key) }
    actual fun remove(key: OfflineRecordingKey) { if (available) store.remove(key) }
}
