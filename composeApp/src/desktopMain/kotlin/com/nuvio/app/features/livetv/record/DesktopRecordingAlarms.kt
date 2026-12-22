// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/livetv/record/DesktopRecordingAlarms.kt
package com.nuvio.app.features.livetv.record

import com.nuvio.app.features.livetv.LiveTvAlarms
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A single daemon timer for all Live TV alarms. Keep only ids and wall-clock timestamps. */
internal class DesktopRecordingAlarms(
    load: () -> String?,
    private val save: (String) -> Unit,
    private val fire: (String) -> Job?,
    private val now: () -> Long = System::currentTimeMillis,
    private val onNextRecording: (Long?) -> Unit = {},
) : AutoCloseable {
    private val pending = runCatching {
        load()?.let { Json.decodeFromString<Map<String, Long>>(it) }?.toMutableMap()
    }.getOrNull() ?: mutableMapOf()
    private val _queued = MutableStateFlow(pending.toMap())
    /** Alarm id -> wall-clock time, for the menu-bar mode's "is anything still to do" check. */
    val queued: StateFlow<Map<String, Long>> = _queued.asStateFlow()
    // Count before withdrawing from the queue. A provider or guide lookup can take
    // longer than the tray grace period. Never block later alarms waiting for it.
    private val dispatching = MutableStateFlow(0)
    val starting = dispatching.asStateFlow()
    private val timer = ScheduledThreadPoolExecutor(1) { work -> Thread(work, "Nuvio Live TV alarms").apply { isDaemon = true } }
        .apply { removeOnCancelPolicy = true }
    private var wake: ScheduledFuture<*>? = null
    private var started = false
    private var closed = false

    private var recordingsOnly = false

    @Synchronized fun start(onlyRecordings: Boolean = false) {
        if (closed || started && (!recordingsOnly || onlyRecordings)) return
        started = true
        recordingsOnly = onlyRecordings
        onNextRecording(nextRecording())
        arm()
    }

    private fun recording(id: String) = !id.startsWith(LiveTvAlarms.SPORTS) &&
        !id.startsWith(LiveTvAlarms.REMINDER) && !id.startsWith(LiveTvAlarms.LIVE)

    fun nextRecording(): Long? = queued.value.entries.asSequence()
        .filter { recording(it.key) }.minOfOrNull { it.value }

    @Synchronized fun schedule(id: String, atMs: Long) {
        if (closed || pending[id] == atMs) return
        replacePending(pending.toMutableMap().apply { put(id, atMs) })
        arm()
    }

    @Synchronized fun scheduleIfCurrent(id: String, atMs: Long, current: () -> Boolean): Boolean {
        if (closed || !current()) return false
        schedule(id, atMs)
        return true
    }

    @Synchronized fun cancel(id: String) {
        if (closed || id !in pending) return
        replacePending(pending.toMutableMap().apply { remove(id) })
        arm()
    }

    private fun replacePending(next: Map<String, Long>) {
        // A failed disk write must leave the previous alarm and its timer intact.
        save(Json.encodeToString(next))
        pending.clear()
        pending.putAll(next)
        _queued.value = next.toMap()
        if (started) onNextRecording(nextRecording())
    }

    private fun persist() {
        val snapshot = pending.toMap()
        _queued.value = snapshot
        save(Json.encodeToString(snapshot))
        if (started) onNextRecording(nextRecording())
    }

    private fun arm() {
        if (!started || closed) return
        wake?.cancel(false)
        // Recheck wall time after a clock change or system sleep, not just elapsed JVM time.
        wake = (if (recordingsOnly) nextRecording() else pending.values.minOrNull())?.let { at ->
            timer.schedule(::tick, (at - now()).coerceIn(0L, 15_000L), TimeUnit.MILLISECONDS)
        }
    }

    private fun tick() {
        while (true) {
            val due = synchronized(this) {
                if (closed) return
                val at = now()
                val item = pending.entries.filter { it.value <= at && (!recordingsOnly || recording(it.key)) }.minByOrNull { it.value }
                if (item == null) { arm(); return }
                dispatching.update { it + 1 }
                item.key.also { pending.remove(it); runCatching { persist() } }
            }
            // Shared handlers own missed-show/game policy; the timer does not discard stale dates.
            val job = runCatching { fire(due) }.getOrNull()
            if (job == null) dispatching.update { it - 1 }
            else job.invokeOnCompletion { dispatching.update { it - 1 } }
        }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        timer.shutdownNow()
    }
}
