// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/menubar/DesktopMenuBarMode.kt
package com.nuvio.app.features.menubar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import co.touchlab.kermit.Logger
import com.nuvio.app.core.deeplink.handleAppUrl
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.notifications.DesktopAlerts
import com.nuvio.app.features.livetv.record.LiveTvRecorder
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.record.RecordingPlatform
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture
import com.nuvio.app.features.settings.DesktopStartupSettings
import com.nuvio.app.features.settings.DesktopTraySettings
import com.nuvio.app.tv.WindowsMusicTransferTray
import java.awt.Desktop
import java.awt.EventQueue
import java.awt.desktop.AppReopenedListener
import java.awt.desktop.QuitResponse
import javax.swing.JOptionPane
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine

/**
 * Menu-bar mode (desktop only). Closing the window while Live TV has work left (a recording, a
 * scheduled recording, a reminder or score alert) hides it into the menu bar / system tray instead
 * of quitting. The window's whole composition is removed (player, WebView, PiP), the Dock icon is
 * hidden on macOS, and the app quits by itself once nothing is left to do. Started at login with
 * [DesktopMenuBarPolicy.BACKGROUND_ARG], it waits in the menu bar without a window.
 *
 * Main.kt's hooks: [prepare] before AWT starts, [windowOpen] around the window, [onCloseRequested]
 * as the window's close action, and [Host] in the application scope.
 */
internal object DesktopMenuBarMode {
    private val log = Logger.withTag("DesktopMenuBarMode")
    private const val STORE = "nuvio_desktop_menubar"
    private const val EXPLAINED_KEY = "explained"
    private const val QUIT_CHOICE = "Quit"

    /** Whether the main window (and everything in it) is composed. */
    val windowOpen = mutableStateOf(true)
    /** Bumped to bring the open window to the front. */
    val focusRequests = mutableIntStateOf(0)
    /** Started at login: stay resident in the menu bar. */
    var resident = false
        private set
    /** Resident, or the person chose "close to tray": closing hides and nothing quits it by itself. */
    private val staysInTray get() = resident || DesktopTraySettings.closeToTray.value

    private var quit: (() -> Unit)? = null
    private val autoQuit = DesktopMenuBarPolicy.AutoQuit()

    val loginItem by lazy { DesktopLoginItem() }

    /** Before AWT starts: template tray images, and whether to start without the window. */
    fun prepare(args: Array<String>) {
        DesktopMenuBarTray.configureBeforeAwt()
        MacosPowerOff.install()
        Runtime.getRuntime().addShutdownHook(Thread(::stopRecordingsForShutdown, "Nuvio recordings shutdown"))
        resident = DesktopMenuBarPolicy.isBackgroundLaunch(args)
        val hidden = DesktopMenuBarPolicy.startHidden(resident, traySupported())
        if (resident && !hidden) log.i { "started at login, but there's no system tray here: opening the window" }
        windowOpen.value = !hidden
        DesktopStartupSettings.openAtLogin = object : DesktopStartupSettings.Toggle {
            // Without a tray icon a login launch would have no way back to the window.
            override val isAvailable get() = traySupported() && loginItem.isAvailable
            override fun isEnabled() = loginItem.isEnabled()
            override fun setEnabled(enabled: Boolean) = loginItem.setEnabled(enabled)
        }
    }

    /** What a second launch forwards to this copy. */
    fun forwardedArgs(args: Array<String>) = DesktopMenuBarPolicy.forwardedArgs(args)

    /** Native and forwarded links share the same window activation and URL dispatch. */
    fun onArrival(links: Array<String>, handle: (Array<String>) -> Unit) {
        openWindow(null)
        handle(links.filterNot(DesktopMenuBarPolicy::isOpenWindowUrl).toTypedArray())
    }

    /**
     * The window's close button, Cmd+W or Alt+F4. Returns true when the window was hidden into the
     * menu bar; false when the caller should quit as before.
     */
    fun onCloseRequested(): Boolean {
        val work = workRequiringApp(DesktopPendingWork.read())
        val supported = traySupported()
        if (!supported) log.i { "no system tray: closing quits" }
        if (DesktopMenuBarPolicy.closeAction(work, supported, staysInTray) == DesktopMenuBarPolicy.CloseAction.QUIT) return false
        // Up before the notice below, so it uses this icon rather than adding a second one. If the
        // icon can't be added there'd be no way back to the window: quit as before.
        DesktopAlerts.shutdown()
        if (!DesktopMenuBarTray.show(actions)) {
            log.w { "couldn't add the tray icon: closing quits" }
            return false
        }
        DesktopPlayerPictureInPicture.release()
        windowOpen.value = false
        explainOnce(work)
        return true
    }

