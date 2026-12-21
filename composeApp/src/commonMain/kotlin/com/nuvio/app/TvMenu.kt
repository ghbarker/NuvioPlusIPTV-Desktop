/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app

import com.nuvio.app.features.livetv.model.LiveTvSettings

// Follow the shared page identifiers, defaults and startup rules in Brian's
// Nuvio + IPTV SideMenuPages and StartPage. Keep future TV entries in backups.
internal enum class DiscoverPlace(val label: String) {
    Search("In Search"), Sidebar("In menu"), Off("Off")
}

internal enum class TvPage(val id: String, val title: String, val start: String? = null) {
    Home("home", "Home", "HOME"),
    Discover("discover", "Discover"),
    Search("search", "Search", "SEARCH"),
    Library("library", "Library", "LIBRARY"),
    Calendar("calendar", "Calendar", "CALENDAR"),
    Guide("livetv", "TV Guide", "LIVE_TV"),
    Sports("sports", "Sports", "SPORTS"),
    Demand("ondemand", "On Demand", "ON_DEMAND"),
    Recordings("recordings", "Recordings"),
    Downloads("downloads", "Downloads"),
    Videos("videos", "NuTube"),
    Music("music", "Music")
}

internal val TvPage.liveFamily: Boolean
    get() = this == TvPage.Guide || this == TvPage.Sports || this == TvPage.Demand || this == TvPage.Recordings

internal fun menuButtonHeight(height: Float, count: Int, fit: Boolean, divider: Boolean): Float {
    // Keep a usable minimum target, then scroll on shorter windows. Reserve
    // both margins, the menu toggle, the gaps and an optional divider.
    if (!fit || count < 1) return 44f
    val available = height - 64f - count * 3f - (if (divider) 4f else 0f)
    return (available / count).toInt().coerceIn(32, 44).toFloat()
}

private fun String.pageIds() = split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal fun orderedPages(value: String): List<TvPage> {
    val known = TvPage.entries.associateBy { it.id }
    val pages = value.pageIds().mapNotNull { known[it] }.toMutableList()
    TvPage.entries.forEachIndexed { index, page ->
        if (page !in pages) {
            val previous = TvPage.entries.getOrNull(index - 1)
            pages.add(if (previous == null) 0 else pages.indexOf(previous) + 1, page)
        }
    }
    return pages
}

internal fun String.movePage(page: TvPage, distance: Int, shown: Set<TvPage>): String {
    val all = orderedPages(this)
    val movable = all.filter { it in shown }.toMutableList()
    val old = movable.indexOf(page)
    if (old < 0 || old + distance !in movable.indices) return this
    movable.add(old + distance, movable.removeAt(old))
    val reordered = movable.iterator()
    val ids = all.map { if (it in shown) reordered.next().id else it.id }
    return (ids + pageIds().filter { it !in ids }).joinToString(",")
}

internal fun LiveTvSettings.hidePage(page: TvPage, hide: Boolean): LiveTvSettings {
    val hidden = sideMenuHidden.pageIds().toMutableSet()
    if (hide) hidden.add(page.id) else hidden.remove(page.id)
    return copy(sideMenuHidden = hidden.joinToString(","))
}

internal class TvMenu(
    val settings: LiveTvSettings, val sports: Boolean,
    private val music: Boolean = false, private val videos: Boolean = false,
    downloads: Boolean = true, private val discover: DiscoverPlace = DiscoverPlace.Search
) {
    private val hidden = settings.sideMenuHidden.pageIds().toSet()
    val pages = orderedPages(settings.sideMenuOrder).filter {
        it != TvPage.Downloads || downloads
    }
    val start = pages.firstOrNull { it != TvPage.Home && it.start == settings.openOn && visible(it) } ?: TvPage.Home
    fun visible(page: TvPage): Boolean = when (page) {
        TvPage.Home -> start == TvPage.Home || page.id !in hidden
        TvPage.Demand -> settings.onDemandInSidebar && settings.onDemandEnabled
        TvPage.Discover -> discover == DiscoverPlace.Sidebar
        TvPage.Guide -> settings.showInSidebar
        TvPage.Recordings -> settings.recordingsInSidebar
        TvPage.Sports -> sports
        TvPage.Videos -> videos
        TvPage.Music -> music
        else -> page.id !in hidden
    }
}

internal enum class TvOption(val title: String) {
    Menu("Menu & features"), Downloads("Downloads"), Music("Music"), NuTube("NuTube"),
    Vpn("VPN"), Controls("Keyboard & mouse")
}
