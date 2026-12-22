/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.tvTarget

internal class NuTubeSettings(private val store: DesktopStorage.Store) {
    private fun read(key: String, default: Boolean) = store.rawGet(key)?.toBooleanStrictOrNull() ?: default
    private fun put(key: String, value: String) {
        store.updateRaw { it[key] = value }
    }

    private val known = MediaLinks.videos.keys
    var order by mutableStateOf(loadOrder())
        private set
    private var hidden by mutableStateOf(store.rawGet("hidden_tabs").orEmpty().split(',').filter { it in known }.toSet())
    private var continueOnHome by mutableStateOf(read("continue_on_home", false))
    val continueWatchingOnHome get() = continueOnHome
    private var autoplayNext by mutableStateOf(read("autoplay_next", true))
    val autoplay get() = autoplayNext
    private var restoreLastTab by mutableStateOf(read("remember_tab", true))
    val rememberLastTab get() = restoreLastTab

    private fun loadOrder(): List<String> {
        val saved = store.rawGet("tab_order").orEmpty().split(',').filter { it in known }.distinct()
        return saved + (known - saved.toSet())
    }

    fun isTabVisible(tab: String) = tab in known && tab !in hidden

    fun visibleTabs(hideShorts: Boolean): List<String> = order.filter {
        isTabVisible(it) && (!hideShorts || it != "Shorts")
    }.ifEmpty { listOf("Home") }

    fun initialTab(hideShorts: Boolean): String {
        val visible = visibleTabs(hideShorts)
        return store.rawGet("last_tab")?.takeIf { rememberLastTab && it in visible } ?: visible.first()
    }

    fun remember(tab: String) {
        if (tab in known) put("last_tab", tab)
    }

    fun setTabVisible(tab: String, visible: Boolean, hideShorts: Boolean) {
        if (tab !in known || (hideShorts && tab == "Shorts") || visible == isTabVisible(tab)) return
        if (!visible && visibleTabs(hideShorts).singleOrNull() == tab) return
        val next = if (visible) hidden - tab else hidden + tab
        put("hidden_tabs", next.joinToString(","))
        hidden = next
    }

    fun moveTab(tab: String, direction: Int) {
        val from = order.indexOf(tab)
        val to = from + direction
        if (from !in order.indices || to !in order.indices || direction !in listOf(-1, 1)) return
        val next = order.toMutableList().apply { add(to, removeAt(from)) }
        put("tab_order", next.joinToString(","))
        order = next
    }

    fun setContinueWatchingOnHome(value: Boolean) {
        put("continue_on_home", value.toString())
        continueOnHome = value
    }

    fun setAutoplay(value: Boolean) {
        put("autoplay_next", value.toString())
        autoplayNext = value
    }

    fun setRememberLastTab(value: Boolean) {
        put("remember_tab", value.toString())
        restoreLastTab = value
    }

    companion object {
        private val profiles = mutableMapOf<String, NuTubeSettings>()

        @Synchronized fun forProfile(profile: String): NuTubeSettings = profiles.getOrPut(profile) {
            NuTubeSettings(DesktopStorage.store("nutube-settings-$profile"))
        }
    }
}

@Composable
internal fun NuTubeParityOptions(profile: String, hideShorts: Boolean) {
    val settings = remember(profile) { NuTubeSettings.forProfile(profile) }
    var editing by remember(profile) { mutableStateOf(false) }
    Toggle("Continue Watching on Home", settings.continueWatchingOnHome, settings::setContinueWatchingOnHome)
    Toggle("Autoplay next video", settings.autoplay, settings::setAutoplay)
    Toggle("Remember last tab", settings.rememberLastTab, settings::setRememberLastTab)
    OutlinedButton({ editing = !editing }, Modifier.tvTarget("nutube-tab-editor")) {
        Text(if (editing) "Done customizing tabs" else "Customize tabs")
    }
    if (!editing) return
    val visibleTabs = settings.visibleTabs(hideShorts)
    val lastVisible = visibleTabs.singleOrNull()
    settings.order.forEachIndexed { index, tab ->
        key(tab) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val filtered = hideShorts && tab == "Shorts"
                Text(tab, Modifier.weight(1f))
                Switch(tab in visibleTabs,
                    { settings.setTabVisible(tab, it, hideShorts) },
                    Modifier.tvTarget("nutube-tab-visible:$tab").semantics { contentDescription = "Show $tab tab" },
                    enabled = !filtered && lastVisible != tab)
                IconButton({ settings.moveTab(tab, -1) }, Modifier.tvTarget("nutube-tab-up:$tab"), enabled = index > 0) {
                    Icon(Icons.Outlined.KeyboardArrowUp, "Move $tab up")
                }
                IconButton({ settings.moveTab(tab, 1) }, Modifier.tvTarget("nutube-tab-down:$tab"),
                    enabled = index < settings.order.lastIndex) {
                    Icon(Icons.Outlined.KeyboardArrowDown, "Move $tab down")
                }
            }
        }
    }
}
