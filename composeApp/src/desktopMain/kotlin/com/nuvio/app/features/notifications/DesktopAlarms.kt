package com.nuvio.app.features.notifications

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal object DesktopAlarms {
    private class Alarm { lateinit var future: ScheduledFuture<*> }
    private val active = mutableMapOf<String, Alarm>()
    private val timer = Executors.newSingleThreadScheduledExecutor { action ->
        Thread(action, "nuvio-windows-alarms").apply { isDaemon = true }
    }

    fun schedule(id: String, atMs: Long, current: () -> Boolean = { true }, fire: () -> Unit): Boolean =
        synchronized(active) {
            if (!current()) return@synchronized false
            val alarm = Alarm()
            val wait = (atMs - System.currentTimeMillis()).coerceAtLeast(0)
            alarm.future = timer.schedule({
                val admitted = synchronized(active) {
                    if (active[id] !== alarm) false else {
                        active.remove(id)
                        true
                    }
                }
                if (admitted) fire()
            }, wait, TimeUnit.MILLISECONDS)
            active.put(id, alarm)?.future?.cancel(false)
            true
        }

    fun cancel(id: String) { synchronized(active) { active.remove(id)?.future?.cancel(false) } }
}
