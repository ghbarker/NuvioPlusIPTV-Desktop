/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.*

class TvYouTubeAuthTest {
    @Test fun parseBaseJsUrlSupportsAllThreeTvHtmlPatterns() {
        val html1 = """<script id="base-js" src="/s/_/kabuki/_/js/k=kabuki.base.en_US/dg=0/m=base"></script>"""
        assertEquals(
            "https://www.youtube.com/s/_/kabuki/_/js/k=kabuki.base.en_US/dg=0/m=base",
            TvYouTubeAuth.parseBaseJsUrl(html1),
        )

        val html2 = """<script>var a=document.createElement('script');a.src = '/s/_/kabuki/_/js/k=abc/m=base';</script>"""
        assertEquals(
            "https://www.youtube.com/s/_/kabuki/_/js/k=abc/m=base",
            TvYouTubeAuth.parseBaseJsUrl(html2),
        )

        val html3 = """<script>a.src = '//www.youtube.com/s/_/kabuki/modern.js'; a.id = 'base-js';</script>"""
        assertEquals(
            "https://www.youtube.com/s/_/kabuki/modern.js",
            TvYouTubeAuth.parseBaseJsUrl(html3),
        )

        assertNull(TvYouTubeAuth.parseBaseJsUrl("<html><body>No script</body></html>"))
    }

    @Test fun legacyClientUrlRewritesBasePathToMain() {
        val modern = "https://www.youtube.com/s/_/kabuki/_/js/k=kabuki.base.en_US/dg=0/rs=ABC/m=base"
        assertEquals(
            "https://www.youtube.com/s/_/kabuki/_/js/k=kabuki.base.en_US/exm=base/ed=1/rs=ABC/m=main",
            TvYouTubeAuth.legacyClientUrl(modern),
        )
    }

    @Test fun parseClientCredentialsExtractsFirstPairOnly() {
        val js = """
            var x={clientId:"111111-first.apps.googleusercontent.com",
            clientSecret:"FirstSecret123"};
            var y={clientId:"222222-second.apps.googleusercontent.com",foo:"WrongSecret999"};
        """.trimIndent()
        val creds = assertNotNull(TvYouTubeAuth.parseClientCredentials(js))
        assertEquals("111111-first.apps.googleusercontent.com", creds.clientId)
        assertEquals("FirstSecret123", creds.clientSecret)
        assertNull(TvYouTubeAuth.parseClientCredentials("var empty = {};"))
    }

    @Test fun parseAccountsListExtractsOwnerAndBrandAccountsWithPageId() {
        val json = """
            {
              "actions": [{
                "getMultiPageMenuAction": {
                  "menu": {
                    "multiPageMenuRenderer": {
                      "sections": [{
                        "accountSectionListRenderer": {
                          "header": {
                            "googleAccountHeaderRenderer": {
                              "name": {"simpleText": "Primary User"},
                              "email": {"simpleText": "user@example.com"}
                            }
                          },
                          "contents": [{
                            "accountItemSectionRenderer": {
                              "contents": [
                                {
                                  "accountItem": {
                                    "accountName": {"simpleText": "Primary User"},
                                    "accountPhoto": {"thumbnails": [{"url": "//yt3.ggpht.com/owner.jpg"}]},
                                    "isSelected": false,
                                    "serviceEndpoint": {
                                      "selectActiveIdentityEndpoint": {
                                        "supportedTokens": [
                                          {"datasyncIdToken": {"datasyncIdToken": "owner-ds-1||"}}
                                        ]
                                      }
                                    }
                                  }
                                },
                                {
                                  "accountItem": {
                                    "accountName": {"runs": [{"text": "Studio Brand"}]},
                                    "accountByline": {"simpleText": "@studiobrand"},
                                    "accountPhoto": {"thumbnails": [{"url": "https://yt3.ggpht.com/brand.jpg"}]},
                                    "isSelected": true,
                                    "serviceEndpoint": {
                                      "selectActiveIdentityEndpoint": {
                                        "supportedTokens": [
                                          {"pageIdToken": {"pageId": "109876543210"}}
                                        ]
                                      }
                                    }
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }]
            }
        """.trimIndent()

        val accounts = TvYouTubeAuth.parseAccountsList(json, "refresh-xyz")
        assertEquals(2, accounts.size)
        val owner = accounts[0]
        assertEquals("Primary User", owner.name)
        assertEquals("user@example.com", owner.detail)
        assertEquals("https://yt3.ggpht.com/owner.jpg", owner.avatarUrl)
        assertNull(owner.pageId)
        assertEquals("refresh-xyz", owner.refreshToken)

        val brand = accounts[1]
        assertEquals("Studio Brand", brand.name)
        assertEquals("@studiobrand", brand.detail)
        assertEquals("https://yt3.ggpht.com/brand.jpg", brand.avatarUrl)
        assertEquals("109876543210", brand.pageId)
    }

