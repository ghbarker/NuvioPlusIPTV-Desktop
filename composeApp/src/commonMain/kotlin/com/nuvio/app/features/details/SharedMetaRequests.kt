/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/homelessbrian/NuvioPlusIPTV
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.details

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Share a lookup without letting cancellation of one screen cancel another screen's request. */
internal class SharedMetaRequests<K, V>(private val scope: CoroutineScope) {
    private val mutex = Mutex()
    private val requests = mutableMapOf<K, Deferred<V>>()

    suspend fun get(key: K, fetch: suspend () -> V): V {
        val request = mutex.withLock {
            requests[key]?.takeUnless { it.isCompleted } ?: scope.async(start = CoroutineStart.LAZY) { fetch() }.also { created ->
                requests[key] = created
                created.invokeOnCompletion {
                    scope.launch {
                        mutex.withLock { if (requests[key] === created) requests.remove(key) }
                    }
                }
            }
        }
        return request.await()
    }
}
