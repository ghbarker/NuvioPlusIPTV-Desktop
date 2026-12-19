/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.trailer.desktop.LibMpv
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow

internal fun mediaProfile(account: String, profile: Int): String =
    MessageDigest.getInstance("SHA-256").digest("$account/$profile".encodeToByteArray())
        .take(16).joinToString("") { "%02x".format(it) }

internal fun supportedAudio(file: File) = file.isAbsolute && !file.path.startsWith("\\\\") &&
    file.extension.lowercase() in setOf("mp3", "flac", "ogg", "m4a", "wav", "aac", "opus", "wma", "aiff")

internal object MediaDesk {
    private fun worker(name: String) = Executors.newSingleThreadExecutor { job ->
        Thread(job, name).apply { isDaemon = true }
    }
    private val rooms = worker("media-room")
    private val tracks = worker("local-audio")
    private val generation = AtomicLong()
    val status = MutableStateFlow("")
    val current = MutableStateFlow<File?>(null)
    val paused = MutableStateFlow(false)
    val online = MutableStateFlow(false)

    @Synchronized fun stop() {
        generation.incrementAndGet()
        if (online.value) runCatching { NativePlayerBridge.closeMediaRoom() }
        online.value = false
        current.value = null
        paused.value = false
        status.value = ""
    }

    @Synchronized fun browse(profile: String, music: Boolean, background: Boolean) {
        stop()
        val epoch = runCatching {
            NativePlayerBridge.ensureLoaded()
            NativePlayerBridge.closeMediaRoom()
        }.getOrElse { status.value = "The Windows media player is unavailable."; return }
        val id = generation.get()
        val directory = DesktopStorage.rootDir.resolve("media").resolve(profile)
            .resolve(if (music) "music" else "videos")
        online.value = true
        rooms.execute {
            val success = runCatching {
                java.nio.file.Files.createDirectories(directory)
                NativePlayerBridge.runMediaRoom(epoch, directory.toString(), music, background)
            }.getOrDefault(false)
            synchronized(this) {
                if (id == generation.get()) {
                    online.value = false
                    if (!success) status.value = "Could not open this section. Check WebView2 Runtime."
                }
            }
        }
    }

    @Synchronized fun play(files: List<File>, start: Int, autoplay: Boolean = true, speed: Float = 1f,
                           skipSilence: Boolean = false, silentTest: Boolean = false) {
        stop()
        if (start !in files.indices) return
        val id = generation.get()
        val queue = files.drop(start).filter(::supportedAudio).let { if (autoplay) it else it.take(1) }
        tracks.execute {
            val result = runCatching {
                val api = checkNotNull(LibMpv.instance)
                for (file in queue) {
                    synchronized(this) {
                        if (generation.get() != id) return@execute
                        current.value = file
                    }
                    if (!file.isFile) error("Missing track")
                    val player = checkNotNull(api.mpv_create())
                    try {
                        val options = mutableMapOf("config" to "no", "video" to "no", "ytdl" to "no",
                            "audio-display" to "no", "sub-auto" to "no", "idle" to "yes",
                            "load-scripts" to "no", "audio-file-auto" to "no")
                        options["speed"] = speed.coerceIn(0.5f, 2f).toString()
                        if (skipSilence) options["af"] = "lavfi=[silenceremove=stop_periods=-1:stop_duration=1:stop_threshold=-55dB]"
                        if (silentTest) options["ao"] = "null"
                        options.forEach { (name, value) -> check(api.mpv_set_option_string(player, name, value) >= 0) }
                        check(api.mpv_initialize(player) >= 0)
                        if (generation.get() != id) return@execute
                        check(api.mpv_command(player, arrayOf("loadfile", file.absolutePath, "replace")) >= 0)
                        var held = false
                        while (generation.get() == id) {
                            if (held != paused.value) {
                                held = paused.value
                                api.mpv_set_property_string(player, "pause", if (held) "yes" else "no")
                            }
                            val event = api.mpv_wait_event(player, 0.1) ?: continue
                            when (event.getInt(0)) {
                                LibMpv.EVENT_SHUTDOWN -> error("Player shutdown")
                                LibMpv.EVENT_END_FILE -> {
                                    check(event.getPointer(16)?.getInt(0) != LibMpv.END_FILE_REASON_ERROR)
                                    break
                                }
                            }
                        }
                    } finally { api.mpv_terminate_destroy(player) }
                }
            }
            synchronized(this) {
                if (id == generation.get()) {
                    if (result.isFailure) status.value = "Could not play the selected audio file."
                    current.value = null
                }
            }
        }
    }
}
