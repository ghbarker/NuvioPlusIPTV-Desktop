// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/menubar/DesktopMenuBarPolicy.kt
package com.nuvio.app.features.menubar

/**
 * Menu-bar mode: closing the window keeps Nuvio+IPTV running in the menu bar (system tray)
 * while Live TV still has something to do. Pure decisions only; [DesktopMenuBarMode] wires them
 * to the window, the tray and the Live TV state.
 */
internal object DesktopMenuBarPolicy {
    /** The argument the login item passes: start in the menu bar without opening the window. */
    const val BACKGROUND_ARG = "--background"

    /** Sent to the running copy by a second launch, so double-clicking the app brings the window back. */
    const val OPEN_URL = "nuvio://open-window"

    /** A just-finished recording is finalised and saved before the app quits on its own. */
    const val AUTO_QUIT_GRACE_MS = 30_000L

    enum class CloseAction { QUIT, HIDE }

    /**
     * The window was closed. Hide into the menu bar when there's work left, or when this copy was
     * started at login to wait in the menu bar; quit otherwise. Never hide without a tray icon to
     * come back from (GNOME without an extension, headless).
     */
    fun closeAction(work: PendingWork, traySupported: Boolean, resident: Boolean): CloseAction = when {
        !traySupported -> CloseAction.QUIT
        resident || work.hasWork -> CloseAction.HIDE
        else -> CloseAction.QUIT
    }

    /** Started with [BACKGROUND_ARG]: stay resident in the menu bar. */
    fun isBackgroundLaunch(args: Array<String>): Boolean = args.any { it.trim() == BACKGROUND_ARG }

    /** Open the window at startup unless started at login and there's a tray icon to open it from later. */
    fun startHidden(backgroundLaunch: Boolean, traySupported: Boolean): Boolean = backgroundLaunch && traySupported

    /**
     * What a second launch forwards to the running copy. A plain launch asks it to show its window;
     * a login-item launch (already running, so nothing to do) forwards nothing.
     */
    fun forwardedArgs(args: Array<String>): Array<String> =
        if (isBackgroundLaunch(args) || args.any { it.trim() == OPEN_URL }) args else args + OPEN_URL

    enum class QuitDecision {
        /** Nothing recording: quit straight away. */
        QUIT,
        /** Recording, and the person asked to quit: confirm first ("Quit" / "Keep recording"). */
        ASK,
        /** Do not let a double click on Quit answer a pending confirmation. */
        KEEP_ASKING,
        /** Stop the recordings cleanly during system shutdown. */
        STOP_AND_QUIT,
    }

    /** Every quit (the tray's Quit, Cmd+Q, the app menu, the Dock, closing without a tray). */
    fun quitDecision(recordings: Int, systemShuttingDown: Boolean, alreadyAsking: Boolean): QuitDecision = when {
        recordings <= 0 -> QuitDecision.QUIT
        systemShuttingDown -> QuitDecision.STOP_AND_QUIT
        alreadyAsking -> QuitDecision.KEEP_ASKING
        else -> QuitDecision.ASK
    }

    fun isOpenWindowUrl(value: String): Boolean = value.trim().equals(OPEN_URL, ignoreCase = true)

    /**
     * Tracks when the work ran out while the window is hidden, and says when to quit: after
     * [AUTO_QUIT_GRACE_MS] with nothing to do. Never for a copy started at login.
     */
    class AutoQuit(private val graceMs: Long = AUTO_QUIT_GRACE_MS) {
        private var idleSinceMs: Long? = null

        /** Returns true when the app should quit now. */
        fun update(hidden: Boolean, resident: Boolean, work: PendingWork, nowMs: Long): Boolean {
            if (!hidden || resident || work.hasWork) {
                idleSinceMs = null
                return false
            }
            val since = idleSinceMs ?: nowMs.also { idleSinceMs = it }
            return nowMs - since >= graceMs
        }

        /** When the next check could return true, for scheduling a re-check. */
        fun dueAtMs(): Long? = idleSinceMs?.plus(graceMs)
    }
}

