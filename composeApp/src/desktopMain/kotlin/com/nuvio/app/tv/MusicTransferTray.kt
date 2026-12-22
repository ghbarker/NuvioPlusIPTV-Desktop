/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.livetv.data.LiveTvPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

internal data class MusicTrayWork(val active: Boolean = false, val keepInTray: Boolean = false)

/** Extends only the active profile's library lifetime while its window is hidden. */
internal class MusicTransferTray(private val currentProfile: () -> Int) {
    private class Owner(
        val id: String,
        val profile: Int,
        val library: MusicLibrary,
        keepInTray: Boolean,
    ) {
        val consent = MutableStateFlow(keepInTray)

        fun work(pending: Collection<MusicTransfer> = library.pending.value.values, copying: Boolean = library.exporting.value): MusicTrayWork {
            val active = copying || pending.any { transfer ->
                transfer.state == MusicTransferState.Queued || transfer.state == MusicTransferState.Saving
            }
            return MusicTrayWork(active, active && consent.value)
        }
    }

    private val owner = MutableStateFlow<Owner?>(null)

    @Synchronized fun open(id: String, profile: Int, keepInTray: Boolean, create: () -> MusicLibrary): MusicLibrary {
        val existing = owner.value
        if (existing?.id == id && existing.profile == profile) {
            existing.consent.value = keepInTray
            return existing.library
        }
        close()
        return create().also { owner.value = Owner(id, profile, it, keepInTray) }
    }

    @Synchronized fun detach(library: MusicLibrary, hidden: Boolean) {
        val entry = owner.value?.takeIf { it.library === library } ?: return
        entry.library.endParty()
        if (!hidden || !work().keepInTray) close()
    }

    @Synchronized fun setConsent(id: String, allowed: Boolean) {
        owner.value?.takeIf { it.id == id }?.consent?.value = allowed
    }

    @Synchronized fun closeIfIneligible(profile: Int, musicEnabled: Boolean) {
        val entry = owner.value ?: return
        if (entry.profile != profile || !musicEnabled) close()
    }

    @Synchronized fun close(): MusicLibrary? {
        val entry = owner.value ?: return null
        owner.value = null
        entry.library.close()
        return entry.library
    }

    fun work(): MusicTrayWork = owner.value?.takeIf { it.profile == currentProfile() }?.work() ?: MusicTrayWork()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun changes() = owner.flatMapLatest { entry ->
        if (entry == null) flowOf(MusicTrayWork())
        else combine(entry.library.pending, entry.library.exporting, entry.consent) { pending, copying, _ ->
            entry.work(pending.values, copying)
        }
    }.distinctUntilChanged()
}

internal val WindowsMusicTransferTray = MusicTransferTray { LiveTvPreferences.activeProfile.value }
