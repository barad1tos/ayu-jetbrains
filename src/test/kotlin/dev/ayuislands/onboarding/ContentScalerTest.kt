package dev.ayuislands.onboarding

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.Font
import javax.swing.Box
import kotlin.test.Test
import kotlin.test.assertEquals

class ContentScalerTest {
    private val scaler = ContentScaler()

    // --- Label font scaling ---

    @Test
    fun `label font scales with factor`() {
        val label = JBLabel("Test")
        val baseFontPx = 14
        scaler.registerLabel(label, baseFontPx, Font.BOLD)

        scaler.apply(1.0f)

        val expectedSize = JBUI.scale(baseFontPx).toFloat()
        assertEquals(expectedSize, label.font.size2D)
        assertEquals(Font.BOLD, label.font.style)
    }

    @Test
    fun `label font at half scale`() {
        val label = JBLabel("Test")
        val baseFontPx = 20
        scaler.registerLabel(label, baseFontPx, Font.PLAIN)

        scaler.apply(0.5f)

        val expectedSize = JBUI.scale((baseFontPx * 0.5f).toInt()).toFloat()
        assertEquals(expectedSize, label.font.size2D)
    }

    @Test
    fun `label font never goes below MIN_FONT_PX of 6`() {
        val label = JBLabel("Tiny")
        val baseFontPx = 8
        scaler.registerLabel(label, baseFontPx, Font.PLAIN)

        // 8 * 0.1 = 0.8 -> toInt() = 0, coerceAtLeast(6) = 6
        scaler.apply(0.1f)

        val expectedSize = JBUI.scale(6).toFloat()
        assertEquals(expectedSize, label.font.size2D)
    }

    @Test
    fun `label font at scale where raw value equals MIN_FONT_PX`() {
        val label = JBLabel("Edge")
        val baseFontPx = 12
        scaler.registerLabel(label, baseFontPx, Font.ITALIC)

        // 12 * 0.5 = 6 -> exactly MIN_FONT_PX
        scaler.apply(0.5f)

        val expectedSize = JBUI.scale(6).toFloat()
        assertEquals(expectedSize, label.font.size2D)
        assertEquals(Font.ITALIC, label.font.style)
    }

    @Test
    fun `label font preserves style across rescales`() {
        val label = JBLabel("Styled")
        scaler.registerLabel(label, 16, Font.BOLD)

        scaler.apply(1.0f)
        assertEquals(Font.BOLD, label.font.style)

        scaler.apply(0.5f)
        assertEquals(Font.BOLD, label.font.style)
    }

    // --- Gap strut scaling ---

    @Test
    fun `vertical gap strut scales height`() {
        val strut = Box.createVerticalStrut(20)
        scaler.registerGap(strut, 20, horizontal = false)

        scaler.apply(0.5f)

        val expectedPx = JBUI.scale(10)
        assertEquals(0, strut.preferredSize.width)
        assertEquals(expectedPx, strut.preferredSize.height)
        assertEquals(0, strut.minimumSize.width)
        assertEquals(expectedPx, strut.minimumSize.height)
        assertEquals(Short.MAX_VALUE.toInt(), strut.maximumSize.width)
        assertEquals(expectedPx, strut.maximumSize.height)
    }

    @Test
    fun `horizontal gap strut scales width`() {
        val strut = Box.createHorizontalStrut(30)
        scaler.registerGap(strut, 30, horizontal = true)

        scaler.apply(0.5f)

        val expectedPx = JBUI.scale(15)
        assertEquals(expectedPx, strut.preferredSize.width)
        assertEquals(0, strut.preferredSize.height)
        assertEquals(expectedPx, strut.minimumSize.width)
        assertEquals(0, strut.minimumSize.height)
        assertEquals(expectedPx, strut.maximumSize.width)
        assertEquals(Short.MAX_VALUE.toInt(), strut.maximumSize.height)
    }

    @Test
    fun `vertical gap at full scale keeps base size`() {
        val strut = Box.createVerticalStrut(16)
        scaler.registerGap(strut, 16, horizontal = false)

        scaler.apply(1.0f)

        assertEquals(JBUI.scale(16), strut.preferredSize.height)
    }

    // --- clear() ---

    @Test
    fun `clear empties all registrations`() {
        val label = JBLabel("L")
        val strut = Box.createVerticalStrut(10)

        scaler.registerLabel(label, 14, Font.PLAIN)
        scaler.registerGap(strut, 10)

        scaler.clear()

        // Capture current state before apply
        val labelSizeBefore = label.font.size2D
        val strutHeightBefore = strut.preferredSize.height

        // Apply should not affect cleared registrations
        scaler.apply(0.1f)

        assertEquals(labelSizeBefore, label.font.size2D)
        assertEquals(strutHeightBefore, strut.preferredSize.height)
    }

    @Test
    fun `clear allows re-registration`() {
        val old = Box.createVerticalStrut(20)
        scaler.registerGap(old, 20)
        scaler.clear()

        val replacement = Box.createVerticalStrut(30)
        scaler.registerGap(replacement, 30)
        scaler.apply(0.5f)

        assertEquals(20, old.preferredSize.height)
        assertEquals(JBUI.scale(15), replacement.preferredSize.height)
    }
}
