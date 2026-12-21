/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.storage.DesktopJnaBootstrap
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.data.EpgStore
import com.nuvio.app.features.livetv.data.WindowsLiveTvPreferences
import com.nuvio.app.features.livetv.db.StoreContext
import com.nuvio.app.features.menubar.DesktopMenuBarMode
import com.nuvio.app.features.notifications.DesktopAlerts
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** A scheduled start owns the ordinary instance lock. Opening Nuvio while it
 * records promotes this same process to the full UI without reopening a stream. */
internal object WindowsRecordingSession {
    fun awaitOpen(arrivals: ReceiveChannel<Array<String>>): Array<String>? {
        DesktopJnaBootstrap.configure()
        WindowsLiveTvPreferences.initialize()
        ProfileRepository.loadCachedProfiles()
        EpgStore.initialize(StoreContext(DesktopStorage.rootDir.resolve("databases")))
        val shutdown = Thread(DesktopMenuBarMode::stopRecordingsForShutdown, "Nuvio scheduled recording shutdown")
        Runtime.getRuntime().addShutdownHook(shutdown)
        try {
            // Do not start the Home page, playlist refresh or cloud sync for an alarm.
            LiveTvRecordingScheduler.start()
            return runBlocking {
                LiveTvRecordingScheduler.awaitDesktopAlarmsReady()
                RecordingPlatform.start(onlyRecordings = true)
                var idleSince = 0L
                while (true) {
                    val next = RecordingPlatform.nextRecording()
                    val pending = next != null && !RecordingPlatform.scheduledOutsideApp()
                    // Check in hand-off order. A due alarm becomes a starting job,
                    // then a writer, then optionally file processing or network work.
                    val busy = pending || RecordingPlatform.startingAlarms.value > 0 ||
                        LiveTvRecorder.recordings.value.any { it.isRecording } ||
                        LiveTvRecorder.writerCount.value > 0 || NetworkUploads.busy ||
                        RecordingOptimization.state.value.values.any { it.phase == "CONVERTING" } ||
                        RecordingCommercialDetection.state.value.phase == "SCANNING"
                    if (busy) idleSince = 0L
                    else if (idleSince == 0L) idleSince = System.nanoTime()
                    else if (System.nanoTime() - idleSince >= 10_000_000_000L) break
                    val request = withTimeoutOrNull(500) { arrivals.receive() }
                    if (request != null) return@runBlocking request
                }
                RecordingPlatform.stopAlarms()
                WindowsPlaybackVpn.shutdown()
                DesktopAlerts.shutdown()
                null
            }
        } finally {
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdown) }
        }
    }
}