    /** Shows the window (from the tray, a notification or a second launch), then opens [url]. */
    fun openWindow(url: String?) {
        showFromTray()
        focusRequests.intValue++
        url?.let(::handleAppUrl)
    }

    /** A window coming back from the tray counts as opening the app again: what the PIN opened locks, as on the TV. */
    private fun showFromTray() {
        if (!windowOpen.value) com.nuvio.app.features.livetv.parental.ParentalControls.relock()
        windowOpen.value = true
    }

    private fun traySupported() = runCatching { DesktopMenuBarTray.isSupported }.getOrDefault(false)

    private fun explainOnce(work: PendingWork) {
        val store = runCatching { DesktopStorage.store(STORE) }.getOrNull() ?: return
        if (store.getBoolean(EXPLAINED_KEY) == true) return
        store.putBoolean(EXPLAINED_KEY, true)
        val where = if (DesktopHostOs.current == DesktopHostOs.MACOS) "the menu bar" else "the system tray"
        val why = when {
            work.keepMusicTransfers && (work.recordings.isNotEmpty() || work.activeFiles || work.starting > 0) ->
                "to finish your recordings and music transfers"
            work.keepMusicTransfers -> "to finish your music transfers"
            work.recordings.isNotEmpty() || work.activeFiles || work.starting > 0 -> "to finish your recordings"
            !work.hasWork -> "because Close to Tray is on"
            else -> "for your recordings and reminders"
        }
        RecordingPlatform.notify("menubar-explained", TrayMenuModel.APP_NAME, "${TrayMenuModel.APP_NAME} is still running in $where $why.")
    }

    private val actions = object : DesktopMenuBarTray.Actions {
        override fun open(url: String?) = openWindow(url)
        override fun stop(recordingId: String) = LiveTvRecorder.stop(recordingId)
        override fun quit() { requestQuit() }
    }

    private var asking: JOptionPane? = null

    /**
     * Every quit (the tray's Quit, Cmd+Q, the app menu and Dock on macOS, closing without a tray)
     * comes here. Nothing recording: quit. Recording: ask "Quit / Keep recording" first, unless the
     * system is logging out or shutting down. [quitApp] always stops recordings cleanly. Returns
     * false when the person chose to keep recording.
     */
    fun requestQuit(quitApp: () -> Unit = { quit?.invoke() }): Boolean {
        val work = workRequiringApp(DesktopPendingWork.read())
        val recording = work.recordings.size
        val decision = DesktopMenuBarPolicy.quitDecision(if (work.quitWarning) maxOf(1, recording) else 0, MacosPowerOff.willPowerOff, asking != null)
        if (decision == DesktopMenuBarPolicy.QuitDecision.KEEP_ASKING) {
            asking?.let { javax.swing.SwingUtilities.getWindowAncestor(it)?.toFront() }
            return false
        }
        if (decision == DesktopMenuBarPolicy.QuitDecision.ASK && !confirmQuit(work)) return false
        // System shutdown or an already finished recording can dismiss the question.
        asking?.let { it.value = QUIT_CHOICE; javax.swing.SwingUtilities.getWindowAncestor(it)?.isVisible = false }
        quitApp()
        return true
    }

    // A confirmed Windows task can take over future recordings. Reminders,
    // imminent starts, active captures and file work still keep the tray alive.
    private fun workRequiringApp(work: PendingWork): PendingWork =
        if (work.scheduled && RecordingPlatform.scheduledOutsideApp())
            work.copy(upcoming = work.upcoming.filterNot { it.kind == UpcomingItem.Kind.RECORDING })
        else work

    private fun confirmQuit(work: PendingWork): Boolean {
        val recording = work.recordings.size
        val recordingMessage = if (recording == 0 && (work.starting > 0 || work.activeFiles))
            "Nuvio is still starting or saving a recording. Quitting may interrupt it."
        else if (recording == 0)
            "A recording is due soon or a background start is unavailable. Quitting could miss it. Keep Nuvio running?"
        else if (recording == 1) "A recording is in progress. Quitting stops it and saves what's been recorded so far."
        else "$recording recordings are in progress. Quitting stops them and saves what's been recorded so far."
        val recordingsPending = recording > 0 || work.starting > 0 || work.activeFiles || work.scheduled
        val message = when {
            !work.musicTransfers -> recordingMessage
            recordingsPending -> "$recordingMessage Music transfers will also stop."
            else -> "Music transfers are in progress. Quitting stops them and keeps completed files."
        }
        val keep = if (recording == 0) "Keep running" else "Keep recording"
        val pane = JOptionPane(message, JOptionPane.WARNING_MESSAGE, JOptionPane.OK_CANCEL_OPTION, null,
            arrayOf<Any>(QUIT_CHOICE, keep), keep)
        val dialog = pane.createDialog(null, "Quit ${TrayMenuModel.APP_NAME}?").apply { isAlwaysOnTop = true }
        // A logout or shutdown that starts while the question is up answers it with Quit.
        val watch = javax.swing.Timer(500) {
            if (MacosPowerOff.willPowerOff) { pane.value = QUIT_CHOICE; dialog.isVisible = false }
        }
        asking = pane
        try {
            watch.start()
            dialog.isVisible = true
        } finally {
            watch.stop()
            asking = null
            dialog.dispose()
        }
        return pane.value == QUIT_CHOICE
    }

