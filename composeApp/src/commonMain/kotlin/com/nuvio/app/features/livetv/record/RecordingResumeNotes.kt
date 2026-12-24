package com.nuvio.app.features.livetv.record

import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.data.optJSONObject
import com.nuvio.app.features.livetv.data.optString
import com.nuvio.app.features.livetv.data.parseObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A recording that was still running when the app last closed. */
internal data class InterruptedRecording(
    val recording: LiveTvRecording,
    val channel: ChannelSnapshot,
    /** The schedule a catch-up save came from (as saved JSON), to set it again. */
    val schedule: String? = null,
)

/**
 * What is needed to carry on each running recording after the app or the PC restarts, as on the TV.
 * A note is written when a recording starts and removed when it ends, so one found later was cut
 * off. Kept in the app's own storage, never beside the recording: a channel link can hold a login.
 */
internal object RecordingResumeNotes {
    private const val PREFIX = "recording_resume_"
    private fun name(id: String) = "$PREFIX$id.json"

    fun write(recording: LiveTvRecording, channel: ChannelSnapshot, schedule: String? = null) {
        val note = buildJsonObject {
            put("recording", recording.toJson()); put("channel", channel.toJson()); put("dir", recording.dir)
            schedule?.let { put("schedule", it) }
        }
        runCatching { LiveTvFiles.writeSmall(LiveTvDirs.STATE, name(recording.id), note.toString()) }
    }

    fun read(id: String): InterruptedRecording? = runCatching {
        val o = parseObject(LiveTvFiles.readSmall(LiveTvDirs.STATE, name(id)) ?: return null)
        val recording = LiveTvRecording.fromJson(o.optJSONObject("recording") ?: return null, o.optString("dir")) ?: return null
        InterruptedRecording(recording, ChannelSnapshot.fromJson(o.optJSONObject("channel") ?: return null),
            o.optString("schedule").ifBlank { null })
    }.getOrNull()

    fun remove(id: String) { runCatching { LiveTvFiles.delete(LiveTvDirs.STATE, name(id)) } }

    fun ids(): List<String> = runCatching {
        LiveTvFiles.list(LiveTvDirs.STATE).filter { it.startsWith(PREFIX) && it.endsWith(".json") }
            .map { it.removePrefix(PREFIX).removeSuffix(".json") }
    }.getOrDefault(emptyList())
}
