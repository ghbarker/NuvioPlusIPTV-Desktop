package com.nuvio.app.features.calendar

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object CalendarStorage {
    private val store = DesktopStorage.store("nuvio_calendar")

    actual fun loadPayload(profileId: Int): String? = store.getString(ProfileScopedKey.of("calendar_payload", profileId))
    actual fun savePayload(profileId: Int, payload: String) {
        store.putString(ProfileScopedKey.of("calendar_payload", profileId), payload)
    }
    actual fun loadViewMode(): String? = store.getString(ProfileScopedKey.of("calendar_view_mode"))
    actual fun saveViewMode(value: String) { store.putString(ProfileScopedKey.of("calendar_view_mode"), value) }
}
