package com.nuvio.app.features.library

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryRefreshFeedbackTest {
    @Test fun failedRefreshWithCachedSectionsShowsWarning() {
        assertTrue(shouldShowLibraryRefreshWarning("Refresh failed", hasSections = true))
    }
    @Test fun emptyLibraryUsesExistingErrorScreen() {
        assertFalse(shouldShowLibraryRefreshWarning("Refresh failed", hasSections = false))
        assertFalse(shouldShowLibraryRefreshWarning(null, hasSections = true))
        assertFalse(shouldShowLibraryRefreshWarning(" ", hasSections = true))
    }
}