    /** macOS Quit (Cmd+Q, the app menu, the Dock): the same question, never holding up a logout. */
    private fun macQuit(response: QuitResponse) {
        var answered = false
        val quitAndReply: () -> Unit = {
            quit?.invoke()
            // The clean quit exits by itself; let macOS go ahead regardless if it takes too long.
            javax.swing.Timer(5_000) { if (!answered) { answered = true; response.performQuit() } }
                .apply { isRepeats = false; start() }
        }
        if (!requestQuit(quitAndReply)) { answered = true; response.cancelQuit() }
    }

    /**
     * Logout or shutdown that skips the quit paths above (Windows session end, SIGTERM on Linux,
     * macOS's own fallback): stop recordings and wait briefly for their files to be saved.
     */
    internal fun stopRecordingsForShutdown() {
        val active = LiveTvRecorder.recordings.value.filter { it.isRecording }
        if (active.isEmpty() && LiveTvRecorder.writerCount.value == 0) return
        runCatching {
            active.forEach { LiveTvRecorder.stopForShutdown(it.id) }
            runBlocking { withTimeoutOrNull(3_000L) { LiveTvRecorder.writerCount.first { it == 0 } } }
        }
    }

    /**
     * Application-scope hook: owns the tray icon, the Dock icon, macOS reopen (clicking the app
     * again) and quitting by itself once nothing is left. [quitApp] is the app's normal clean quit.
     */
    @Composable
    fun Host(quitApp: () -> Unit) {
        DisposableEffect(quitApp) {
            quit = quitApp
            val reopen = AppReopenedListener { EventQueue.invokeLater { openWindow(null) } }
            val desktop = runCatching { Desktop.getDesktop().takeIf { DesktopHostOs.current == DesktopHostOs.MACOS } }.getOrNull()
            runCatching { desktop?.addAppEventListener(reopen) }
            runCatching {
                desktop?.setQuitHandler { _, response ->
                    if (EventQueue.isDispatchThread()) macQuit(response) else EventQueue.invokeLater { macQuit(response) }
                }
            }
            onDispose {
                runCatching { desktop?.setQuitHandler(null) }
                runCatching { desktop?.removeAppEventListener(reopen) }
                DesktopMenuBarTray.hide()
                quit = null
            }
        }
        LaunchedEffect(Unit) {
            snapshotFlow { windowOpen.value }.collect { open ->
                // The window shows the app; without it the tray icon is the way back.
                if (open) DesktopMenuBarTray.hide()
                else if (!DesktopMenuBarTray.show(actions)) {
                    log.w { "couldn't add the tray icon: showing the window" }
                    showFromTray()
                    return@collect
                }
                MacosDockIcon.setVisible(open)
            }
        }
        LaunchedEffect(Unit) {
            combine(
                snapshotFlow { windowOpen.value },
                LiveTvPreferences.activeProfile,
                LiveTvPreferences.settings,
            ) { open, profile, _ -> Triple(open, profile, LiveTvPreferences.mediaMenuSettings(profile)?.musicEnabled == true) }
                .collect { (open, profile, musicEnabled) ->
                    if (!open) WindowsMusicTransferTray.closeIfIneligible(profile, musicEnabled)
                }
        }
        LaunchedEffect(Unit) {
            combine(snapshotFlow { windowOpen.value }, DesktopPendingWork.changes()) { open, work -> open to work }
                .collectLatest { (open, work) ->
                    DesktopMenuBarTray.update(TrayMenuModel.build(work, System.currentTimeMillis(), DesktopPendingWork::time))
                    while (true) {
                        val current = if (open) work else DesktopPendingWork.read()
                        if (autoQuit.update(hidden = !open, resident = staysInTray, work = workRequiringApp(current), nowMs = System.currentTimeMillis())) {
                            log.i { "nothing left to do in the menu bar: quitting" }
                            quit?.invoke()
                            return@collectLatest
                        }
                        delay(5_000L)
                    }
                }
        }
    }
}