/** What Live TV still has to do, read from the recorder, the alarm queue and Sports. */
internal data class PendingWork(
    val recordings: List<ActiveRecording> = emptyList(),
    /** Recording files still being written (a stop is finalising, or a catch-up download). */
    val writers: Int = 0,
    val upcoming: List<UpcomingItem> = emptyList(),
    /** A followed game is on now, so score alerts are coming. */
    val liveGames: Int = 0,
    val movingRecordings: Boolean = false,
    val starting: Int = 0,
    val uploading: Boolean = false,
    val converting: Boolean = false,
    val scanning: Boolean = false,
    val musicTransfers: Boolean = false,
    val keepMusicTransfers: Boolean = false,
) {
    val activeFiles: Boolean get() = writers > 0 || movingRecordings || uploading || converting || scanning
    val scheduled: Boolean get() = upcoming.any { it.kind == UpcomingItem.Kind.RECORDING }
    /** What keeps a closed app running. Reminders and score alerts do only with Close to Tray on: a followed
     * team nearly always has a game coming up, so they would stop the app from ever closing. */
    val hasWork: Boolean get() = recordings.isNotEmpty() || starting > 0 || activeFiles || scheduled || keepMusicTransfers
    val quitWarning: Boolean get() = recordings.isNotEmpty() || starting > 0 || activeFiles || scheduled || musicTransfers
}

internal data class ActiveRecording(val id: String, val title: String, val channel: String, val endsAtMs: Long)

internal data class UpcomingItem(val kind: Kind, val title: String, val detail: String?, val atMs: Long) {
    enum class Kind { RECORDING, REMINDER, SPORTS_REMINDER, SCORE_ALERTS }
}

/** The tray's menu, built from [PendingWork]: what's recording, what's next, and the fixed items. */
internal data class TrayMenuModel(
    val tooltip: String,
    val recordingLines: List<Line>,
    val nextLine: String?,
    val stopItems: List<Line>,
    val isRecording: Boolean,
) {
    data class Line(val id: String, val text: String)

    companion object {
        const val APP_NAME = "Nuvio+IPTV"

        fun build(work: PendingWork, nowMs: Long, time: (Long) -> String): TrayMenuModel {
            val recordingLines = work.recordings.map { r ->
                val ends = if (r.endsAtMs > nowMs) " · until ${time(r.endsAtMs)}" else ""
                Line(r.id, "● ${r.title} · ${r.channel}$ends")
            }
            val status = when {
                work.starting > 0 -> "Starting scheduled recording…"
                work.uploading -> "Saving recording to network folder…"
                work.movingRecordings -> "Moving recordings…"
                work.converting -> "Converting recording…"
                work.scanning -> "Checking for commercial breaks…"
                work.writers > 0 && recordingLines.isEmpty() -> "Saving recording…"
                work.musicTransfers -> "Transferring music…"
                else -> null
            }
            val lines = if (status == null) recordingLines else recordingLines + Line("", status)
            val next = work.upcoming.filter { it.atMs >= nowMs - 60_000L }.minByOrNull { it.atMs }?.let { item ->
                val label = when (item.kind) {
                    UpcomingItem.Kind.RECORDING -> "Next recording"
                    UpcomingItem.Kind.REMINDER -> "Reminder"
                    UpcomingItem.Kind.SPORTS_REMINDER -> "Game reminder"
                    UpcomingItem.Kind.SCORE_ALERTS -> "Score alerts"
                }
                val detail = item.detail?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                "$label: ${item.title}$detail · ${time(item.atMs)}"
            }
            val stopItems = work.recordings.map { r ->
                Line(r.id, if (work.recordings.size == 1) "Stop recording" else "Stop recording “${r.title}”")
            }
            val tooltip = when {
                work.recordings.size == 1 -> "$APP_NAME · recording ${work.recordings.first().title}"
                work.recordings.size > 1 -> "$APP_NAME · ${work.recordings.size} recordings"
                else -> APP_NAME
            }
            return TrayMenuModel(tooltip, lines, next, stopItems, work.recordings.isNotEmpty() || work.starting > 0)
        }
    }
}
