package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.extensions.PluginDescriptor
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import dev.ayuislands.AyuPlugin
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.whatsnew.ShowWhatsNewButton
import dev.ayuislands.whatsnew.WhatsNewImagePanel
import dev.ayuislands.whatsnew.WhatsNewManifestLoader
import dev.ayuislands.whatsnew.WhatsNewPanel
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.verify
import java.awt.BorderLayout
import java.awt.Container
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.util.function.Predicate
import javax.accessibility.AccessibleRole
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JRootPane
import javax.swing.JScrollPane
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.event.AncestorEvent
import javax.swing.plaf.basic.BasicHTML
import javax.swing.text.View

class WhatsNewPanelTest : BasePlatformTestCase() {
    fun testProfileStepsReflow() =
        withPage { host, page ->
            val components = UIUtil.uiTraverser(page)
            val scroll = checkNotNull(components.filter(JScrollPane::class.java).single())
            val images = components.filter(WhatsNewImagePanel::class.java).toList()
            val bodies = components.filter(JLabel::class.java).filter { it.text.startsWith("<html>") }.toList()
            assertEquals(3, images.size)
            assertEquals(3, bodies.size)
            val widths = mutableListOf<Int>()
            for (width in listOf(900, 402, 519, 1440, 402, 900)) {
                layoutPage(host, width)
                val viewport = scroll.viewport
                assertTrue("Overflow at $width", viewport.viewSize.width <= viewport.extentSize.width)
                assertFalse(scroll.horizontalScrollBar.isVisible)
                for (image in images) {
                    val bounds = SwingUtilities.convertRectangle(image.parent, image.bounds, viewport.view)
                    assertTrue(bounds.width > 0 && bounds.x >= 0 && bounds.maxX <= viewport.extentSize.width)
                    assertEquals(image.preferredSize, image.size)
                }
                for (body in bodies) {
                    val view = body.getClientProperty(BasicHTML.propertyKey) as View
                    assertTrue(body.height >= view.getPreferredSpan(View.Y_AXIS).toInt())
                    assertTrue(body.font.size >= 13)
                }
                widths.add(images.first().width)
            }
            assertTrue(widths[1] < widths[2] && widths[2] < widths[0])
            assertEquals(widths[0], widths[3])
            assertEquals(widths[1], widths[4])
            assertEquals(widths.first(), widths.last())
        }

    fun testReleaseCaptionsFit() {
        for (version in listOf("2.5.0", "2.6.0", "2.7.0", VERSION)) {
            withPage(version) { host, page ->
                for (width in listOf(900, 402, 320, 900)) {
                    layoutPage(host, width)
                    assertCaptionsFit(page, version)
                }
            }
        }
    }

    private fun assertCaptionsFit(
        page: WhatsNewPanel,
        version: String,
    ) {
        val labels = UIUtil.uiTraverser(page).filter(JLabel::class.java).toList()
        assertTrue(labels.isNotEmpty())
        for (label in labels.filterNot { it.text.isNullOrEmpty() }) {
            val bounds = SwingUtilities.convertRectangle(label.parent, label.bounds, page)
            val needed = label.preferredSize
            val message = "$version at ${page.width}, ${label.text} needs $needed, got $bounds"
            assertTrue(message, bounds.x >= 0 && bounds.maxX <= page.width)
            assertTrue(message, bounds.width >= needed.width && bounds.height >= needed.height)
        }
    }

    fun testClickTargetsSettingsId() =
        withPage { host, page ->
            layoutPage(host, 402)
            val service = replaceSettings()
            val button = checkNotNull(UIUtil.uiTraverser(page).filter(ShowWhatsNewButton::class.java).first())
            val actions = listOf(MouseEvent.MOUSE_ENTERED, MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)
            for (id in actions) {
                button.dispatchEvent(MouseEvent(button, id, 0L, 0, 4, 4, 4, 4, 1, false, MouseEvent.BUTTON1))
            }
            val selection = slot<Predicate<in Configurable>>()
            verify(exactly = 1) { service.showSettingsDialog(project, capture(selection), null) }
            val settings = mockk<SearchableConfigurable>()
            val targetId = checkNotNull(WhatsNewManifestLoader.load(VERSION)?.ctaOpenSettingsTargetId)
            every { settings.id } returns targetId
            assertTrue(selection.captured.test(settings))
            every { settings.id } returns "other"
            assertFalse(selection.captured.test(settings))
        }

    fun testAccessibleButtonKeys() =
        withPage { host, page ->
            layoutPage(host, 402)
            val service = replaceSettings()
            val buttons = UIUtil.uiTraverser(page).filter(ShowWhatsNewButton::class.java).toList()
            assertEquals(2, buttons.size)
            for (button in buttons) {
                assertEquals(AccessibleRole.PUSH_BUTTON, button.accessibleContext.accessibleRole)
                assertTrue(!button.accessibleContext.accessibleName.isNullOrBlank())
                assertTrue(button.isFocusable)
                assertTrue(page.bounds.contains(SwingUtilities.convertRectangle(button.parent, button.bounds, page)))
                for (key in listOf("ENTER", "SPACE")) {
                    for (stroke in listOf(key, "released $key")) {
                        val binding = checkNotNull(button.inputMap.get(KeyStroke.getKeyStroke(stroke))) { stroke }
                        val action = button.actionMap.get(binding)
                        action.actionPerformed(ActionEvent(button, ActionEvent.ACTION_PERFORMED, stroke))
                    }
                }
            }
            verify(exactly = 2) { service.showSettingsDialog(project, any<Predicate<in Configurable>>(), null) }
        }

    private fun replaceSettings(): ShowSettingsUtil {
        val service = mockk<ShowSettingsUtil>(relaxed = true)
        ApplicationManager.getApplication().replaceService(ShowSettingsUtil::class.java, service, testRootDisposable)
        return service
    }

    private fun withPage(
        version: String = VERSION,
        checkPage: (JPanel, WhatsNewPanel) -> Unit,
    ) {
        val descriptor = mockk<PluginDescriptor>()
        every { descriptor.version } returns version
        mockkObject(AyuPlugin, AccentContext.Companion) {
            every { AyuPlugin.findLoadedPlugin(AyuPlugin.ID) } returns descriptor
            every { AccentContext.detect() } returns null
            val page = WhatsNewPanel(project)
            val root = JRootPane().apply { contentPane.add(page) }
            val host = JPanel(BorderLayout()).apply { add(root) }
            try {
                host.addNotify()
                // A headless root has no window to deliver the editor attachment event.
                val attached = AncestorEvent(page, AncestorEvent.ANCESTOR_ADDED, page, page.parent)
                page.ancestorListeners.forEach { it.ancestorAdded(attached) }
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                assertEquals(3, page.componentCount)
                checkPage(host, page)
            } finally {
                page.dispose()
                host.removeNotify()
            }
        }
    }

    private fun layoutPage(
        host: JPanel,
        width: Int,
    ) {
        host.setSize(width, 820)
        repeat(3) {
            host.validate()
            UIUtil.uiTraverser(host).filter(Container::class.java).forEach(Container::doLayout)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        }
    }

    private companion object {
        const val VERSION = "3.0.0-preview"
    }
}
