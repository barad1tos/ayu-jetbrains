package dev.ayuislands.integration

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.JBColor
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.onboarding.FreeOnboardingPanel
import dev.ayuislands.onboarding.FreeOnboardingVirtualFile
import dev.ayuislands.onboarding.OnboardingFontActions
import dev.ayuislands.onboarding.OnboardingVirtualFile
import dev.ayuislands.onboarding.PremiumOnboardingPanel
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Container
import java.awt.Dimension
import java.awt.Rectangle
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JRootPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.event.AncestorEvent
import kotlin.math.abs

class OnboardingRenderingTest : BasePlatformTestCase() {
    fun testWelcomeHasNativeTextInBothEditors() {
        for (panel in editors()) {
            val children = panel.descendants()
            val title = children.single { it.accessibleContext?.accessibleName == "Ayu Islands" }
            val left = SwingUtilities.convertPoint(title, 0, 0, panel).x
            val right = panel.width - left - title.preferredSize.width
            assertTrue("Wordmark margins are $left and $right", abs(left - right) <= 1)
            val labels = children.filterIsInstance<JLabel>()
            assertTrue(labels.any { it.text == "Unified aesthetic engine for every JetBrains IDE" })
        }
    }

    fun testRestoredEditorShowsTheEntireButtonRow() {
        for (panel in editors()) {
            val root = JRootPane().apply { contentPane.add(panel) }
            val host = JPanel(BorderLayout()).apply { add(root) }
            try {
                host.addNotify()
                for (size in listOf(Dimension(1330, 1072), Dimension(402, 360), Dimension(1330, 1072))) {
                    host.size = size
                    repeat(3) {
                        host.validate()
                        layoutTree(host)
                        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                    }
                }
                val actions = panel.descendants().filterIsInstance<JLabel>().filter { it.text in ACTIONS }
                assertEquals(ACTIONS.size, actions.size)
                for (label in actions) {
                    val button = label.parent as JComponent
                    assertEquals(panel.javaClass.simpleName, Rectangle(button.size), button.visibleRect)
                }
            } finally {
                host.removeNotify()
            }
        }
    }

    fun testDarkIdeKeepsCardTextReadable() {
        val bright = JBColor.isBright()
        val foreground = UIManager.put("Label.foreground", Color(0xCCCAC2))
        val background = UIManager.put("List.background", Color(0x191A1C))
        try {
            JBColor.setDark(true)
            for (panel in editors()) {
                val cards = panel.descendants().filterIsInstance<JLabel>().filter { it.text in CARD_TEXT }
                assertTrue(cards.any { it.text == "Feedback" })
                for (label in cards) {
                    val card = label.parent
                    assertReadable(label, panel)
                    card.dispatchEvent(MouseEvent(card, MouseEvent.MOUSE_ENTERED, 0L, 0, 5, 5, 0, false))
                    assertReadable(label, panel)
                    card.dispatchEvent(MouseEvent(card, MouseEvent.MOUSE_EXITED, 1L, 0, -1, -1, 0, false))
                }
            }
        } finally {
            JBColor.setDark(!bright)
            UIManager.put("Label.foreground", foreground)
            UIManager.put("List.background", background)
        }
    }

    private fun assertReadable(
        label: JLabel,
        panel: JPanel,
    ) {
        val card = label.parent
        val point = SwingUtilities.convertPoint(card, 6, card.height / 2, panel)
        val fill = Color(paint(panel, 1).getRGB(point.x, point.y))
        val ratio = WcagForeground.contrastRatio(label.foreground, fill)
        val minimum = WcagForeground.TextTarget.PRIMARY_TEXT.minRatio
        assertTrue("${label.text} contrast is $ratio", ratio >= minimum)
    }

    fun testVariantPreviewHasAVisibleOutlineAndRestoresTheSkyOnExit() {
        val panel = editors().first()
        val labels = panel.descendants().filterIsInstance<JLabel>()
        val sky = paint(panel, 1).getRGB(64, 32)
        val previews =
            listOf("Mirage", "Dark", "Light").map { name ->
                val card = labels.single { it.text == name }.parent
                val point = SwingUtilities.convertPoint(card, 0, card.height / 2, panel)
                card.dispatchEvent(MouseEvent(card, MouseEvent.MOUSE_ENTERED, 0L, 0, 5, 5, 0, false))
                val image = paint(panel, 1)
                val edge = Color(image.getRGB(point.x, point.y))
                val fill = Color(image.getRGB(point.x + 6, point.y))
                val contrast = WcagForeground.contrastRatio(edge, fill)
                assertTrue("$name hover contrast is $contrast", contrast >= WcagForeground.TextTarget.ICON.minRatio)
                card.dispatchEvent(MouseEvent(card, MouseEvent.MOUSE_EXITED, 1L, 0, -1, -1, 0, false))
                assertEquals(sky, paint(panel, 1).getRGB(64, 32))
                image.getRGB(64, 32)
            }
        assertEquals(3, previews.distinct().size)
    }

    fun testLandscapeKeepsSharpEdgesAtBothDisplayScales() {
        val panel = editors().first()
        for (scale in 1..2) {
            val image = paint(panel, scale)
            // At thumbnail resolution the island and sun merge into a smooth gradient.
            val center = image.width / 2
            val radius = image.width / 10
            val sharpRows =
                (0 until image.height / 4).count { y ->
                    (center - radius..center + radius).any { x ->
                        val red = Color(image.getRGB(x, y)).red
                        abs(red - Color(image.getRGB(x - 1, y)).red) >= 45
                    }
                }
            assertTrue("Only $sharpRows sharp rows at ${scale}x", sharpRows >= 8 * scale)
        }
    }

    private fun editors(): List<JPanel> =
        listOf(
            FreeOnboardingPanel(project, FreeOnboardingVirtualFile()) { _, _ -> error("Unexpected choice") },
            PremiumOnboardingPanel(
                project,
                OnboardingVirtualFile(),
                OnboardingFontActions({ false }, {}, { _, _, _ -> error("Unexpected install") }),
                { _, _, _ -> error("Unexpected preset") },
            ) { true },
        ).onEach { panel ->
            panel.setSize(1330, 1072)
            val event = AncestorEvent(panel, AncestorEvent.ANCESTOR_ADDED, panel, panel)
            panel.ancestorListeners.forEach { it.ancestorAdded(event) }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            layoutTree(panel)
        }

    private fun layoutTree(container: Container) {
        container.doLayout()
        container.components.filterIsInstance<Container>().forEach(::layoutTree)
    }

    private fun Container.descendants(): List<JComponent> =
        components.filterIsInstance<JComponent>().flatMap { listOf(it) + it.descendants() }

    private fun paint(
        component: Container,
        scale: Int,
    ): BufferedImage {
        val image = BufferedImage(component.width * scale, component.height * scale, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.scale(scale.toDouble(), scale.toDouble())
            component.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image
    }

    private companion object {
        val ACTIONS = setOf("Keep defaults", "Open Settings")
        val CARD_TEXT =
            setOf("Mirage", "Dark", "Light", "Warm blue twilight", "Soft glow", "Maple Mono", "Auto-Rotate", "Feedback")
    }
}
