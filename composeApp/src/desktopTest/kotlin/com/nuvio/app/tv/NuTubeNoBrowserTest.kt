package com.nuvio.app.tv

import kotlin.test.*

class NuTubeNoBrowserTest {
    @Test fun unavailableCatalogStaysInNativeViewAndCanRetry() {
        val catalog = MediaCatalog(false)
        catalog.expired(catalog.request, false)
        assertFalse(catalog.web)
        assertTrue(catalog.apiProblem)
        assertFalse(catalog.loading)
        val before = catalog.request
        catalog.retryApi()
        assertTrue(catalog.loading)
        assertTrue(catalog.request > before)
    }

    @Test fun consentOrUnknownPageNeverOpensTheBrowser() {
        val catalog = MediaCatalog(false)
        assertTrue(catalog.receive(catalog.request, MediaPage(web = true), false))
        assertFalse(catalog.web)
        assertTrue(catalog.apiProblem)
    }
}
