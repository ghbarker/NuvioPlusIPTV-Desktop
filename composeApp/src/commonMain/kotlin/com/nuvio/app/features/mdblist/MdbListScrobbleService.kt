package com.nuvio.app.features.mdblist

import com.nuvio.app.features.tracking.TrackingScrobbleAction
import com.nuvio.app.core.build.AppVersionPolicy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.nuvio.app.features.tracking.TrackingScrobbleEvent

class MdbListScrobbleService(
    private val api: MdbListApiClient,
    private val sync: MdbListSyncRepository
) {
    suspend fun scrobble(scope: MdbListAuthScope, action: TrackingScrobbleAction, event: TrackingScrobbleEvent) {
        if (!event.progressPercent.isFinite() || event.media.ids.toMdbListIds() == null) return
        sync.write(scope, setOf(MdbListSyncBucket.WATCHED, MdbListSyncBucket.PLAYBACK)) { snapshot ->
            val target = snapshot.mutationTarget(event.media) ?: return@write snapshot to Unit
            if (target.type == MdbListItemType.SHOW || !target.scrobbleCoordinatesResolved) return@write snapshot to Unit
            val progress = event.progressPercent.coerceIn(0.0, 100.0)
            val now = kotlin.time.Clock.System.now()
            val body = target.scrobbleBody(progress)
            val receipt = try {
                val path = if (com.nuvio.app.isDesktop) "/v2/scrobble/" else "/scrobble/"
                val payload = if (com.nuvio.app.isDesktop) body.desktopScrobble(AppVersionPolicy.displayVersionName) else body
                val response = api.post(path + action.wireValue, payload.toString(), scope)
                decodeMdbListScrobbleReceipt(response, target, action, now.toEpochMilliseconds())
            } catch (failure: MdbListApiException) {
                // NuvioTV 9706bbc25: the service has already accepted this completion.
                if (!com.nuvio.app.isDesktop || !repeatedCompletion(action, failure.status)) throw failure
                MdbListScrobbleReceipt(target, action, progress.toFloat(), now.toString(), null, acceptedAsWatch = true)
            }
            snapshot.applyScrobble(receipt) to Unit
        }
    }

    suspend fun clear(scope: MdbListAuthScope, contentId: String, season: Int?, episode: Int?) {
        sync.ensureLoaded()
        val sessions = sync.currentSnapshot()?.playback.orEmpty().filter { session ->
            contentId in session.media.ids.aliases() &&
                (season == null || episode == null || session.season == season && session.episode == episode)
        }
        for (session in sessions) {
            sync.write(scope, setOf(MdbListSyncBucket.PLAYBACK)) { snapshot ->
                val target = MdbListMutationTarget(session.type, session.media, session.season, session.episode)
                try {
                    val response = api.post("/scrobble/clear", target.scrobbleBody().toString(), scope)
                    val body = mdbListResponseElement(response.body).objectValue()
                    if (body.text("action") != "clear" || body.flag("deleted") == null) throw MdbListDecodingException()
                } catch (error: MdbListApiException) {
                    if (error.status != 404) throw error
                }
                snapshot.copy(playback = snapshot.playback.filterNot(target::matches)) to Unit
            }
        }
    }
}

// Adapted from NuvioMedia/NuvioTV 5192f2433 for the desktop client.
internal fun JsonObject.desktopScrobble(version: String): JsonObject = JsonObject(this + mapOf(
    "app_name" to JsonPrimitive("NuvioDesktop"),
    "app_version" to JsonPrimitive(version.ifBlank { "dev" }),
))

internal fun repeatedCompletion(action: TrackingScrobbleAction, status: Int?): Boolean =
    action == TrackingScrobbleAction.STOP && status == 409
