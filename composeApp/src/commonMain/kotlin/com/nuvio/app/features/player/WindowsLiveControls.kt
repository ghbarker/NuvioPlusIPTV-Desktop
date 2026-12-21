/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The native surface sits above Compose. Send button names only. Channel and game data
 * stay in the existing player overlay, where access rules and stream changes are handled. */
internal class WindowsLiveControls {
    var buttons by mutableStateOf(emptyList<String>())
        private set
    var open by mutableStateOf(false)
        private set
    private var actions = emptyMap<String, () -> Unit>()
    private var close: (() -> Unit)? = null

    fun bind(available: Map<String, () -> Unit>, dismiss: (() -> Unit)?) {
        actions = available
        buttons = available.keys.toList()
        close = dismiss
        open = dismiss != null
    }

    fun press(command: String): Boolean {
        val action = actions[command] ?: return false
        action()
        return true
    }

    fun dismiss(): Boolean {
        val action = close ?: return false
        action()
        return true
    }

    fun clear() = bind(emptyMap(), null)
}
