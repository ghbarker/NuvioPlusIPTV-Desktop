/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException

private const val MUSIC_CHUNK = 1024L * 1024
private val PLAYER_RANGE = Regex("""bytes=(\d+)-(\d*)""")

/**
 * YouTube turns away a request for a whole file, and answers the same file asked for in pieces
 * (the Android player does this too). Fetches [size] bytes piece by piece and hands them on as
 * the one answer the player asked for. [onRefused] gets the status of a piece that was refused.
 */
internal class MusicChunks(
    private val pieces: OkHttpClient,
    private val size: Long,
    private val onRefused: (Int) -> Unit = {},
    private val chunk: Long = MUSIC_CHUNK,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        if (asked.method != "GET") return chain.proceed(asked)
        val range = asked.header("Range")?.let { PLAYER_RANGE.matchEntire(it) }
        val start = range?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val end = minOf(range?.groupValues?.get(2)?.toLongOrNull() ?: (size - 1), size - 1)
        if (start > end) return chain.proceed(asked)
        fun piece(from: Long) = asked.newBuilder()
            .header("Range", "bytes=$from-${minOf(from + chunk - 1, end)}").build()

        val first = chain.proceed(piece(start))
        if (first.code != 206) {
            if (!first.isSuccessful) onRefused(first.code)
            return first
        }
        val body = object : Source {
            private var current = first
            private var next = start
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (next > end) return -1L
                var count = current.body!!.source().read(sink, byteCount)
                if (count == -1L) {
                    current.close()
                    current = pieces.newCall(piece(next)).execute()
                    if (current.code != 206) {
                        onRefused(current.code)
                        throw IOException("A later part of the song was refused.")
                    }
                    count = current.body!!.source().read(sink, byteCount)
                    if (count == -1L) throw IOException("A part of the song came back empty.")
                }
                next += count
                return count
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = current.close()
        }
        return first.newBuilder().apply {
            if (range == null) {
                code(200).message("OK").removeHeader("Content-Range")
            } else {
                header("Content-Range", "bytes $start-$end/$size")
            }
            header("Accept-Ranges", "bytes")
            header("Content-Length", (end - start + 1).toString())
        }.body(body.buffer().asResponseBody(first.body!!.contentType(), end - start + 1)).build()
    }
}
