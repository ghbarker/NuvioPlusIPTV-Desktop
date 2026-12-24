package com.nuvio.app.features.livetv.model

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class ReportRedactionDesktopTest {
    @Test fun removesSignedUrlsAndCredentialsFromErrors() {
        val safe = redactReportText(
            "HTTP 403 https://user:pass@example.test/live/user/password/123?sig=secret " +
                "token=private password=hidden"
        )
        listOf("user:pass", "/user/", "password/", "secret", "private", "hidden").forEach {
            assertFalse(safe.contains(it))
        }
        assertTrue(safe.contains("HTTP 403"))
    }

    @Test fun keepsTheServerAndKindOfLink() {
        fun check(link: String, expected: String) = assertEquals(expected, redactReportText(link))
        check("http://tv.test:8080/live/bob/pw1/123.ts", "http://tv.test:8080/live/***/***/123.ts")
        check("http://tv.test/111/222/333.m3u8", "http://tv.test/***/***/333.m3u8")
        check("(http://tv.test/get.php?username=bob&password=pw1&type=m3u_plus)", "(http://tv.test/get.php?username=***&password=***&type=m3u_plus)")
        check("http://tv.test/play/abc123.m3u8", "http://tv.test/play/***.m3u8")
        check("http://tv.test/timeshift/bob/pw1/60/2026-12-23:10-00/9.ts", "http://tv.test/timeshift/***/***/60/2026-12-23:10-00/9.ts")
        // Already hidden once: stays readable.
        check("http://tv.test/live/***/***/123.ts", "http://tv.test/live/***/***/123.ts")
    }

    @Test fun removesAuthorizationAndCookies() {
        val safe = redactReportText("Authorization: Bearer abc123\nCookie: sid=xyz456")
        assertFalse(safe.contains("abc123"))
        assertFalse(safe.contains("xyz456"))
    }

    @Test fun removesEveryLoginOutsideALink() {
        val safe = redactReportText("body username=bob&password=pw1 sent")
        assertFalse(safe.contains("bob"))
        assertFalse(safe.contains("pw1"))
    }

    @Test fun removesQuotedJsonCredentials() {
        val safe = redactReportText("""{"token":"abc123","password":"xyz456"}""")
        assertFalse(safe.contains("abc123"))
        assertFalse(safe.contains("xyz456"))
    }

    @Test fun reportLinesAreCleanedAsTheyAreAdded() {
        LiveTvLoadReport.add("Playlist failed: http://tv.test/get.php?username=bob&password=pw1")
        val line = LiveTvLoadReport.lines.value.last()
        assertTrue(line.contains("Playlist failed: http://tv.test/get.php"))
        assertFalse(line.contains("bob") || line.contains("pw1"))
    }
}
