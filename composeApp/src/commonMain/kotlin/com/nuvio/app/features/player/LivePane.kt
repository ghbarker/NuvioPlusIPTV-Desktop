package com.nuvio.app.features.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The live player when it is also the Guide's preview (Windows): one player and one stream,
 * small in the Guide and filling the window in full screen. The shared player asks here
 * whether it is that player, and whether it is small just now.
 */
internal object LivePane {
    var launchId by mutableStateOf<Long?>(null)
    var full by mutableStateOf(false)
    var expand: () -> Unit = {}
    var collapse: () -> Unit = {}
    /** The player changed channel by itself (its Channels panel). */
    var playing: (String) -> Unit = {}
    /** Set while the preview's own player starts, which must not count as something else starting. */
    var startingSession = false

    /** Small in the Guide: no controls of its own, and it leaves the keyboard to the Guide. */
    val compact get() = launchId != null && !full
    fun isPane(id: Long?) = id != null && id == launchId
}
