/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NuTubeCardPreviewTest {
    @Test fun acceptsOnlySecureVideoServiceHosts() {
        assertNotNull(nuTubePreviewUrl("https://example.googlevideo.com/videoplayback"))
        for (url in listOf(
            "http://example.googlevideo.com/videoplayback",
            "https://googlevideo.com.example.org/video",
            "https://user:pass@example.googlevideo.com/video",
            "file:///video.mp4"
        )) assertNull(nuTubePreviewUrl(url))
    }
}
