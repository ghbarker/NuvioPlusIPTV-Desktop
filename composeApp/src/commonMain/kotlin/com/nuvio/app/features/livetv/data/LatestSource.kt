package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.model.EpgSource
import com.nuvio.app.features.livetv.model.PlaylistSource

/**
 * The saved playlist as it is now, for a dialog that [opened] it a while ago: an update or a sync
 * may have changed its other fields meanwhile, and saving the old copy would undo that.
 */
internal fun List<PlaylistSource>.latest(opened: PlaylistSource): PlaylistSource = firstOrNull { it.id == opened.id } ?: opened

internal fun List<EpgSource>.latest(opened: EpgSource): EpgSource = firstOrNull { it.id == opened.id } ?: opened
