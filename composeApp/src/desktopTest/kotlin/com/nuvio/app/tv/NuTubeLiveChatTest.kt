/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class NuTubeLiveChatTest {
    @Test fun parseChatResponseDecodesTextPaidEmojiAndContinuations() {
        val json = """
            {
              "continuationContents": {
                "liveChatContinuation": {
                  "continuations": [
                    {"timedContinuationData": {"continuation": "cont-next-1", "timeoutMs": 3200}}
                  ],
                  "actions": [
                    {
                      "addChatItemAction": {
                        "item": {
                          "liveChatTextMessageRenderer": {
                            "id": "msg-1",
                            "authorName": {"simpleText": "Alice"},
                            "message": {
                              "runs": [
                                {"text": "Hello "},
                                {"emoji": {"emojiId": "UCemoji", "shortcuts": [":wave:"]}}
                              ]
                            }
                          }
                        }
                      }
                    },
                    {
                      "addChatItemAction": {
                        "item": {
                          "liveChatPaidMessageRenderer": {
                            "id": "msg-2",
                            "authorName": {"runs": [{"text": "Bob"}]},
                            "purchaseAmountText": {"simpleText": "$5.00"},
                            "message": {"runs": [{"text": "Great stream!"}]}
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val batch = NuTubeLiveChatClient.parseChatResponse(json)
        assertEquals("cont-next-1", batch.continuation)
        assertEquals(3200L, batch.timeoutMs)
        assertEquals(2, batch.lines.size)
        assertEquals(NuTubeChatLine("msg-1", "Alice", "Hello :wave:"), batch.lines[0])
        assertEquals(NuTubeChatLine("msg-2", "Bob", "[$5.00] Great stream!"), batch.lines[1])
    }

    @Test fun parseChatResponseHandlesInvalidationContinuation() {
        val json = """
            {
              "continuationContents": {
                "liveChatContinuation": {
                  "continuations": [
                    {"invalidationContinuationData": {"continuation": "inv-token", "timeoutMs": 4500}}
                  ],
                  "actions": []
                }
              }
            }
        """.trimIndent()
        val batch = NuTubeLiveChatClient.parseChatResponse(json)
        assertEquals("inv-token", batch.continuation)
        assertEquals(4500L, batch.timeoutMs)
        assertTrue(batch.lines.isEmpty())
    }

    @Test fun chatAppearanceCyclesWrapAroundAndExposeLabels() {
        var pos = nuTubeChatPositions.first()
        repeat(nuTubeChatPositions.size) {
            assertTrue(chatPositionLabel(pos).isNotBlank())
            pos = nextChatPosition(pos)
        }
        assertEquals(nuTubeChatPositions.first(), pos)

        var size = nuTubeChatSizes.first()
        repeat(nuTubeChatSizes.size) {
            assertTrue(chatSizeLabel(size).isNotBlank())
            size = nextChatSize(size)
        }
        assertEquals(nuTubeChatSizes.first(), size)

        var color = nuTubeChatColors.first()
        repeat(nuTubeChatColors.size) {
            assertTrue(chatColorLabel(color).isNotBlank())
            color = nextChatColor(color)
        }
        assertEquals(nuTubeChatColors.first(), color)

        var opacity = nuTubeChatOpacities.first()
        repeat(nuTubeChatOpacities.size) {
            opacity = nextChatOpacity(opacity)
        }
        assertEquals(nuTubeChatOpacities.first(), opacity)
    }

    @Test fun pollChatMaintainsRolling40LineBufferAndCancelsCleanly() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val batchNum = AtomicInteger(0)
        server.createContext("/chat") { ex ->
            val n = batchNum.incrementAndGet()
            val start = (n - 1) * 25
            val actions = (start until start + 25).joinToString(",") { i ->
                """{"addChatItemAction":{"item":{"liveChatTextMessageRenderer":{"id":"m-$i","authorName":{"simpleText":"User$i"},"message":{"runs":[{"text":"Line $i"}]}}}}}"""
            }
            val nextTimeout = if (n >= 2) 5_000 else 25
            val body = """{"continuationContents":{"liveChatContinuation":{"continuations":[{"timedContinuationData":{"continuation":"k-$n","timeoutMs":$nextTimeout}}],"actions":[$actions]}}}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = NuTubeLiveChatClient(
                client = OkHttpClient(),
                endpoint = "http://127.0.0.1:${server.address.port}/chat",
                minTimeoutMs = 20L,
            )
            var latest: List<NuTubeChatLine> = emptyList()
            val job = launch {
                client.pollChat("initial-key") { latest = it }
            }
            val deadline = System.currentTimeMillis() + 3_000L
            while ((batchNum.get() < 2 || latest.size < 40) && System.currentTimeMillis() < deadline) {
                delay(20)
            }
            job.cancelAndJoin()
            assertEquals(40, latest.size)
            assertEquals("m-49", latest.last().id)
            assertEquals("m-10", latest.first().id)
        } finally {
            server.stop(0)
        }
    }
}
