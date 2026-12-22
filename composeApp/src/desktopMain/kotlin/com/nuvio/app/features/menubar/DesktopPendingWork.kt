// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/menubar/DesktopPendingWork.kt
package com.nuvio.app.features.menubar

import com.nuvio.app.features.livetv.record.RecordingMoves
import com.nuvio.app.features.livetv.record.NetworkUploads
import com.nuvio.app.features.livetv.record.RecordingCommercialDetection
import com.nuvio.app.features.livetv.record.RecordingOptimization
import kotlinx.coroutines.flow.distinctUntilChanged
import com.nuvio.app.features.livetv.LiveTvAlarms
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.record.LiveTvRecorder
import com.nuvio.app.features.livetv.record.LiveTvRecordingScheduler
import com.nuvio.app.features.livetv.record.RecordingPlatform
import com.nuvio.app.features.livetv.reminders.LiveTvReminders
import com.nuvio.app.features.livetv.sports.SportsLiveWatch
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.clockText
import com.nuvio.app.tv.WindowsMusicTransferTray
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.delay

/**
 * Reads what Live TV still has to do from the existing state: the recorder's active recordings
 * and writers, the desktop alarm queue (scheduled recordings, guide reminders, game reminders and
 * kick-off score alerts all go through it), and followed games on now.
 */
internal object DesktopPendingWork {
    private const val TICK_MS = 15_000L

    fun read(nowMs: Long = LiveTvClock.nowMs()): PendingWork {
        val music = WindowsMusicTransferTray.work()
        return PendingWork(
            // Follow ownership in handoff order so a retiring alarm cannot hide a new writer.
            upcoming = RecordingPlatform.queuedAlarms.value.map { (id, at) -> describe(id, at) },
            starting = RecordingPlatform.startingAlarms.value,
            recordings = LiveTvRecorder.recordings.value.filter { it.isRecording }.map {
                ActiveRecording(it.id, it.title, it.channelName, it.stopAtMs)
            },
            writers = LiveTvRecorder.writerCount.value,
            movingRecordings = RecordingMoves.busy,
            // Paused work and a failed network copy must not pin a hidden app forever.
            converting = RecordingOptimization.state.value.values.any { it.phase == "CONVERTING" },
            scanning = RecordingCommercialDetection.state.value.phase == "SCANNING",
            uploading = NetworkUploads.busy,
            musicTransfers = music.active,
            keepMusicTransfers = music.keepInTray,
            liveGames = runCatching {
                SportsLiveWatch.games(SportsRepository.events.value, SportsRepository.follows.value, SportsRepository.settings.value, nowMs).size
            }.getOrDefault(0),
        )
    }

    /** Re-reads on every recorder or alarm change, and now and then for the clock-driven parts (games). */
    fun changes(): Flow<PendingWork> = combine(
        LiveTvRecorder.recordings,
        LiveTvRecorder.writerCount,
        RecordingPlatform.queuedAlarms,
        combine(RecordingMoves.state, RecordingPlatform.startingAlarms, NetworkUploads.state,
            RecordingOptimization.state, RecordingCommercialDetection.state) { move, starting, upload, conversions, scan ->
            listOf(move.active, starting > 0, upload.copyingId != null,
                conversions.values.any { it.phase == "CONVERTING" }, scan.phase == "SCANNING")
        }.distinctUntilChanged(),
        combine(flow { while (true) { emit(Unit); delay(TICK_MS) } }, WindowsMusicTransferTray.changes()) { _, _ -> Unit },
    ) { _, _, _, _, _ -> read() }

    fun time(ms: Long): String = runCatching { clockText(ms) }.getOrElse {
        java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0).toString()
    }

    private fun describe(id: String, at: Long): UpcomingItem = when {
        id.startsWith(LiveTvAlarms.SPORTS) -> sportsTitle(id.removePrefix(LiveTvAlarms.SPORTS)).let { (title, start) ->
            UpcomingItem(UpcomingItem.Kind.SPORTS_REMINDER, title, null, start ?: at)
        }
        id.startsWith(LiveTvAlarms.LIVE) -> sportsTitle(id.removePrefix(LiveTvAlarms.LIVE)).let { (title, start) ->
            UpcomingItem(UpcomingItem.Kind.SCORE_ALERTS, title, null, start ?: at)
        }
        id.startsWith(LiveTvAlarms.REMINDER) -> {
            val raw = id.removePrefix(LiveTvAlarms.REMINDER)
            val parsed = LiveTvReminders.parseId(raw)
            val r = parsed?.let { (key, start) ->
                runCatching { LiveTvPreferences.currentUserState().reminders }.getOrNull()
                    ?.firstOrNull { it.channelKey == key && it.startMs == start }
            }
            UpcomingItem(UpcomingItem.Kind.REMINDER, r?.title ?: "Show reminder", r?.channelName, r?.startMs ?: parsed?.second ?: at)
        }
        else -> {
            val s = LiveTvRecordingScheduler.schedules.value.firstOrNull { it.id == id }
            UpcomingItem(UpcomingItem.Kind.RECORDING, s?.title ?: "Scheduled recording", s?.channel?.name, s?.startMs ?: at)
        }
    }

    private fun sportsTitle(eventId: String): Pair<String, Long?> {
        val event = runCatching { SportsRepository.events.value.firstOrNull { it.id == eventId } }.getOrNull()
        if (event != null) return event.title to event.startMs
        val reminder = runCatching { SportsRepository.follows.value.reminders.firstOrNull { it.eventId == eventId } }.getOrNull()
        return (reminder?.title ?: "Game") to reminder?.startMs
    }
}
