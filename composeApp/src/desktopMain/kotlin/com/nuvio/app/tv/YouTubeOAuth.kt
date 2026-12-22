/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Helpers for the installed-app authorization flow. Never log codes or tokens. */
internal object YouTubeOAuth {
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun random(): String = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })
    fun challenge(verifier: String): String =
        encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun callbackCode(target: String, expectedState: String): String? = runCatching {
        val uri = URI(target)
        if (uri.isAbsolute || uri.rawPath != "/" || uri.rawFragment != null) return null
        val pairs = uri.rawQuery.orEmpty().split('&').map {
            val parts = it.split('=', limit = 2)
            URLDecoder.decode(parts[0], Charsets.UTF_8) to URLDecoder.decode(parts.getOrElse(1) { "" }, Charsets.UTF_8)
        }
        if (pairs.map { it.first }.distinct().size != pairs.size) return null
        val params = pairs.toMap()
        if (params["error"] != null || params["state"] != expectedState) return null
        params["code"]?.takeIf { it.isNotBlank() && it.length <= 2048 }
    }.getOrNull()
}
