package com.nuvio.app.features.livetv.sync

import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.livetv.ForkService
import com.nuvio.app.features.livetv.data.parseObject
import kotlinx.serialization.json.JsonObject

/** The Worker protocol, separated from the active account and local reconciliation. */
internal class CloudSetupTransport(
    private val origin: String = ForkService.URL,
    private val appKey: String = ForkService.appKey,
) {
    data class Response(val status: Int, val json: JsonObject?)

    suspend fun request(method: String, path: String, token: String, publishableKey: String, body: JsonObject?): Response {
        require(path == "/v1/setup" || path == "/v1/setup/previous")
        val keyed = appKey.isNotBlank()
        val headers = buildMap {
            put("Authorization", "Bearer $token")
            put("apikey", publishableKey)
            put("Accept", "application/json")
            if (body != null) put("Content-Type", "application/json; charset=utf-8")
            if (keyed) put(ForkService.HEADER, appKey)
        }
        val response = httpRequestRaw(
            method = method,
            url = origin + ForkService.syncPath(path, keyed),
            headers = headers,
            body = body?.toString().orEmpty(),
            followRedirects = false,
            // A setup may be larger than the general 1 MiB add-on response limit.
            maxResponseBodyBytes = MAX_SETUP_RESPONSE_BYTES,
        )
        return Response(response.status, runCatching { parseObject(response.body) }.getOrNull())
    }

    private companion object {
        const val MAX_SETUP_RESPONSE_BYTES = 16 * 1024 * 1024
    }
}
