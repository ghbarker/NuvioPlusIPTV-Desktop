/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app

import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.navigation.*

internal enum class TvBrowsePage { Guide, Calendar, Recordings, OnDemand, Downloads, Sports }
internal val LocalTvPage = staticCompositionLocalOf<TvBrowsePage?> { null }

// Only browsing routes host the sidebar. Playback and Multi-view own their entire window.
internal fun AppRoute?.tvBrowsePage(): TvBrowsePage? = when (this) {
    is LiveTvGuideRoute -> TvBrowsePage.Guide
    is LiveTvCalendarRoute -> TvBrowsePage.Calendar
    is LiveTvRecordingsRoute, is LiveTvRecordingSettingsRoute -> TvBrowsePage.Recordings
    is LiveTvOnDemandRoute, is LiveTvOnDemandSeeAllRoute -> TvBrowsePage.OnDemand
    is DownloadsRoute -> TvBrowsePage.Downloads
    is LiveTvSportsRoute, is LiveTvSportsGameRoute, is LiveTvSportsLeagueRoute -> TvBrowsePage.Sports
    is SettingsPageRoute -> TvBrowsePage.Sports.takeIf { pageName == "LiveTv" && guideSectionName == "Sports" }
    else -> null
}

// Sidebar destinations are peers. A single Back returns to the saved root tabs,
// while detail routes pushed inside each page still have their own history.
internal fun NuvioNavigator.openTvPage(route: AppRoute, wideTv: Boolean) {
    navigate(route) {
        launchSingleTop = true
        if (wideTv) popUpTo<TabsRoute>()
    }
}
