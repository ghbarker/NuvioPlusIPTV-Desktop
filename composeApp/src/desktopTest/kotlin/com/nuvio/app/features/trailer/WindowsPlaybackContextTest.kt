package com.nuvio.app.features.trailer

import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WindowsPlaybackContextTest {
    @Test fun windowsRequestsIncludeInlinePlaybackPreference() {
        val context = contentPlaybackContext()
        assertEquals("HTML5_PREF_WANTS", context.getValue("html5Preference").jsonPrimitive.content)
        assertTrue(context.getValue("isInlinePlaybackNoAd").jsonPrimitive.boolean)
    }
}
