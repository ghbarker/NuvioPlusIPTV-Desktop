/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.W32Errors
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

// NLM_CONNECTION_COST. A connection marked "Metered" in Windows settings reports FIXED.
private const val COST_FIXED = 0x2
private const val COST_VARIABLE = 0x4
private const val COST_OVER_DATA_LIMIT = 0x10000
private const val COST_ROAMING = 0x40000

internal fun isMeteredNetworkCost(cost: Int): Boolean =
    cost and (COST_FIXED or COST_VARIABLE or COST_OVER_DATA_LIMIT or COST_ROAMING) != 0

/** What Windows says the current internet connection costs, or null when it can't be asked. */
internal fun readWindowsNetworkCost(): Int? {
    if (!Platform.isWindows()) return null
    return runCatching {
        val initialised = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED)
        try {
            val found = PointerByReference()
            val created = Ole32.INSTANCE.CoCreateInstance(
                Guid.CLSID("{DCB00C01-570F-4A9B-8D69-199FDBA5723B}"), null, WTypes.CLSCTX_ALL,
                Guid.IID("{DCB00008-570F-4A9B-8D69-199FDBA5723B}"), found,
            )
            if (!W32Errors.SUCCEEDED(created)) return@runCatching null
            val manager = found.value
            val table = manager.getPointer(0)
            fun method(index: Int) =
                Function.getFunction(table.getPointer(index.toLong() * Native.POINTER_SIZE), Function.ALT_CONVENTION)
            try {
                val cost = IntByReference()
                // INetworkCostManager::GetCost, the first method after IUnknown's three.
                if (method(3).invokeInt(arrayOf(manager, cost, null)) == 0) cost.value else null
            } finally {
                method(2).invokeInt(arrayOf(manager)) // Release
            }
        } finally {
            if (W32Errors.SUCCEEDED(initialised)) Ole32.INSTANCE.CoUninitialize()
        }
    }.getOrNull()
}

/** An unknown cost counts as unmetered, so that a failed query never holds downloads back. */
internal fun isWindowsMeteredConnection(): Boolean = readWindowsNetworkCost()?.let(::isMeteredNetworkCost) == true
