/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ui

import com.nuvio.app.features.livetv.calendar.CalendarEntry
import com.nuvio.app.features.livetv.calendar.CalendarGuideHit
import com.nuvio.app.features.livetv.calendar.CalendarKind

internal fun calendarEntryOpensOptions(
    entry: CalendarEntry,
    useWindowsLayout: Boolean,
    okAction: String,
    hits: List<CalendarGuideHit>,
    profile: Int,
    now: Long,
): Boolean {
    if (entry.kind == CalendarKind.GAME) return false
    if (entry.contentId.startsWith("tvmaze:") || (entry.airingFollowId != null && entry.contentId.startsWith("air|"))) return true
    return useWindowsLayout && okAction != "PAGE" && hits.any { it.ownerProfile == profile && it.stopMs > now }
}
