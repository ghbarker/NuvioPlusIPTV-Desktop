/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

/**
 * Asks for the free space every 5 seconds while a recording downloads. It counts as used up when
 * three checks running found no room, so a short dip doesn't end a recording.
 */
internal class LowSpaceWatch(startedAtMs: Long, private val hasRoom: () -> Boolean) {
    private var checkedAtMs = startedAtMs
    private var lowChecks = 0

    fun ranOut(nowMs: Long): Boolean {
        if (nowMs - checkedAtMs >= CHECK_MS) {
            checkedAtMs = nowMs
            lowChecks = if (hasRoom()) 0 else lowChecks + 1
        }
        return lowChecks >= LOW_CHECKS
    }

    private companion object {
        const val CHECK_MS = 5_000L
        const val LOW_CHECKS = 3
    }
}
