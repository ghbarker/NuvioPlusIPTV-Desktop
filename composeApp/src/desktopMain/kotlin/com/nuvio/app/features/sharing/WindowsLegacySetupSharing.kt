package com.nuvio.app.features.sharing

import com.nuvio.app.features.livetv.data.DnsChoice
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.MobileSetupSettings
import com.nuvio.app.features.livetv.data.PrefValue
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Native options written in the older Mobile setup format and also implemented on Windows. */
internal object WindowsLegacySetupSharing {
    private val portableNames = setOf(
        "dns_choice",
        "selected_app_language",
        "preferred_subtitle_auto_sync_on_start",
        "auto_sync_aggressive_mode",
        "auto_sync_tolerance_ms",
        "library_display_settings_payload",
        "season_view_mode",
        "discover_catalog_key",
        "show_addon_logo",
        "intro_submit_enabled",
        "use_legacy_player_layout",
    )

    private val fields = SharingCatalog.fields.filter { it.canBridge && WindowsSharingKeys.key(it) != null }
        .mapNotNull { field ->
            val name = if (field.owner == "native:livetv_dns") "dns_choice" else field.key
            name.takeIf { it in portableNames }?.let { it to field }
        }.groupBy({ it.first }, { it.second })

    data class Pending(
        val profile: Int,
        val fields: List<SharingField>,
        val values: Map<String, JsonElement>,
        val consumed: Boolean,
    )

    fun isProfileBound(wire: String): Boolean {
        val name = wire.removePrefix(MobileSetupSettings.PREFIX).substringBefore("_profile_")
        return wire.startsWith(MobileSetupSettings.PREFIX) && fields[name]?.firstOrNull()?.profiled == true
    }

    fun restore(
        wire: String,
        raw: JsonElement,
        roster: Map<Int, String>,
        rules: SharingRules,
        addressedByGranular: (Int, SharingField) -> Boolean,
    ): Pending? {
        if (!wire.startsWith(MobileSetupSettings.PREFIX)) return null
        val key = wire.removePrefix(MobileSetupSettings.PREFIX)
        val name = key.substringBefore("_profile_")
        val fields = fields[name] ?: return null
        val profile = if (fields.first().profiled) {
            val identity = key.substringAfter("_profile_", "").takeIf(String::isNotBlank) ?: return null
            roster.entries.firstOrNull { it.value == identity }?.key ?: return null
        } else {
            if (key != name) return null
            1
        }
        val typed = raw as? JsonObject ?: return null
        val type = WindowsSharingKeys.key(fields.first())?.type ?: return null
        if (!SharingSnapshot.valid(typed) || typed["t"]?.jsonPrimitive?.content != type) return null
        if (name == "dns_choice" && DnsChoice.entries.none { it.name == typed["v"]?.jsonPrimitive?.content }) return null
        val allowed = fields.filter { !rules.isManaged(it, profile) && rules.canSync(it, profile) && !addressedByGranular(profile, it) }
        val values = runCatching { SharingSnapshot.readMany(typed, allowed) }.getOrNull() ?: return null
        val present = allowed.filter { it.id in values }
        if (present.isEmpty()) return null
        val hasSiblings = present.first().path.isNotEmpty()
        val consumed = !hasSiblings || runCatching {
            val remainder = SharingSnapshot.patch(typed, present, emptyMap())
            remainder == null
        }.getOrDefault(false)
        return Pending(profile, present, values, consumed)
    }

    fun export(roster: Map<Int, String>, rules: SharingRules): Map<String, JsonElement> = buildMap {
        for ((name, group) in fields) {
            val slots = if (group.first().profiled) roster.keys else setOf(1)
            for (profile in slots) {
                val selected = group.filter { !rules.isManaged(it, profile) && rules.canSync(it, profile) }
                val values = SharingPlatform.read(profile, selected)
                if (values.isEmpty()) continue
                val wire = if (group.first().profiled) {
                    val identity = roster[profile]?.takeIf(String::isNotBlank) ?: continue
                    MobileSetupSettings.profileKey(name, identity)
                } else MobileSetupSettings.PREFIX + name
                val root = if (selected.first().path.isEmpty()) values[selected.first().id] else {
                    // Parts belonging to a different platform remain opaque in the Live TV setup.
                    val stored = (LiveTvPreferences.rawData.value[wire] as? PrefValue.Str)?.value?.let(SharingValue::encode)
                    runCatching { SharingSnapshot.patch(stored, selected, values) }.getOrNull()
                }
                if (root != null) put(wire, root)
            }
        }
    }
}