    @Test fun generateQrBitmapProducesValidImageAndRejectsBlank() {
        val bitmap = assertNotNull(generateQrBitmap("https://www.youtube.com/activate?user_code=ABCD-EFGH", 240))
        assertEquals(240, bitmap.width)
        assertEquals(240, bitmap.height)
        assertNull(generateQrBitmap("   "))
        assertNull(generateQrBitmap("https://youtube.com/activate", sizePx = 10))
    }

    @OptIn(ExperimentalPathApi::class)
    @Test fun fullDeviceCodeFlowWithLegacyJsFallbackAndDpapiPersistence() = runBlocking {
        val tempDir = Files.createTempDirectory("tv-auth-test")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pollCount = AtomicInteger(0)
        var refreshRequests = 0

        server.createContext("/tv") { ex ->
            val html = """<html><script id="base-js" src="/js/dg=0/m=base"></script></html>""".toByteArray()
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        server.createContext("/js/dg=0/m=base") { ex ->
            val js = "var noCredentialsHere = 1;".toByteArray()
            ex.sendResponseHeaders(200, js.size.toLong())
            ex.responseBody.use { it.write(js) }
        }
        server.createContext("/js/exm=base/ed=1/m=main") { ex ->
            val js = """var cfg={clientId:"999-tv.apps.googleusercontent.com",secret:"TvSecret99"};""".toByteArray()
            ex.sendResponseHeaders(200, js.size.toLong())
            ex.responseBody.use { it.write(js) }
        }
        server.createContext("/device/code") { ex ->
            val reqBody = ex.requestBody.bufferedReader().readText()
            assertTrue(reqBody.contains("999-tv.apps.googleusercontent.com"))
            assertTrue(reqBody.contains("ytlr::"))
            val resp = """{"user_code":"ABCD EFGH","device_code":"dev-123","verification_url":"https://www.youtube.com/activate","interval":1,"expires_in":1800}""".toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/token") { ex ->
            val reqBody = ex.requestBody.bufferedReader().readText()
            val (status, resp) = when {
                reqBody.contains("refresh_token") -> {
                    refreshRequests++
                    200 to """{"access_token":"refreshed-token","expires_in":3600}"""
                }
                pollCount.incrementAndGet() == 1 -> {
                    428 to """{"error":"authorization_pending"}"""
                }
                else -> {
                    200 to """{"access_token":"initial-access","refresh_token":"saved-refresh-1","expires_in":3600}"""
                }
            }
            val bytes = resp.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/accounts_list") { ex ->
            assertEquals("Bearer initial-access", ex.requestHeaders.getFirst("Authorization"))
            val resp = """
                {"actions":[{"getMultiPageMenuAction":{"menu":{"multiPageMenuRenderer":{"sections":[{
                  "accountSectionListRenderer":{"contents":[{"accountItemSectionRenderer":{"contents":[
                    {"accountItem":{"accountName":{"simpleText":"Living Room"},"accountByline":{"simpleText":"room@example.com"},"isSelected":true,
                      "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[{"pageIdToken":{"pageId":"555000"}}]}}}}
                  ]}}]}
                }]}}}}]}
            """.trimIndent().toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val storeFile = tempDir.resolve("auth.properties")
            fun createAuth() = TvYouTubeAuth(
                store = DesktopStorage.Store("tv-auth-fixture", storeFile),
                client = OkHttpClient(),
                tvPageUrl = "$base/tv",
                deviceCodeUrl = "$base/device/code",
                tokenUrl = "$base/token",
                accountsListUrl = "$base/accounts_list",
                minPollIntervalMs = 20L,
            )

            val auth = createAuth()
            val code = assertNotNull(auth.startDeviceCode())
            assertEquals("ABCD EFGH", code.userCode)
            assertEquals("https://www.youtube.com/activate?user_code=ABCD-EFGH", code.activateLink)

            val result = auth.pollUntilApproved(code)
            assertTrue(result.isSuccess)
            assertTrue(auth.signedIn)
            assertEquals("Living Room", auth.selectedAccount?.name)
            assertEquals("555000", auth.selectedPageId)
            assertEquals("initial-access", auth.accessToken())
            assertEquals(0, refreshRequests, "Cached initial access token should be reused")

            // Reopen from DPAPI-encrypted store and refresh access token.
            val reopened = createAuth()
            assertTrue(reopened.signedIn)
            assertEquals("Living Room", reopened.selectedAccount?.name)
            assertEquals("555000", reopened.selectedPageId)
            assertEquals("refreshed-token", reopened.accessToken())
            assertEquals(1, refreshRequests)

            reopened.signOut()
            assertFalse(reopened.signedIn)
            assertTrue(reopened.accounts.isEmpty())
            assertNull(reopened.accessToken())
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }
}
