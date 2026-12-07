package com.nuvio.app.features.watchstats

import com.nuvio.app.core.storage.DesktopStorage
import java.time.Instant
import java.time.ZoneId

internal actual object WatchStatsStorage : WatchStatsStore {
    private val store = DesktopStorage.store("nuvio_watch_stats")
    private val lock = Any()

    override fun keys(): Set<String> = synchronized(lock) { store.getStringSet("keys").orEmpty() }
    override fun load(key: String): String? = store.getString("stats:$key")
    override fun save(key: String, value: String) = synchronized(lock) {
        store.putString("stats:$key", value)
        store.putStringSet("keys", keys() + key)
    }
    override fun remove(key: String) = synchronized(lock) {
        store.remove("stats:$key")
        store.putStringSet("keys", keys() - key)
    }
}

internal actual fun watchStatsLocalDay(epochMs: Long): WatchStatsDay {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
    return WatchStatsDay(
        day.toString(), day.dayOfWeek.value,
        day.atStartOfDay(zone).toInstant().toEpochMilli(),
        day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
    )
}
