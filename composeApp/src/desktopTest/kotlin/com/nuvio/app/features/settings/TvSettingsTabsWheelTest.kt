package com.nuvio.app.features.settings

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.nuvio.app.core.ui.NuvioTheme
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** The button row at the top of Settings is wider than a small window. */
@OptIn(ExperimentalComposeUiApi::class)
class TvSettingsTabsWheelTest {
    @Test fun thePlainWheelMovesTheButtonRow() = runBlocking {
        withContext(Dispatchers.Main) {
            val scene = ImageComposeScene(600, 120, Density(1f))
            try {
                scene.setContent {
                    NuvioTheme(darkTheme = true) {
                        TvSettingsTabs(SettingsPage.Root, TvGuideSection.All, null, { _, _ -> }, {}, null, null)
                    }
                }
                suspend fun settle() = repeat(30) { scene.render(System.nanoTime()).close(); delay(16) }
                fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
                fun first() = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
                    .first { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Search settings" } == true
                    }.boundsInRoot
                settle()
                val row = first()
                val before = row.left
                val over = Offset(300f, row.center.y)
                scene.sendPointerEvent(PointerEventType.Move, over, type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Scroll, over, scrollDelta = Offset(0f, 2f), type = PointerType.Mouse)
                settle()
                assertTrue(first().left < before || first().width < row.width, "the row moved: $row to ${first()}")
            } finally {
                scene.close()
            }
        }
    }
}
