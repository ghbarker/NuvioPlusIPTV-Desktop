/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.downloads

import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.*

class WindowsMp4MuxTest {
    private fun box(type: String, body: ByteArray): ByteArray =
        ByteBuffer.allocate(body.size + 8).putInt(body.size + 8).put(type.toByteArray()).put(body).array()
    private fun fixture(kind: String, fragmented: Boolean = false): ByteArray {
        val ftyp = box("ftyp", "isom0000".toByteArray())
        val mdat = box("mdat", byteArrayOf(1, 2, 3, 4))
        val mvhd = ByteArray(100).also { ByteBuffer.wrap(it).putInt(12, 1000).putInt(16, 10000) }
        val tkhd = ByteArray(84).also { ByteBuffer.wrap(it).putInt(12, 1).putInt(20, 10000) }
        val hdlr = ByteArray(24).also { kind.toByteArray().copyInto(it, 8) }
        val stsd = ByteArray(24).also {
            ByteBuffer.wrap(it).putInt(4, 1).putInt(8, 16)
            (if (kind == "vide") "avc1" else "mp4a").toByteArray().copyInto(it, 12)
        }
        val stco = ByteArray(12).also {
            ByteBuffer.wrap(it).putInt(4, 1).putInt(8, ftyp.size + 8)
        }
        val stbl = box("stbl", box("stsd", stsd) + box("stco", stco))
        val mdia = box("mdia", box("hdlr", hdlr) + box("minf", stbl))
        val moov = box("moov", box("mvhd", mvhd) + box("trak", box("tkhd", tkhd) + mdia))
        return ftyp + mdat + moov + if (fragmented) box("moof", byteArrayOf()) else byteArrayOf()
    }
    @Test fun mergesAndRelocatesChunkOffsets() {
        val dir = Files.createTempDirectory("mp4-mux-test").toFile()
        try {
            val video = dir.resolve("video.mp4").apply { writeBytes(fixture("vide")) }
            val audio = dir.resolve("audio.mp4").apply { writeBytes(fixture("soun")) }
            val out = dir.resolve("out.mp4")
            WindowsMp4Mux.merge(video, audio, out)
            val data = out.readBytes()
            fun positions(type: String) = (4..data.size - 4).filter { i ->
                String(data, i, 4, Charsets.ISO_8859_1) == type
            }
            val chunks = positions("stco")
            assertEquals(2, chunks.size)
            assertEquals(24, ByteBuffer.wrap(data).getInt(chunks[0] + 12))
            assertEquals(36, ByteBuffer.wrap(data).getInt(chunks[1] + 12))
            assertEquals(2, positions("trak").size)
        } finally { dir.deleteRecursively() }
    }
    @Test fun rejectsFragmentedInput() {
        val dir = Files.createTempDirectory("mp4-mux-test").toFile()
        try {
            val video = dir.resolve("video").apply { writeBytes(fixture("vide", true)) }
            val audio = dir.resolve("audio").apply { writeBytes(fixture("soun")) }
            assertFails { WindowsMp4Mux.merge(video, audio, dir.resolve("out")) }
        } finally { dir.deleteRecursively() }
    }

    @Test fun realAvcAacFilesRemainPlayableWhenToolsAreProvided() {
        val ffmpeg = System.getenv("NUVIO_TEST_FFMPEG") ?: return
        val ffprobe = System.getenv("NUVIO_TEST_FFPROBE") ?: return
        val dir = Files.createTempDirectory("real-mp4-mux").toFile()
        fun run(vararg args: String): String {
            val process = ProcessBuilder(*args).directory(dir).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.waitFor(), output)
            return output
        }
        try {
            val video = dir.resolve("video.mp4")
            val audio = dir.resolve("audio.mp4")
            val result = dir.resolve("merged.mp4")
            run(ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=160x90:rate=24",
                "-t", "2", "-c:v", "libx264", "-pix_fmt", "yuv420p", video.absolutePath)
            run(ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", "2", "-c:a", "aac", audio.absolutePath)
            WindowsMp4Mux.merge(video, audio, result)
            val streams = run(ffprobe, "-v", "error", "-show_entries", "stream=codec_name",
                "-of", "default=noprint_wrappers=1:nokey=1", result.absolutePath)
            assertTrue(streams.contains("h264") && streams.contains("aac"), streams)
            run(ffmpeg, "-v", "error", "-i", result.absolutePath, "-f", "null", "-")
        } finally { dir.deleteRecursively() }
    }
}
