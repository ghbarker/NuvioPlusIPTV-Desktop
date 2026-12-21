/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports

/** Used only on automatic full rounds. Individual searches and early quick matches stay live. */
internal fun interface SportsSearchCache {
    fun search(
        input: SportsMatcher.Input,
        profile: Int,
        exclusions: List<String>,
        allowReuse: Boolean,
        scan: () -> SportsMatcher.Result,
    ): SportsMatcher.Result
}
