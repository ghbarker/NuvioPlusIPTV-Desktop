// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/menubar/MacosPowerOff.kt
package com.nuvio.app.features.menubar

import co.touchlab.kermit.Logger
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

/**
 * macOS posts NSWorkspaceWillPowerOffNotification when the person logs out, restarts or shuts
 * down. The JDK sees it but doesn't pass it on, so Cmd+Q and a logout's quit look the same to a
 * QuitHandler. This observes it directly (a tiny Objective-C class made at runtime through JNA), so
 * a logout never waits on the "Keep recording?" question.
 */
internal object MacosPowerOff {
    private val log = Logger.withTag("MacosPowerOff")

    @Volatile var willPowerOff = false
        private set

    @Suppress("FunctionName")
    private interface ObjC : Library {
        fun objc_getClass(name: String): Pointer?
        fun objc_allocateClassPair(superclass: Pointer?, name: String, extraBytes: Long): Pointer?
        fun objc_registerClassPair(cls: Pointer?)
        fun class_addMethod(cls: Pointer?, selector: Pointer?, imp: Callback, types: String): Boolean
        fun sel_registerName(name: String): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer?): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer?, arg: String): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer?, a: Pointer?, b: Pointer?, c: Pointer?, d: Pointer?): Pointer?
    }

    private interface Handler : Callback { fun invoke(self: Pointer?, selector: Pointer?, notification: Pointer?) }

    // The runtime calls this for the life of the process: keep it reachable.
    private val handler = object : Handler {
        override fun invoke(self: Pointer?, selector: Pointer?, notification: Pointer?) {
            willPowerOff = true
            log.i { "logging out or shutting down" }
        }
    }
    private var installed = false

    @Synchronized fun install() {
        if (installed || DesktopHostOs.current != DesktopHostOs.MACOS) return
        installed = true
        runCatching {
            val objc = Native.load("objc", ObjC::class.java)
            Native.load("AppKit", Library::class.java) // NSWorkspace
            val selector = objc.sel_registerName("nuvioWillPowerOff:")
            val name = "NuvioPowerOffObserver"
            val cls = objc.objc_getClass(name) ?: objc.objc_allocateClassPair(objc.objc_getClass("NSObject"), name, 0)!!.also {
                check(objc.class_addMethod(it, selector, handler, "v@:@")) { "class_addMethod failed" }
                objc.objc_registerClassPair(it)
            }
            val observer = objc.objc_msgSend(objc.objc_msgSend(cls, objc.sel_registerName("alloc")), objc.sel_registerName("init"))
            val workspace = objc.objc_msgSend(objc.objc_getClass("NSWorkspace"), objc.sel_registerName("sharedWorkspace"))
            val center = objc.objc_msgSend(workspace, objc.sel_registerName("notificationCenter"))
            // The constant's value is its own name.
            val notification = objc.objc_msgSend(objc.objc_getClass("NSString"), objc.sel_registerName("stringWithUTF8String:"),
                "NSWorkspaceWillPowerOffNotification")
            objc.objc_msgSend(center, objc.sel_registerName("addObserver:selector:name:object:"), observer, selector, notification, null)
        }.onFailure { log.w(it) { "couldn't watch for logout/shutdown" } }
    }
}
