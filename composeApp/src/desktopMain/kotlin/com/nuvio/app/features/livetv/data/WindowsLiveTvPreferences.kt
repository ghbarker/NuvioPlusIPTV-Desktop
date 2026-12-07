package com.nuvio.app.features.livetv.data

import com.nuvio.app.core.storage.DesktopStorage
import com.sun.jna.platform.win32.Crypt32Util
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

internal object WindowsLiveTvPreferences {
    fun initialize() {
        val root = DesktopStorage.rootDir
        val setup = root.resolve("livetv-settings.dat")
        val device = root.resolve("livetv-device-settings.dat")
        LiveTvPreferences.installPersistence(
            load = { load(setup) },
            save = { save(setup, it) },
            loadDevice = { load(device) },
            saveDevice = { save(device, it) },
            saveAcknowledged = { data, current -> save(setup, data, current) },
        )
    }

    private fun load(path: Path): Map<String, PrefValue>? {
        if (!Files.exists(path)) return null
        val bytes = Files.readAllBytes(path)
        val clear = Crypt32Util.cryptUnprotectData(bytes)
        return try {
            parseObject(clear.decodeToString()).mapValues { (_, encoded) ->
                val (tag, value) = encoded.jsonArray
                when (tag.jsonPrimitive.content) {
                    "bool" -> PrefValue.Bool(value.jsonPrimitive.boolean)
                    "int" -> PrefValue.Int(value.jsonPrimitive.int)
                    "long" -> PrefValue.Long(value.jsonPrimitive.long)
                    "str" -> PrefValue.Str(value.jsonPrimitive.content)
                    "set" -> PrefValue.StringSet(value.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet())
                    "unavailable" -> PrefValue.UnavailableBackupSecret(value.jsonPrimitive.content)
                    else -> error("Unrecognized Windows Live TV setting")
                }
            }
        } finally { clear.fill(0) }
    }

    private fun save(path: Path, values: Map<String, PrefValue>, current: () -> Boolean = { true }): Boolean {
        if (!current()) return false
        val data = JsonObject(values.mapValues { (_, value) ->
            val (tag, content) = when (value) {
                is PrefValue.Bool -> "bool" to JsonPrimitive(value.value)
                is PrefValue.Int -> "int" to JsonPrimitive(value.value)
                is PrefValue.Long -> "long" to JsonPrimitive(value.value)
                is PrefValue.Str -> "str" to JsonPrimitive(value.value)
                is PrefValue.StringSet -> "set" to JsonArray(value.value.sorted().map(::JsonPrimitive))
                is PrefValue.UnavailableBackupSecret -> "unavailable" to JsonPrimitive(value.stored)
            }
            JsonArray(listOf(JsonPrimitive(tag), content))
        }).toString().encodeToByteArray()
        val sealed = try { Crypt32Util.cryptProtectData(data) } finally { data.fill(0) }
        val temporary = Files.createTempFile(path.parent, "livetv-settings-", ".tmp")
        try {
            FileOutputStream(temporary.toFile()).use { stream -> stream.write(sealed); stream.fd.sync() }
            if (!current()) return false
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return true
        } finally { Files.deleteIfExists(temporary) }
    }
}
