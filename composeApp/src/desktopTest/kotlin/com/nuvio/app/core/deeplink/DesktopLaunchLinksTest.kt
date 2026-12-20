// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/core/deeplink/DesktopLaunchLinksTest.kt
package com.nuvio.app.core.deeplink

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class DesktopLaunchLinksTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `secondary launch sends only supported URLs to the running instance`() {
        val root = temp.root.toPath()
        val received = ArrayBlockingQueue<List<String>>(1)
        DesktopLaunchLinks(root) { received.add(it.toList()) }.use {
            assertFalse(DesktopLaunchLinks.forward(root, arrayOf("https://example.test", "--flag")))
            val supported = listOf("nuvio://auth/simkl?code=fixture", "stremio://addon.example.test/manifest.json")
            assertTrue(DesktopLaunchLinks.forward(root, arrayOf("--flag", supported.first(), "https://example.test", supported.last())))
            assertEquals(supported, received.poll(1, TimeUnit.SECONDS))
        }
    }
}
