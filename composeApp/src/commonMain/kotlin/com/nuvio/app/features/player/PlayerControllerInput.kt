package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import com.nuvio.app.controller.ControllerDirection
import com.nuvio.app.controller.ControllerEvent
import com.nuvio.app.controller.ControllerFocusEngine
import com.nuvio.app.controller.XboxButton
import com.nuvio.app.controller.audio.ControllerSoundPlayer

/**
 * While the player fills the screen, the keyboard arrows and the gamepad drive playback. Upstream
 * does this inside its player screen; here the Guide's small preview is that same player, which
 * must leave both to the Guide.
 */
@Composable
internal fun BindPlayerControllerInput(runtime: PlayerScreenRuntime) {
    if (LivePane.isPane(runtime.args.launchId) && !LivePane.full) return
    val scope = rememberCoroutineScope()
    val inPlayer by rememberUpdatedState(LocalOverVideo.current != null)
    DisposableEffect(runtime, scope) {
        // A panel, a menu, the lock or the game grid has the keys; only Back is still ours.
        val accepts = { command: PlayerCommand ->
            playerTakesCommand(command, busy = TvPlayerFocus.active || runtime.isPanelOpen ||
                runtime.playerControlsLocked || runtime.liveGrid != null)
        }
        PlayerControllerBridge.register(scope, accepts = accepts, handler = { command ->
            // Back from the full screen preview returns to the Guide; it doesn't stop the channel.
            if (command == PlayerCommand.Back && LivePane.isPane(runtime.args.launchId)) {
                if (runtime.windowsLiveControls?.dismiss() != true) LivePane.collapse()
                true
            } else runtime.handlePlayerControllerCommand(command)
        })
        val events: (ControllerEvent) -> Boolean = events@{ event ->
            // Where the video is a native window (Windows), the app's own track and source
            // lists would open behind it, so those buttons stay unused there.
            val command = playerCommandFor(event, lists = !inPlayer) ?: return@events false
            val handled = PlayerControllerBridge.dispatch(command)
            if (handled && event is ControllerEvent.Navigate) ControllerSoundPlayer.playNavigate()
            handled
        }
        ControllerFocusEngine.setPlayerEventHandler(events)
        onDispose {
            ControllerFocusEngine.setPlayerEventHandler(null)
            PlayerControllerBridge.register(null, null)
        }
    }
}

internal fun playerTakesCommand(command: PlayerCommand, busy: Boolean): Boolean =
    command == PlayerCommand.Back || !busy

/** The gamepad's buttons in the player, as upstream maps them. */
internal fun playerCommandFor(event: ControllerEvent, lists: Boolean): PlayerCommand? = when (event) {
    is ControllerEvent.Navigate -> when (event.direction) {
        ControllerDirection.Left -> PlayerCommand.SeekBack
        ControllerDirection.Right -> PlayerCommand.SeekForward
        ControllerDirection.Up -> PlayerCommand.VolumeUp
        ControllerDirection.Down -> PlayerCommand.VolumeDown
    }
    is ControllerEvent.ButtonPressed -> when (event.button) {
        XboxButton.A -> PlayerCommand.TogglePlayback
        XboxButton.B -> PlayerCommand.Back
        XboxButton.LB, XboxButton.LT -> PlayerCommand.SeekBack
        XboxButton.RB, XboxButton.RT -> PlayerCommand.SeekForward
        XboxButton.X -> PlayerCommand.Audio.takeIf { lists }
        XboxButton.Y -> PlayerCommand.Subtitles.takeIf { lists }
        XboxButton.Menu -> PlayerCommand.Episodes.takeIf { lists }
        XboxButton.View -> PlayerCommand.Sources.takeIf { lists }
        else -> null
    }
    else -> null
}
