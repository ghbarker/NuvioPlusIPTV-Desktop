/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.downloads

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Remuxes ordinary, unencrypted single-track MP4 files without decoding.
 * Fragmented files and unsupported sample entries are rejected. */
internal object WindowsMp4Mux {
    private data class Box(val type: String, val bytes: ByteArray)
    private data class Extent(val type: String, val offset: Long, val size: Long, val header: Int)
    private data class Mapping(val oldStart: Long, val oldEnd: Long, val newStart: Long)
    private const val MAX_MOOV = 128 * 1024 * 1024
    private fun buffer(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
    private fun u32(bytes: ByteArray, offset: Int): Long = buffer(bytes).getInt(offset).toLong() and 0xffffffffL
    private fun put32(bytes: ByteArray, offset: Int, value: Long) {
        require(value in 0..0xffffffffL)
        buffer(bytes).putInt(offset, value.toInt())
    }
    private fun box(type: String, body: ByteArray): ByteArray {
        require(type.length == 4 && body.size <= Int.MAX_VALUE - 8)
        return ByteBuffer.allocate(body.size + 8).putInt(body.size + 8)
            .put(type.toByteArray(Charsets.ISO_8859_1)).put(body).array()
    }
    private fun children(data: ByteArray): List<Box> {
        val out = mutableListOf<Box>()
        var pos = 0
        while (pos < data.size) {
            require(data.size - pos >= 8)
            val size = u32(data, pos)
            require(size >= 8 && size <= data.size - pos)
            val type = String(data, pos + 4, 4, Charsets.ISO_8859_1)
            out += Box(type, data.copyOfRange(pos + 8, pos + size.toInt()))
            pos += size.toInt()
        }
        return out
    }
    private fun pack(boxes: List<Box>): ByteArray = ByteArrayOutputStream().use { out ->
        boxes.forEach { out.write(box(it.type, it.bytes)) }
        out.toByteArray()
    }
    private fun extents(file: RandomAccessFile): List<Extent> {
        val result = mutableListOf<Extent>()
        var pos = 0L
        while (pos < file.length()) {
            require(file.length() - pos >= 8)
            file.seek(pos)
            val size32 = file.readInt().toLong() and 0xffffffffL
            val type = ByteArray(4).also(file::readFully).toString(Charsets.ISO_8859_1)
            val header = if (size32 == 1L) 16 else 8
            require(size32 != 0L)
            val size = when (size32) { 0L -> file.length() - pos; 1L -> file.readLong(); else -> size32 }
            require(size >= header && size <= file.length() - pos)
            result += Extent(type, pos, size, header)
            pos += size
        }
        return result
    }
    private fun readBody(file: RandomAccessFile, extent: Extent): ByteArray {
        val size = extent.size - extent.header
        require(size <= MAX_MOOV)
        return ByteArray(size.toInt()).also { file.seek(extent.offset + extent.header); file.readFully(it) }
    }
    private fun timescale(mvhd: ByteArray): Long {
        require(mvhd.size >= 24)
        val version = mvhd[0].toInt()
        require(version == 0 || version == 1)
        return u32(mvhd, if (version == 0) 12 else 20).also { require(it > 0) }
    }
    private fun track(data: ByteArray, kind: String, id: Long, maps: List<Mapping>, fromScale: Long, toScale: Long): ByteArray {
        val parts = children(data)
        require(parts.none { it.type == "tref" })
        var offsets = 0
        var handler = false
        var sample = false
        fun rewrite(list: List<Box>): List<Box> = list.map { part ->
            val b = part.bytes.copyOf()
            when (part.type) {
                "tkhd" -> {
                    require(b.size >= 32)
                    val version = b[0].toInt()
                    require(version == 0 || version == 1)
                    put32(b, if (version == 0) 12 else 20, id)
                    val d = if (version == 0) 20 else 28
                    if (fromScale != toScale) {
                        val duration = if (version == 0) u32(b, d) else buffer(b).getLong(d)
                        val converted = (duration.toDouble() * toScale / fromScale).toLong()
                        if (version == 0) put32(b, d, converted) else buffer(b).putLong(d, converted)
                    }
                    Box(part.type, b)
                }
                "hdlr" -> {
                    require(b.size >= 12 && String(b, 8, 4, Charsets.ISO_8859_1) == kind)
                    handler = true
                    part
                }
                "stsd" -> {
                    require(b.size >= 16 && u32(b, 4) == 1L)
                    val codec = String(b, 12, 4, Charsets.ISO_8859_1)
                    require(if (kind == "vide") codec in setOf("avc1", "avc3") else codec == "mp4a")
                    sample = true
                    part
                }
                "stco", "co64" -> {
                    require(b.size >= 8)
                    val count = u32(b, 4)
                    val width = if (part.type == "stco") 4 else 8
                    require(count <= (b.size - 8) / width)
                    val mapped = LongArray(count.toInt()) { i ->
                        val at = 8 + i * width
                        val old = if (width == 4) u32(b, at) else buffer(b).getLong(at)
                        val map = maps.firstOrNull { old >= it.oldStart && old < it.oldEnd }
                            ?: error("MP4 chunk points outside media data")
                        map.newStart + old - map.oldStart
                    }
                    offsets++
                    if (width == 4 && mapped.any { it > 0xffffffffL }) {
                        val wide = ByteBuffer.allocate(8 + mapped.size * 8)
                        wide.put(b, 0, 8)
                        mapped.forEach { wide.putLong(it) }
                        Box("co64", wide.array())
                    } else {
                        mapped.forEachIndexed { i, next ->
                            if (width == 4) put32(b, 8 + i * width, next) else buffer(b).putLong(8 + i * width, next)
                        }
                        Box(part.type, b)
                    }
                }
                "edts" -> {
                    if (fromScale == toScale) part else {
                        val edits = children(b).map { edit ->
                            require(edit.type == "elst")
                            val data = edit.bytes.copyOf()
                            require(data.size >= 8)
                            val version = data[0].toInt()
                            require(version == 0 || version == 1)
                            val stride = if (version == 0) 12 else 20
                            val count = u32(data, 4)
                            require(count <= (data.size - 8) / stride)
                            repeat(count.toInt()) { i ->
                                val offset = 8 + i * stride
                                val duration = if (version == 0) u32(data, offset) else buffer(data).getLong(offset)
                                require(duration >= 0)
                                val scaled = (duration.toDouble() * toScale / fromScale).toLong()
                                if (version == 0) put32(data, offset, scaled) else buffer(data).putLong(offset, scaled)
                            }
                            Box(edit.type, data)
                        }
                        Box(part.type, pack(edits))
                    }
                }
                "mdia", "minf", "stbl" -> Box(part.type, pack(rewrite(children(b))))
                else -> part
            }
        }
        val rewritten = rewrite(parts)
        require(handler && sample && offsets == 1 && rewritten.count { it.type == "tkhd" } == 1)
        return pack(rewritten)
    }
    fun merge(video: File, audio: File, output: File, checkActive: () -> Unit = {}) {
        RandomAccessFile(video, "r").use { v -> RandomAccessFile(audio, "r").use { a ->
            val vb = extents(v); val ab = extents(a)
            require((vb + ab).none { it.type == "moof" })
            val vm = vb.single { it.type == "moov" }; val am = ab.single { it.type == "moov" }
            val ftyp = vb.first { it.type == "ftyp" }
            val vdata = vb.filter { it.type == "mdat" }; val adata = ab.filter { it.type == "mdat" }
            require(vdata.isNotEmpty() && adata.isNotEmpty())
            val vparts = children(readBody(v, vm)); val aparts = children(readBody(a, am))
            require((vparts + aparts).none { it.type == "mvex" })
            val mvhd = vparts.single { it.type == "mvhd" }.bytes.copyOf()
            val scale = timescale(mvhd)
            val audioScale = timescale(aparts.single { it.type == "mvhd" }.bytes)
            put32(mvhd, mvhd.size - 4, 3)
            var next = ftyp.size
            fun mappings(ext: List<Extent>): List<Mapping> = ext.map {
                val m = Mapping(it.offset + it.header, it.offset + it.size, next + it.header)
                next += it.size
                m
            }
            val vmap = mappings(vdata); val amap = mappings(adata)
            val vt = track(vparts.single { it.type == "trak" }.bytes, "vide", 1, vmap, scale, scale)
            val at = track(aparts.single { it.type == "trak" }.bytes, "soun", 2, amap, audioScale, scale)
            val moov = box("moov", pack(listOf(Box("mvhd", mvhd), Box("trak", vt), Box("trak", at))))
            output.outputStream().buffered().use { out ->
                fun copy(file: RandomAccessFile, e: Extent) {
                    file.seek(e.offset)
                    val buf = ByteArray(1024 * 1024)
                    var left = e.size
                    while (left > 0) {
                        checkActive()
                        val n = file.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                        require(n > 0)
                        out.write(buf, 0, n)
                        left -= n
                    }
                }
                copy(v, ftyp); vdata.forEach { copy(v, it) }; adata.forEach { copy(a, it) }; out.write(moov)
            }
        } }
    }
}
