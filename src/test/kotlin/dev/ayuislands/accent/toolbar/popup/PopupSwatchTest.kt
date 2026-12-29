package dev.ayuislands.accent.toolbar.popup

import com.intellij.ui.ColorUtil
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentHex
import java.awt.Color
import java.awt.Dimension
import java.awt.KeyboardFocusManager
import java.awt.event.ActionEvent
import java.awt.event.FocusEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Locks the [PopupSwatch] paint + state contract.
 *
 * Pattern-I test-seam coverage:
 *   - preferred size matches 36 x 24 JBUI-scaled,
 *   - idle paint fills the centre with `ColorUtil.fromHex(hex)`,
 *   - selected paint composites a 0.55-alpha overlay using `BORDER_RGB=0x4E5A6E`,
 *   - pressed paint composites a 0.70-alpha overlay (deeper than selected),
 *   - click invokes `onClick(hex)` exactly once (lambda-list workaround —
 *     `mockk<(String) -> Unit>(relaxed=true)` throws
 *     `UnsupportedOperationException` for Kotlin function types).
 */
class PopupSwatchTest {
    @Test
    fun `preferred size is 36 x 24 JBUI scaled`() {
        val swatch = PopupSwatch(AccentHex.unsafeOf("#FFB454"), isSelected = false, onClick = {})
        assertEquals(Dimension(JBUI.scale(36), JBUI.scale(24)), swatch.preferredSize)
        assertEquals(swatch.preferredSize, swatch.minimumSize)
    }

    @Test
    fun `idle paint fills centre pixel with accent hex`() {
        val width = JBUI.scale(36)
        val height = JBUI.scale(24)
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val swatch =
            PopupSwatch(AccentHex.unsafeOf("#FFB454"), isSelected = false, onClick = {}).apply {
                setSize(width, height)
            }
        val g2 = image.createGraphics()
        try {
            swatch.paintForTest(g2)
        } finally {
            g2.dispose()
        }
        val expected = ColorUtil.fromHex("#FFB454")
        val actual = Color(image.getRGB(width / 2, height / 2), true)
        assertColorClose(expected, actual)
    }

    @Test
    fun `selected paint composites 0_55 alpha overlay (matches AccentColorPanel)`() {
        val width = JBUI.scale(36)
        val height = JBUI.scale(24)
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val swatch =
            PopupSwatch(AccentHex.unsafeOf("#FFB454"), isSelected = true, onClick = {}).apply {
                setSize(width, height)
            }
        val g2 = image.createGraphics()
        try {
            swatch.paintForTest(g2)
        } finally {
            g2.dispose()
        }
        val accent = ColorUtil.fromHex("#FFB454")
        val border = Color(0x4E5A6E)
        val expectedR = blend(accent.red, border.red, 0.55f)
        val expectedG = blend(accent.green, border.green, 0.55f)
        val expectedB = blend(accent.blue, border.blue, 0.55f)
        val actual = Color(image.getRGB(width / 2, height / 2), true)
        assertColorClose(Color(expectedR, expectedG, expectedB), actual)
    }

    @Test
    fun `pressed paint composites 0_70 alpha overlay (deeper than selected)`() {
        val width = JBUI.scale(36)
        val height = JBUI.scale(24)
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val swatch =
            PopupSwatch(AccentHex.unsafeOf("#FFB454"), isSelected = false, onClick = {}).apply {
                setSize(width, height)
                setPressedForTest(true)
            }
        val g2 = image.createGraphics()
        try {
            swatch.paintForTest(g2)
        } finally {
            g2.dispose()
        }
        val accent = ColorUtil.fromHex("#FFB454")
        val border = Color(0x4E5A6E)
        val expectedR = blend(accent.red, border.red, 0.70f)
        val actual = Color(image.getRGB(width / 2, height / 2), true)
        // Pressed overlay must be darker than the accent-only fill — assert the red
        // component shifted measurably toward the border RGB.
        assertTrue(
            abs(actual.red - expectedR) <= 6,
            "Pressed red=${actual.red} must approach expected=$expectedR (border-tinted)",
        )
        assertTrue(actual.red < accent.red, "Pressed red ${actual.red} must be deeper than idle ${accent.red}")
    }

    @Test
    fun `setSelected flips the internal flag and triggers repaint`() {
        val swatch = PopupSwatch(AccentHex.unsafeOf("#FFB454"), isSelected = false, onClick = {})
        assertFalse(swatch.selected)
        swatch.setSelected(true)
        assertTrue(swatch.selected)
        // Repeat call must be a no-op (no double-repaint cost).
        swatch.setSelected(true)
        assertTrue(swatch.selected)
    }

