package com.nuvio.app.features.details

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SharedMetaRequestsTest {
    @Test fun cancelingOneCallerDoesNotCancelTheSharedLookup() = runTest {
        val requests = SharedMetaRequests<String, Int>(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val first = async { requests.get("same") { calls++; gate.await(); 42 } }
        yield()
        val second = async { requests.get("same") { calls++; 99 } }
        yield()
        first.cancelAndJoin()
        gate.complete(Unit)
        assertEquals(42, second.await())
        assertEquals(1, calls)
    }

    @Test fun failedLookupCanBeRetried() = runTest {
        // Match the production supervisor. runTest's backgroundScope reports even
        // awaited child failures at the end of the test.
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val requests = SharedMetaRequests<String, Int>(scope)
            assertFailsWith<IllegalStateException> { requests.get("same") { error("failed") } }
            assertEquals(7, requests.get("same") { 7 })
        } finally {
            scope.cancel()
        }
    }
}
