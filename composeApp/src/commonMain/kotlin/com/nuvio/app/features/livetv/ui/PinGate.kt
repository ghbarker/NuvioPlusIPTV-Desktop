package com.nuvio.app.features.livetv.ui

import com.nuvio.app.features.player.AbovePreview
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.ChannelPlacement
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.parental.ParentalControls
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_parental_group_is_locked
import nuvio.composeapp.generated.resources.livetv_parental_pin
import org.jetbrains.compose.resources.stringResource

/**
 * Asks for the parental PIN before something that could remove the protection (a restore, turning
 * the adult lock off). Asks each time; with no PIN set it just runs.
 */
internal class PinGate {
    var pending by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun run(action: () -> Unit) {
        if (ParentalControls.enabled()) pending = action else action()
    }

    fun dismiss() { pending = null }
}

@Composable
internal fun rememberPinGate(): PinGate {
    val gate = remember { PinGate() }
    gate.pending?.let { action -> AbovePreview(gate::dismiss) {
        ParentalPinDialog(
            title = stringResource(Res.string.livetv_parental_pin),
            onDismiss = gate::dismiss,
            onPin = { pin -> ParentalControls.checkPin(pin).also { if (it) action() } },
        )
    } }
    return gate
}

/** A channel opened from outside the guide (a reminder) asks for the PIN when its group is locked. */
internal class LockedChannelGate {
    var pending by mutableStateOf<Pair<LiveChannel, () -> Unit>?>(null)
        private set

    fun open(channel: LiveChannel, play: () -> Unit) {
        val locked = ParentalControls.channelNeedsPin(channel, LiveTvPreferences.currentSettings(), LiveTvPreferences.currentUserState())
        if (locked) pending = channel to play else play()
    }

    fun dismiss() { pending = null }
}

@Composable
internal fun rememberLockedChannelGate(): LockedChannelGate {
    val gate = remember { LockedChannelGate() }
    gate.pending?.let { (channel, play) -> AbovePreview(gate::dismiss) {
        ParentalPinDialog(
            title = stringResource(Res.string.livetv_parental_group_is_locked, channel.group),
            onDismiss = gate::dismiss,
            onPin = { pin ->
                ParentalControls.unlock(channel.groupId, pin).also { right ->
                    if (right) {
                        ChannelPlacement.groupOf(channel.key)?.let { ParentalControls.unlock(it, pin) }
                        play()
                    }
                }
            },
        )
    } }
    return gate
}