    @Test
    fun `click requests the swatch once and awaits confirmed selection`() =
        SwingUtilities.invokeAndWait {
            val chosen = mutableListOf<AccentHex>()
            val swatch = newSwatch(chosen)
            swatch.click()
            assertEquals(listOf(swatch.hex), chosen)
            assertFalse(swatch.selected)
        }

    @Test
    fun `disabling cancels a press even when enabled again before release`() =
        SwingUtilities.invokeAndWait {
            for (reenableBeforeRelease in listOf(false, true)) {
                val chosen = mutableListOf<AccentHex>()
                val swatch = newSwatch(chosen)
                swatch.click {
                    isEnabled = false
                    if (reenableBeforeRelease) isEnabled = true
                }
                assertTrue(chosen.isEmpty(), "A cancelled press must not select an accent")
                swatch.isEnabled = true
                swatch.click()
                assertEquals(listOf(swatch.hex), chosen)
            }
        }

    @Test
    fun `leaving and returning cannot revive a cancelled click`() =
        SwingUtilities.invokeAndWait {
            val chosen = mutableListOf<AccentHex>()
            val swatch = newSwatch(chosen)
            swatch.click {
                val pressed = MouseEvent.BUTTON1_DOWN_MASK
                dispatchEvent(MouseEvent(this, MouseEvent.MOUSE_EXITED, 0, pressed, -1, 5, 0, false))
                dispatchEvent(MouseEvent(this, MouseEvent.MOUSE_ENTERED, 0, pressed, 5, 5, 0, false))
            }
            assertTrue(chosen.isEmpty())
            swatch.click()
            assertEquals(listOf(swatch.hex), chosen)
        }

    @Test
    fun `losing focus cancels Space and the next activation still works`() =
        SwingUtilities.invokeAndWait {
            val chosen = mutableListOf<AccentHex>()
            val swatch = newSwatch(chosen)

            fun space(key: String) {
                val binding = swatch.inputMap[KeyStroke.getKeyStroke(key)]
                swatch.actionMap[binding].actionPerformed(ActionEvent(swatch, ActionEvent.ACTION_PERFORMED, key))
            }
            space("pressed SPACE")
            KeyboardFocusManager
                .getCurrentKeyboardFocusManager()
                .redispatchEvent(swatch, FocusEvent(swatch, FocusEvent.FOCUS_LOST))
            space("released SPACE")
            assertTrue(chosen.isEmpty())
            space("pressed SPACE")
            space("released SPACE")
            assertEquals(listOf(swatch.hex), chosen)
            assertFalse(swatch.selected)
        }

    @Test
    fun `swatch exposes its color and a native activation action`() =
        SwingUtilities.invokeAndWait {
            val chosen = mutableListOf<AccentHex>()
            val swatch = newSwatch(chosen)
            val context = requireNotNull(swatch.accessibleContext)
            assertEquals(swatch.hex.value, context.accessibleName)
            assertTrue(context.accessibleAction.doAccessibleAction(0))
            assertEquals(listOf(swatch.hex), chosen)
        }

    private fun newSwatch(chosen: MutableList<AccentHex>) =
        PopupSwatch(AccentHex.unsafeOf("#73D0FF"), isSelected = false, onClick = chosen::add).apply {
            size = preferredSize
        }

    private fun PopupSwatch.click(whilePressed: PopupSwatch.() -> Unit = {}) {
        fun mouse(id: Int) = MouseEvent(this, id, 0L, 0, 5, 5, 1, false, MouseEvent.BUTTON1)
        dispatchEvent(mouse(MouseEvent.MOUSE_PRESSED))
        whilePressed()
        dispatchEvent(mouse(MouseEvent.MOUSE_RELEASED))
    }

    private fun blend(
        accent: Int,
        border: Int,
        alpha: Float,
    ): Int = (accent * (1f - alpha) + border * alpha).toInt().coerceIn(0, 255)

    private fun assertColorClose(
        expected: Color,
        actual: Color,
    ) {
        fun assertChannel(
            channel: String,
            wanted: Int,
            observed: Int,
        ) {
            assertTrue(abs(wanted - observed) <= COLOR_TOLERANCE, "$channel expected=$wanted actual=$observed")
        }
        assertChannel("R", expected.red, actual.red)
        assertChannel("G", expected.green, actual.green)
        assertChannel("B", expected.blue, actual.blue)
    }

    private companion object {
        // Pixel sampling on rounded swatches drifts a couple of units from the
        // ideal blend due to RoundRectangle2D anti-aliasing; 4 covers the
        // observed spread without masking a real color regression.
        const val COLOR_TOLERANCE: Int = 4
    }
}
