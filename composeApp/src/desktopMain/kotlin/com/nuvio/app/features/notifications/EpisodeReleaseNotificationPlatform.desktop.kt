package com.nuvio.app.features.notifications

import java.time.LocalDate
import java.time.ZoneId

internal actual object EpisodeReleaseNotificationPlatform {
    private val lock = Any()
    private val scheduled = mutableSetOf<String>()

    actual suspend fun notificationsAuthorized(): Boolean = DesktopAlerts.supported
    actual suspend fun requestAuthorization(): Boolean = DesktopAlerts.supported

    actual suspend fun scheduleEpisodeReleaseNotifications(requests: List<EpisodeReleaseNotificationRequest>) {
        if (!DesktopAlerts.supported) return
        synchronized(lock) {
            val wanted = requests.mapTo(mutableSetOf()) { it.requestId }
            for (id in scheduled - wanted) DesktopAlarms.cancel(id)
            scheduled.retainAll(wanted)
            for (request in requests) {
                if (request.requestId in scheduled) continue
                val atMs = runCatching {
                    LocalDate.parse(request.releaseDateIso)
                        .atTime(EpisodeReleaseNotificationHour, EpisodeReleaseNotificationMinute)
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }.getOrNull() ?: continue
                if (atMs < System.currentTimeMillis()) continue
                if (DesktopAlarms.schedule(request.requestId, atMs) {
                    DesktopAlerts.show(request.requestId, request.notificationTitle, request.notificationBody, request.deepLinkUrl)
                }) scheduled.add(request.requestId)
            }
        }
    }

    actual suspend fun clearScheduledEpisodeReleaseNotifications() {
        synchronized(lock) {
            scheduled.forEach { id -> DesktopAlarms.cancel(id); DesktopAlerts.cancel(id) }
            scheduled.clear()
        }
    }
}
