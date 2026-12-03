package chronos.reminders.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Pixmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class EditorDrawerTest {
    @Test fun narrowDrawerSlidesBothWaysAndFadesItsScrim() = withScene(width = 600) {
        assertEquals(Color.White.toArgb(), pixel(300, 8))
        open = true
        advance(96)
        val entering = topEdge()
        assertTrue(entering in 30..(Height - 1), "intermediate vertical edge: $entering")
        val fading = pixel(300, 8)
        advance(352)
        val settled = topEdge()
        val shaded = pixel(300, 8)
        assertTrue(settled < entering)
        assertTrue((shaded and 255) < (fading and 255))
        assertTrue((fading and 255) < 255)

        open = false
        advance(96)
        assertTrue(topEdge() in (settled + 1)..(Height - 1))
        advance(352)
        assertEquals(-1, topEdge())
        assertEquals(Color.White.toArgb(), pixel(300, 8))
    }

    @Test fun wideDrawerSlidesAndInterruptedExitKeepsTheDraftAcrossResize() = withScene(width = 960) {
        open = true
        advance(96)
        val entering = leftEdge()
        assertTrue(entering in 561..959, "intermediate horizontal edge: $entering")
        advance(352)
        val settled = leftEdge()
        assertTrue(settled in 1 until entering)
        edit(840, 250)
        assertEquals(Edited.toArgb(), pixel(840, 250))

        open = false
        advance(96)
        assertTrue(leftEdge(Edited) in (settled + 1)..959, "draft stays visible during exit")
        open = true
        width = 600
        advance(640)
        assertEquals(Edited.toArgb(), pixel(300, 250), "resize and reverse the exit without recreating the form")
        open = false
        advance(640)
        open = true
        advance(640)
        assertEquals(Panel.toArgb(), pixel(300, 250), "a completed close disposes the draft")
    }

    private fun withScene(width: Int, test: Harness.() -> Unit) {
        val harness = Harness(width)
        try { harness.advance(16); harness.test() } finally { harness.scene.close() }
    }

    private class Harness(initialWidth: Int) {
        var width by mutableIntStateOf(initialWidth)
        var open by mutableStateOf(false)
        private var ms = 0L
        val scene = ImageComposeScene(width = 960, height = Height, coroutineContext = Dispatchers.Unconfined) {
            MaterialTheme(colorScheme = lightColorScheme(surfaceContainerLow = Panel, outlineVariant = Panel, scrim = Color.Black)) {
                Box(Modifier.size(width.dp, Height.dp)) {
                    EditorDrawer(open = open, canClose = true, onClose = { open = false }, editor = {
                        var edited by remember { mutableStateOf(false) }
                        Box(Modifier.fillMaxSize().background(if (edited) Edited else Panel)
                            .clickable(interactionSource = null, indication = null) { edited = true })
                    }) { Box(Modifier.fillMaxSize().background(Color.White)) }
                }
            }
        }

        fun advance(millis: Int) {
            repeat(millis / 16) { ms += 16; scene.render(ms * 1_000_000).close() }
        }

        fun edit(x: Int, y: Int) {
            val point = Offset(x.toFloat(), y.toFloat())
            scene.sendPointerEvent(PointerEventType.Press, point, button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, point, button = PointerButton.Primary)
            advance(32)
        }

        private fun <T> frame(look: (Pixmap) -> T): T = scene.render(ms * 1_000_000).use { image ->
            requireNotNull(image.peekPixels()).use(look)
        }

        fun pixel(x: Int, y: Int): Int = frame { it.getColor(x, y) }
        fun topEdge(): Int = frame { p -> (0 until Height).firstOrNull { p.getColor(300, it) == Panel.toArgb() } ?: -1 }
        fun leftEdge(fill: Color = Panel): Int = frame { p -> (1 until width).firstOrNull { p.getColor(it, 250) == fill.toArgb() } ?: -1 }
    }

    private companion object {
        const val Height = 480
        val Panel = Color.Blue
        val Edited = Color.Magenta
    }
}
