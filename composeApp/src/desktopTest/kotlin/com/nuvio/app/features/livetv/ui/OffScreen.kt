@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.nuvio.app.features.livetv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.core.ui.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** One composable drawn off screen, read by its text and clicked with a mouse. */
internal class OffScreen(private val scene: ImageComposeScene) {
    private fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
    private fun nodes() = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
    private fun texts(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
    private fun boxes(text: String) = nodes().filter { text in texts(it) }.map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }.toList()
    fun shows(text: String) = boxes(text).isNotEmpty()
    fun dump() = nodes().flatMap { texts(it) }.joinToString(" | ")

    suspend fun settle(frames: Int = 40) = repeat(frames) { scene.render(System.nanoTime()).close(); delay(16) }

    suspend fun until(what: String, ready: () -> Boolean) {
        repeat(150) { if (ready()) return; settle(5) }
        error("never: $what; on screen: ${dump()}")
    }

    /** The mouse wheel, turned down over the middle of the screen's lower part. */
    suspend fun wheelDown(at: Offset) {
        scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        repeat(10) { scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, 5f), type = PointerType.Mouse); settle(4) }
    }

    /** Clicks the lowest place [text] is written: a dialog's button rather than its title. */
    suspend fun click(text: String) {
        until("\"$text\" is shown") { shows(text) }
        settle()
        val at = boxes(text).maxBy { it.top }.center
        scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary,
            buttons = PointerButtons(isPrimaryPressed = true))
        scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
        settle()
    }
}

internal fun offScreen(content: @Composable () -> Unit, height: Int = 900, check: suspend OffScreen.() -> Unit) = runBlocking {
    withContext(Dispatchers.Main) {
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val scene = ImageComposeScene(1200, height, Density(1f)) {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                NuvioTheme(darkTheme = true) { Box(Modifier.fillMaxSize()) { content() } }
            }
        }
        try {
            OffScreen(scene).run { settle(); check() }
        } finally {
            scene.close()
        }
    }
}
