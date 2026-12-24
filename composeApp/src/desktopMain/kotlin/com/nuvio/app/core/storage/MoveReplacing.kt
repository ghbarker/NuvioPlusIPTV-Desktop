/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.core.storage

import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Puts [source] in [target]'s place. Windows refuses while [target] is open, even only for reading,
 * so this waits up to [waitMs] for the reader to finish.
 */
internal fun moveReplacing(source: Path, target: Path, waitMs: Long = 2_000L) {
    val deadline = System.nanoTime() + waitMs * 1_000_000L
    var pause = 10L
    while (true) {
        try {
            Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING)
            return
        } catch (denied: AccessDeniedException) {
            if (System.nanoTime() >= deadline) throw denied
        }
        Thread.sleep(pause)
        pause = (pause * 2).coerceAtMost(200L)
    }
}
