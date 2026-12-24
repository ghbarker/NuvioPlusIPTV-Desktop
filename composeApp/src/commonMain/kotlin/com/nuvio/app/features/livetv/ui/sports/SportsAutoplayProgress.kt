package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.livetv.sports.SportsAutoplay
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_checking
import org.jetbrains.compose.resources.stringResource

/** Game Autoplay checking streams before it plays one: says so, and Back or Cancel stops it. */
@Composable
internal fun SportsAutoplayProgress() {
    val checking by SportsAutoplay.checking.collectAsStateWithLifecycle()
    if (!checking) return
    DialogSurface(onDismissRequest = SportsAutoplay::cancelPendingSelection, title = stringResource(Res.string.livetv_sports_autoplay_checking)) {
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_cancel), onClick = SportsAutoplay::cancelPendingSelection)
        }
    }
}
