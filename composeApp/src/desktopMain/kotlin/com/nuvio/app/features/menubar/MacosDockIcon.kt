// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/menubar/MacosDockIcon.kt
package com.nuvio.app.features.menubar

import co.touchlab.kermit.Logger
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer

/**
 * Shows or hides the Dock icon while the app lives in the menu bar, by switching NSApplication's
 * activation policy (Regular <-> Accessory). AppKit wants this on the main thread, which is not
 * AWT's event thread, so the call is queued with dispatch_async_f on the main queue.
 */
internal object MacosDockIcon {
    private val log = Logger.withTag("MacosDockIcon")
    private const val POLICY_REGULAR = 0L
    private const val POLICY_ACCESSORY = 1L

    @Suppress("FunctionName")
    private interface ObjC : Library {
        fun objc_getClass(name: String): Pointer?
        fun sel_registerName(name: String): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer?): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer?, arg: Long): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer?, arg: Pointer?): Pointer?
    }

    @Suppress("FunctionName")
    private interface Dispatch : Library {
        fun dispatch_async_f(queue: Pointer, context: Pointer?, work: Work)
    }

    private fun interface Work : Callback { fun invoke(context: Pointer?) }

    private val objc by lazy { Native.load("objc", ObjC::class.java) }
    private val dispatch by lazy { Native.load("System", Dispatch::class.java) }
    private val mainQueue by lazy { NativeLibrary.getInstance("System").getGlobalVariableAddress("_dispatch_main_q") }

    // Callbacks must stay reachable until AppKit runs them.
    private val pending = java.util.Collections.synchronizedSet(HashSet<Work>())

    fun setVisible(visible: Boolean) {
        if (DesktopHostOs.current != DesktopHostOs.MACOS) return
        runCatching {
            val work = object : Work {
                override fun invoke(context: Pointer?) { try { apply() } finally { pending.remove(this) } }
                private fun apply() = runCatching {
                    val app = objc.objc_msgSend(objc.objc_getClass("NSApplication"), objc.sel_registerName("sharedApplication"))
                    objc.objc_msgSend(app, objc.sel_registerName("setActivationPolicy:"), if (visible) POLICY_REGULAR else POLICY_ACCESSORY)
                    if (visible) {
                        // Coming back from Accessory leaves the app inactive behind other windows.
                        objc.objc_msgSend(app, objc.sel_registerName("activateIgnoringOtherApps:"), 1L)
                    }
                }.onFailure { log.w(it) { "activation policy change failed" } }
            }
            pending.add(work)
            dispatch.dispatch_async_f(mainQueue, null, work)
        }.onFailure { log.w(it) { "couldn't queue the Dock icon change" } }
    }
}
