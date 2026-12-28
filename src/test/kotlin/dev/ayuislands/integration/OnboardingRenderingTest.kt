package dev.ayuislands.integration

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.onboarding.FreeOnboardingAppearance
import dev.ayuislands.onboarding.FreeOnboardingChoice
import dev.ayuislands.onboarding.FreeOnboardingEditor
import dev.ayuislands.onboarding.FreeOnboardingPanel
import dev.ayuislands.onboarding.FreeOnboardingVirtualFile
import dev.ayuislands.onboarding.OnboardingFontActions
import dev.ayuislands.onboarding.OnboardingVirtualFile
import dev.ayuislands.onboarding.PremiumOnboardingPanel
import dev.ayuislands.onboarding.WelcomeGrid
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.awt.BorderLayout
import java.awt.Color
import java.awt.ComponentOrientation
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.FocusEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JRootPane
import javax.swing.JScrollPane
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.Timer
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
            val page = children.filterIsInstance<JScrollPane>().single()
            assertFalse("Unneeded scrollbar on first layout", page.verticalScrollBar.isVisible)
            val labels = children.filterIsInstance<JLabel>()
            assertTrue(labels.any { it.text == "Unified aesthetic engine for every JetBrains IDE" })
        }
    }

    fun testRestoredEditorShowsTheEntireButtonRow() {
        forEachWindow { panel, host ->
            host.settle(1330, 1072)
            host.settle(402, 360)
            host.settle(1330, 1072)
            val actions = panel.descendants().filterIsInstance<JLabel>().filter { it.text in ACTIONS }
            assertEquals(ACTIONS.size, actions.size)
            for (label in actions) {
                val button = label.parent as JComponent
                assertEquals(panel.javaClass.simpleName, Rectangle(button.size), button.visibleRect)
            }
        }
    }

    fun testSpaciousFormUsesTheAvailableAreaWithoutReplacingChoices() {
        forEachWindow { panel, host ->
            host.settle(1302, 1241)
            val children = panel.descendants()
            val labels = children.filterIsInstance<JLabel>().filter { it.isShowing }
            val page = children.filterIsInstance<JScrollPane>().single()
            val counts = if (panel is FreeOnboardingPanel) listOf(3, 6, 2) else listOf(4, 4, 6, 2)
            val actions = labels.filter { it.text in ACTIONS }
            for (size in listOf(Dimension(1302, 1241), Dimension(1080, 900))) {
                host.settle(size.width, size.height)
                val rows = panel.cardRows(labels)
                assertEquals(counts, rows.map { it.size })
                for (row in rows) {
                    assertEquals("Form width at $size", 960, row.last().x + row.last().width - row.first().x)
                    assertEquals((size.width - 960) / 2, row.first().x)
                    assertEquals(1, row.map { it.size }.distinct().size)
                    assertTrue(row.zipWithNext { left, right -> right.x - left.x - left.width }.all { it == 12 })
                }
                assertEquals(24, rows.last().first().y - rows[rows.lastIndex - 1].first().maxY.toInt())
                assertTrue(actions.all { it.font.size == 15 && it.parent.height >= 46 })
                assertFalse(page.verticalScrollBar.isVisible)
                assertTrue(rows.last().last().maxY <= size.height)
            }
            for (size in listOf(Dimension(1079, 900), Dimension(1080, 899), Dimension(1330, 695))) {
                host.settle(size.width, size.height)
                val first = panel.cardRows(labels).first()
                assertEquals("Compact form at $size", 760, first.last().x + first.last().width - first.first().x)
                assertTrue(actions.all { it.font.size == 13 })
            }
            host.settle(402, 360)
            assertTrue(page.verticalScrollBar.isVisible)
            host.settle(1080, 900)
            assertFalse(page.verticalScrollBar.isVisible)
            assertEquals(labels, panel.descendants().filterIsInstance<JLabel>().filter { it.isShowing })
            assertTrue(actions.all { it.font.size == 15 })
        }
    }

    fun testChoosingAThemeRevealsLargerSwatchesWithoutMovingTheActions() {
        var theme = "Darcula"
        mockkObject(AyuLaf)
        try {
            every { AyuLaf.currentThemeName(any()) } answers { theme }
            forEachWindow { panel, host ->
                if (panel !is FreeOnboardingPanel) return@forEachWindow
                host.settle(1302, 1241)
                val labels = panel.descendants().filterIsInstance<JLabel>()
                val hint = labels.single { it.text == "Choose an Ayu theme to enable accents." }
                assertTrue(hint.isShowing)
                val initial = panel.cardRows(labels)
                val neutral = panel.background.rgb
                theme = "Ayu Dark"
                panel.updateUI()
                assertEquals(Color(0x10141C).rgb, panel.background.rgb)
                host.settle(1302, 1241)
                assertFalse(hint.isShowing)
                val swatches = panel.descendants().filterIsInstance<JButton>().filter { it.isShowing }
                assertEquals(12, swatches.size)
                assertTrue(swatches.all { it.height == 44 && it.isEnabled })
                assertEquals(initial, panel.cardRows(labels))
                host.settle(402, 360)
                assertTrue(swatches.all { it.height == 38 })
                val page = panel.descendants().filterIsInstance<JScrollPane>().single()
                val viewport = page.viewport
                viewport.viewPosition = Point(0, 100)
                val light = panel.themeCard("Light")
                light.focusListeners.forEach { it.focusGained(FocusEvent(light, FocusEvent.FOCUS_GAINED)) }
                host.settle(402, 360)
                assertEquals(Point(0, 100), viewport.viewPosition)
                assertEquals(Color(0xF8F9FA).rgb, viewport.background.rgb)
                host.settle(1302, 1241)
                assertTrue(swatches.all { it.isShowing && it.height == 44 && it.isEnabled })
                assertEquals(initial, panel.cardRows(labels))
                theme = "Darcula"
                panel.updateUI()
                panel.press("ESCAPE")
                assertEquals(neutral, viewport.background.rgb)
                assertTrue(hint.isShowing)
            }
        } finally {
            unmockkObject(AyuLaf)
        }
    }

    fun testShorteningAWideEditorCropsTheLandscapeBeforeScrolling() {
        forEachWindow { panel, host ->
            // Stay in the compact layout while the space for the illustration changes.
            host.settle(1330, 899)
            val labels = panel.descendants().filterIsInstance<JLabel>().filter { it.isShowing }
            val original = panel.cardRows(labels)
            val page = panel.descendants().filterIsInstance<JScrollPane>().single()
            val height = page.viewport.view.preferredSize.height - 96
            host.settle(1330, height)
            val compact = panel.cardRows(labels)
            assertEquals(original.flatten().map { it.size }, compact.flatten().map { it.size })
            assertTrue("Bottom row below $height", compact.last().last().maxY <= height)
            assertFalse(page.verticalScrollBar.isVisible)
            host.settle(1330, 899)
            assertEquals(original, panel.cardRows(labels))
        }
    }

    fun testScrollBarKeepsItsSpaceAtTheCompactLandscapeLimit() {
        forEachWindow { panel, host ->
            val page = panel.descendants().filterIsInstance<JScrollPane>().single()
            page.verticalScrollBar.isOpaque = true
            page.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_NEVER
            host.settle(1330, 360)
            // Leave one pixel too little for the smallest landscape at the full width.
            val height = page.viewport.view.preferredSize.height - 1
            page.verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            host.setSize(1330, height)
            val widths =
                List(8) {
                    host.validate()
                    layoutTree(host)
                    page.viewport.width
                }
            assertEquals("Scrollbar kept changing the width $widths", 1, widths.takeLast(4).distinct().size)
            assertTrue(page.verticalScrollBar.isVisible)
            assertTrue(page.viewport.width < page.width)
        }
    }

    fun testRestoringHeightReleasesTheScrollBar() {
        forEachWindow { panel, host ->
            if (panel !is FreeOnboardingPanel) return@forEachWindow
            val page = panel.descendants().filterIsInstance<JScrollPane>().single()
            // A left overlay reserves a view inset on macOS too. Leave the cards in their original order.
            page.componentOrientation = ComponentOrientation.RIGHT_TO_LEFT
            for (opaque in listOf(true, false)) {
                page.verticalScrollBar.isOpaque = opaque
                // All twelve swatches fit until the scrollbar takes part of the row.
                host.settle(568, 1080)
                val height = page.viewport.view.preferredSize.height
                host.settle(568, height)
                assertFalse(page.verticalScrollBar.isVisible)
                val labels = panel.descendants().filterIsInstance<JLabel>().filter { it.isShowing }
                val rows = panel.cardRows(labels)
                host.settle(568, 360)
                assertTrue(page.verticalScrollBar.isVisible)
                host.settle(568, height)
                assertEquals("Restored height, opaque=$opaque", height, page.viewport.view.preferredSize.height)
                assertFalse(page.verticalScrollBar.isVisible)
                assertEquals(rows, panel.cardRows(labels))
            }
        }
    }

    fun testViewportInsetsDoNotOffsetTheCardEdges() {
        forEachWindow { panel, host ->
            val page = panel.descendants().filterIsInstance<JScrollPane>().single()
            // Some IntelliJ scrollbars reserve the trailing edge inside the view.
            host.settle(680, 1080)
            val labels = panel.descendants().filterIsInstance<JLabel>().filter { it.isShowing }
            val original = panel.cardRows(labels)
            val view = page.viewport.view as JComponent
            view.border = BorderFactory.createEmptyBorder(0, 0, 0, 14)
            // The cards keep 680 pixels, but the landscape spans the full editor.
            host.settle(694, 1080)
            val expanded = panel.cardRows(labels)
            assertEquals(original.first().first().width, expanded.first().first().width)
            val previousTop = original.first().first().y
            assertTrue("Landscape height did not follow the editor", expanded.first().first().y > previousTop)
            host.settle(680, 1080)
            val rows = panel.cardRows(labels)
            assertEquals(1, rows.map { it.first().x }.distinct().size)
            assertEquals(1, rows.map { it.last().maxX }.distinct().size)
        }
    }

    fun testNewFontMetricsRefitTheLandscapeWithoutResizingTheEditor() {
        forEachWindow { panel, host ->
            if (panel !is PremiumOnboardingPanel) return@forEachWindow
            host.settle(1330, 1072)
            val children = panel.descendants()
            val page = children.filterIsInstance<JScrollPane>().single()
            val title = children.filterIsInstance<JLabel>().last { it.text == "Monaspace Xenon" }
            val fonts = SwingUtilities.getAncestorOfClass(WelcomeGrid::class.java, title) as WelcomeGrid
            val height = page.viewport.view.preferredSize.height - 40
            host.settle(1330, height)
            assertFalse(page.verticalScrollBar.isVisible)
            val taller =
                fonts.components.map { cell ->
                    val size = cell.preferredSize
                    JPanel().apply { preferredSize = Dimension(size.width, size.height + 24) }
                }
            fonts.replaceCells(taller)
            host.settle(1330, height)
            assertFalse("New font row displaced the buttons", page.verticalScrollBar.isVisible)
            assertTrue(page.viewport.view.preferredSize.height <= height)
        }
    }

    fun testTallFontRowRestoresCompactSpacingUntilItFitsAgain() {
        forEachWindow { panel, host ->
            if (panel !is PremiumOnboardingPanel) return@forEachWindow
            host.settle(1080, 900)
            val children = panel.descendants()
            val page = children.filterIsInstance<JScrollPane>().single()
            val title = children.filterIsInstance<JLabel>().last { it.text == "Monaspace Xenon" }
            val fonts = SwingUtilities.getAncestorOfClass(WelcomeGrid::class.java, title) as WelcomeGrid
            val original = fonts.components.filterIsInstance<JComponent>()
            assertEquals(960, fonts.width)
            fonts.replaceCells(original.map { JPanel().apply { preferredSize = Dimension(120, 265) } })
            host.settle(1080, 900)
            assertEquals(760, fonts.width)
            assertFalse(page.verticalScrollBar.isVisible)
            fonts.replaceCells(original)
            host.settle(1080, 900)
            assertEquals(960, fonts.width)
            assertEquals(15, title.font.size)
            assertFalse(page.verticalScrollBar.isVisible)
        }
    }

    fun testWholeRowsShareEdgesAndKeepTheirTextAcrossWidths() {
        forEachWindow { panel, host ->
            for (width in listOf(1330, 680, 402, 1330)) {
                host.settle(width, 1072)
                val labels = panel.descendants().filterIsInstance<JLabel>().filter { it.isShowing }
                val trial =
                    panel.descendants().filterIsInstance<SimpleColoredComponent>().single {
                        it.accessibleContext.accessibleName == "All features unlocked for 30 days"
                    }
                assertTrue(trial.isShowing)
                assertEquals(trial.accessibleContext.accessibleName, trial.getCharSequence(false).toString())
                assertTrue(Rectangle(trial.parent.size).contains(trial.bounds))
                val rows = panel.cardRows(labels)
                assertTrue("Multiple rows at $width", rows.size > 2)
                val left = rows.first().first().x
                val right = rows.first().last().maxX
                for (row in rows) {
                    assertEquals("Left edge at $width", left, row.first().x)
                    assertEquals("Right edge at $width", right, row.last().maxX, 0.0)
                    assertEquals("Cell sizes at $width", 1, row.map { it.size }.distinct().size)
                    assertTrue("Overlapping cells at $width", row.zipWithNext { a, b -> a.maxX < b.x }.all { it })
                }
                for (label in labels.filter { !it.text.isNullOrBlank() }) {
                    val fits = label.width >= label.preferredSize.width && label.height >= label.preferredSize.height
                    assertTrue("${label.text} clipped at $width", fits)
                }
            }
        }
    }

    fun testShortWindowScrollsToFullSizeActionsWithoutDroppingCards() {
        forEachWindow { panel, host ->
            host.settle(402, 360)
            val visible = panel.descendants().filterIsInstance<JLabel>().filter { it.isShowing }
            assertTrue("Feedback is still available", visible.any { it.text == "Feedback" })
            val page = panel.descendants().filterIsInstance<JScrollPane>().single()
            assertFalse(page.horizontalScrollBar.isVisible)
            val viewport = page.viewport
            assertEquals(viewport.width, viewport.view.width)
            assertTrue(viewport.view.height > viewport.height)
            viewport.viewPosition = Point(0, viewport.view.height - viewport.height)
            host.settle(402, 360)
            val actions = visible.filter { it.text in ACTIONS }
            assertEquals(ACTIONS.toList(), actions.map { it.text })
            for (action in actions) {
                val button = action.parent as JComponent
                assertEquals(action.text, Rectangle(button.size), button.visibleRect)
                assertTrue(action.text, button.height >= 36 && action.font.size >= 12)
            }
        }
    }

    fun testBothMonaspaceNamesFitTheirFontCards() {
        val premium = editors().last()
        val labels = premium.descendants().filterIsInstance<JLabel>()
        for (name in listOf("Monaspace Neon", "Monaspace Xenon")) {
            val title = labels.last { it.text == name }
            val required = title.preferredSize.width
            assertTrue("$name needs $required, got ${title.width}", title.width >= required)
        }
    }

    fun testReattachingDoesNotChangeCardBounds() {
        forEachWindow { panel, host ->
            host.settle(1330, 1072)

            fun bounds() = panel.cardRows(panel.descendants().filterIsInstance<JLabel>().filter { it.isShowing })

            fun fontTitle() = panel.descendants().filterIsInstance<JLabel>().lastOrNull { it.text == "Monaspace Xenon" }

            val expected = bounds()
            val original = fontTitle()
            host.settle(402, 360)
            host.settle(1330, 1072)
            assertEquals("Wide after narrow", expected, bounds())
            val parent = panel.parent
            parent.remove(panel)
            assertFalse(panel.isShowing)
            parent.add(panel)
            attach(panel)
            host.settle(1330, 1072)
            assertEquals("After reattaching", expected, bounds())
            if (panel is PremiumOnboardingPanel) {
                val refreshed = requireNotNull(fontTitle())
                assertNotSame(original, refreshed)
                assertEquals(15, refreshed.font.size)
            }
        }
    }

    private fun JPanel.cardRows(labels: List<JLabel>): List<List<Rectangle>> {
        val titles =
            buildList {
                if (this@cardRows is FreeOnboardingPanel) {
                    addAll(listOf("Mirage", "Dark", "Light"))
                    addAll(listOf("Glow", "Fonts", "Auto-Rotate", "Plugin Sync"))
                } else {
                    addAll(listOf("Whisper", "Ambient", "Neon", "Cyberpunk"))
                    addAll(listOf("Victor Mono", "Maple Mono", "Monaspace Neon", "Monaspace Xenon"))
                    addAll(listOf("Auto-Rotate", "Plugin Sync", "Tab Glow", "Workspace"))
                }
                add("Share setup")
                add("Feedback")
                addAll(ACTIONS)
            }
        val cards =
            titles.map { title ->
                val card = requireNotNull(labels.lastOrNull { it.text == title }) { "Missing $title" }.parent
                SwingUtilities.convertRectangle(card.parent, card.bounds, this)
            }
        return cards.groupBy { it.y }.values.toList()
    }

    private fun forEachWindow(check: (JPanel, JPanel) -> Unit) {
        for (panel in createEditors()) {
            val root = JRootPane().apply { contentPane.add(panel) }
            val host = JPanel(BorderLayout()).apply { add(root) }
            try {
                host.setSize(1330, 1072)
                host.addNotify()
                attach(panel)
                check(panel, host)
            } finally {
                host.removeNotify()
            }
        }
    }

    private fun JPanel.settle(
        width: Int,
        height: Int,
    ) {
        setSize(width, height)
        repeat(3) {
            validate()
            layoutTree(this)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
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
        assertTrue("${label.text} at $point outside ${panel.size}", panel.contains(point))
        val fill = Color(paint(panel, 1).getRGB(point.x, point.y))
        val ratio = WcagForeground.contrastRatio(label.foreground, fill)
        val minimum = WcagForeground.TextTarget.PRIMARY_TEXT.minRatio
        assertTrue("${label.text} contrast is $ratio", ratio >= minimum)
    }

    fun testVariantPreviewHasAVisibleOutlineAndRestoresTheSkyOnExit() {
        val panel = previewPanel()
        val labels = panel.descendants().filterIsInstance<JLabel>()
        val sky = paint(panel, 1).getRGB(64, 32)
        val surface = panel.background.rgb
        val action = labels.single { it.text == "Open Settings" }.parent
        val button = SwingUtilities.convertPoint(action, 9, action.height / 2, panel)
        val surfaces = mutableSetOf<Int>()
        val titles = mutableSetOf<Int>()
        val previews =
            listOf("Mirage", "Dark", "Light").map { name ->
                val card = panel.themeCard(name)
                val point = SwingUtilities.convertPoint(card, 0, card.height / 2, panel)
                card.mouse(MouseEvent.MOUSE_ENTERED)
                delay.tick()
                val image = paint(panel, 1)
                val accent = AyuVariant.entries.single { it.name.equals(name, ignoreCase = true) }.defaultAccent
                assertEquals(Color.decode(accent).rgb, image.getRGB(button.x, button.y))
                surfaces.add(image.getRGB(32, panel.height - 12))
                titles.add(labels.single { it.text == "Glow" }.foreground.rgb)
                val edge = Color(image.getRGB(point.x, point.y))
                val fill = Color(image.getRGB(point.x + 6, point.y))
                val contrast = WcagForeground.contrastRatio(edge, fill)
                assertTrue("$name hover contrast is $contrast", contrast >= WcagForeground.TextTarget.ICON.minRatio)
                labels.filter { it.text in CARD_TEXT || it.text in ACTIONS }.forEach { assertReadable(it, panel) }
                card.mouse(MouseEvent.MOUSE_EXITED)
                delay.tick()
                assertEquals(surface, panel.background.rgb)
                assertEquals(sky, paint(panel, 1).getRGB(64, 32))
                image.getRGB(64, 32)
            }
        assertEquals(3, previews.distinct().size)
        assertEquals("Each theme needs its own page surface", 3, surfaces.size)
        assertEquals("The footer should follow the preview", 3, titles.size)
    }

    fun testPointerPreviewIsolation() {
        val panel = previewPanel()
        val second = editors().first()
        val initial = panel.background.rgb
        val dark = panel.themeCard("Dark")
        val light = panel.themeCard("Light")
        light.mouse(MouseEvent.MOUSE_ENTERED)
        assertEquals(initial, panel.background.rgb)
        assertEquals(200, delay.initialDelay)
        assertFalse(delay.isRepeats)
        light.mouse(MouseEvent.MOUSE_EXITED)
        delay.tick()
        assertEquals(initial, panel.background.rgb)

        light.mouse(MouseEvent.MOUSE_ENTERED)
        delay.tick()
        val bright = Color(0xF8F9FA).rgb
        assertEquals(bright, panel.background.rgb)
        assertEquals(initial, second.background.rgb)
        light.mouse(MouseEvent.MOUSE_EXITED)
        assertEquals(60, delay.initialDelay)
        assertEquals(bright, panel.background.rgb)
        dark.mouse(MouseEvent.MOUSE_ENTERED)
        assertEquals(Color(0x10141C).rgb, panel.background.rgb)
        light.mouse(MouseEvent.MOUSE_EXITED)
        delay.tick()
        assertEquals(Color(0x10141C).rgb, panel.background.rgb)
        panel.press("ESCAPE")
        assertEquals(initial, panel.background.rgb)

        light.mouse(MouseEvent.MOUSE_ENTERED)
        val removed = AncestorEvent(panel, AncestorEvent.ANCESTOR_REMOVED, panel, panel)
        panel.ancestorListeners.forEach { it.ancestorRemoved(removed) }
        delay.tick()
        assertEquals(initial, panel.background.rgb)
        assertEquals(initial, second.background.rgb)

        light.focusListeners.forEach { it.focusGained(FocusEvent(light, FocusEvent.FOCUS_GAINED)) }
        dark.mouse(MouseEvent.MOUSE_ENTERED)
        assertEquals(Color(0x10141C).rgb, panel.background.rgb)
        dark.mouse(MouseEvent.MOUSE_EXITED)
        delay.tick()
        assertEquals("Exit must restore the confirmed view", initial, panel.background.rgb)
    }

    fun testNewPreviewSurvivesApply() {
        val choices = mutableListOf<FreeOnboardingChoice>()
        val results = mutableListOf<(Boolean) -> Unit>()
        val panel =
            previewPanel { choice, done ->
                choices.add(choice)
                results.add(done)
            }
        val initial = panel.background.rgb
        val dark = panel.themeCard("Dark")
        val light = panel.themeCard("Light")
        assertEquals("Light", light.accessibleContext.accessibleName)
        light.focusListeners.forEach { it.focusGained(FocusEvent(light, FocusEvent.FOCUS_GAINED)) }
        assertEquals(Color(0xF8F9FA).rgb, panel.background.rgb)
        light.focusListeners.forEach { it.focusLost(FocusEvent(light, FocusEvent.FOCUS_LOST)) }
        assertEquals(initial, panel.background.rgb)
        assertTrue(choices.isEmpty())

        dark.mouse(MouseEvent.MOUSE_ENTERED)
        dark.mouse(MouseEvent.MOUSE_CLICKED)
        results.single()(false)
        delay.tick()
        assertEquals(initial, panel.background.rgb)
        dark.press("ENTER")
        light.mouse(MouseEvent.MOUSE_ENTERED)
        delay.tick()
        results[1](true)
        results[0](true)
        assertEquals(Color(0xF8F9FA).rgb, panel.background.rgb)
        light.mouse(MouseEvent.MOUSE_EXITED)
        delay.tick()
        assertEquals(Color(0x10141C).rgb, panel.background.rgb)
        light.focusListeners.forEach { it.focusGained(FocusEvent(light, FocusEvent.FOCUS_GAINED)) }
        light.press("SPACE")
        results.last()(false)
        assertEquals(Color(0x10141C).rgb, panel.background.rgb)
        val chooseDark = FreeOnboardingChoice.Theme(AyuVariant.DARK)
        assertEquals(listOf(chooseDark, chooseDark, FreeOnboardingChoice.Theme(AyuVariant.LIGHT)), choices)
    }

    fun testPendingHoverDuringApply() {
        for (waitForPreview in listOf(false, true)) {
            lateinit var complete: (Boolean) -> Unit
            val panel = previewPanel { _, done -> complete = done }
            val initial = panel.background.rgb
            val light = panel.themeCard("Light")
            panel.themeCard("Dark").press("ENTER")
            light.mouse(MouseEvent.MOUSE_ENTERED)
            complete(true)
            assertEquals("Avoid a flash during the hover delay", initial, panel.background.rgb)
            if (waitForPreview) {
                delay.tick()
                assertEquals(Color(0xF8F9FA).rgb, panel.background.rgb)
            }
            light.mouse(MouseEvent.MOUSE_EXITED)
            delay.tick()
            assertEquals(Color(0x10141C).rgb, panel.background.rgb)
        }
    }

    fun testQueuedThemePreview() {
        val results = mutableListOf<(Boolean) -> Unit>()
        val panel = previewPanel { _, done -> results.add(done) }
        val dark = panel.themeCard("Dark")
        val light = panel.themeCard("Light")
        dark.mouse(MouseEvent.MOUSE_ENTERED)
        delay.tick()
        dark.mouse(MouseEvent.MOUSE_CLICKED)
        dark.mouse(MouseEvent.MOUSE_EXITED)
        light.mouse(MouseEvent.MOUSE_ENTERED)
        light.mouse(MouseEvent.MOUSE_CLICKED)
        val bright = Color(0xF8F9FA).rgb
        assertEquals(bright, panel.background.rgb)
        results.single()(true)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals(2, results.size)
        assertEquals("The first Apply must leave the second preview visible", bright, panel.background.rgb)
        results.last()(false)
        assertEquals(Color(0x10141C).rgb, panel.background.rgb)
    }

    fun testExitDuringApply() {
        lateinit var complete: (Boolean) -> Unit
        val panel = previewPanel { _, done -> complete = done }
        val initial = panel.background.rgb
        val light = panel.themeCard("Light")
        light.mouse(MouseEvent.MOUSE_ENTERED)
        delay.tick()
        light.mouse(MouseEvent.MOUSE_CLICKED)
        assertEquals(Color(0xF8F9FA).rgb, panel.background.rgb)
        light.mouse(MouseEvent.MOUSE_EXITED)
        delay.tick()
        assertEquals(initial, panel.background.rgb)
        complete(true)
        assertEquals(Color(0xF8F9FA).rgb, panel.background.rgb)
    }

    fun testFocusLossStopsPendingHover() {
        val panel = previewPanel()
        val initial = panel.background.rgb
        val light = panel.themeCard("Light")
        light.focusListeners.forEach { it.focusGained(FocusEvent(light, FocusEvent.FOCUS_GAINED)) }
        panel.press("ESCAPE")
        panel.themeCard("Dark").mouse(MouseEvent.MOUSE_ENTERED)
        light.focusListeners.forEach { it.focusLost(FocusEvent(light, FocusEvent.FOCUS_LOST)) }
        delay.tick()
        assertEquals("A pending hover must end on focus loss", initial, panel.background.rgb)
    }

    fun testHeldActivationKeyAppliesOnlyOnce() {
        for (key in listOf(KeyEvent.VK_ENTER, KeyEvent.VK_SPACE)) {
            var requests = 0
            val panel =
                previewPanel { _, done ->
                    requests++
                    done(false)
                }
            val card = panel.themeCard("Light")

            fun send(id: Int) {
                SwingUtilities.processKeyBindings(KeyEvent(card, id, 0L, 0, key, KeyEvent.CHAR_UNDEFINED))
            }

            send(KeyEvent.KEY_PRESSED)
            send(KeyEvent.KEY_PRESSED)
            send(KeyEvent.KEY_RELEASED)
            assertEquals("One request while holding ${KeyEvent.getKeyText(key)}", 1, requests)
            send(KeyEvent.KEY_PRESSED)
            card.focusListeners.forEach { it.focusLost(FocusEvent(card, FocusEvent.FOCUS_LOST)) }
            card.focusListeners.forEach { it.focusGained(FocusEvent(card, FocusEvent.FOCUS_GAINED)) }
            send(KeyEvent.KEY_PRESSED)
            send(KeyEvent.KEY_RELEASED)
            assertEquals("Focus loss must release the key", 3, requests)
        }
    }

    fun testKeyboardPreviewCancellation() {
        val editor = FreeOnboardingEditor(project, FreeOnboardingVirtualFile()) { _, _ -> error("Unexpected choice") }
        val panel = editor.component as FreeOnboardingPanel
        attach(panel)
        val initial = panel.background.rgb
        val card = panel.themeCard("Light")

        fun focus() = card.focusListeners.forEach { it.focusGained(FocusEvent(card, FocusEvent.FOCUS_GAINED)) }

        val cancel = panel.actionMap.get(panel.inputMap.get(KeyStroke.getKeyStroke("ESCAPE")))
        assertFalse("Leave idle Escape to the IDE", cancel.isEnabled)
        focus()
        assertTrue(cancel.isEnabled)
        panel.press("ESCAPE")
        assertFalse(cancel.isEnabled)
        assertEquals(initial, panel.background.rgb)
        focus()
        editor.deselectNotify()
        assertEquals(initial, panel.background.rgb)
        focus()
        assertEquals(Color(0xF8F9FA).rgb, panel.background.rgb)
        editor.dispose()
        assertEquals(initial, panel.background.rgb)
    }

    private fun JPanel.themeCard(title: String): JComponent =
        descendants().filterIsInstance<JLabel>().single { it.text == title }.parent as JComponent

    private fun JComponent.mouse(id: Int) {
        dispatchEvent(MouseEvent(this, id, 0L, 0, 5, 5, 5, 5, 1, false, MouseEvent.BUTTON1))
    }

    private fun JComponent.press(key: String) {
        val action = requireNotNull(getActionForKeyStroke(KeyStroke.getKeyStroke(key))) { "Missing $key" }
        action.actionPerformed(ActionEvent(this, ActionEvent.ACTION_PERFORMED, key))
    }

    private val delay = PreviewTimer()

    private class PreviewTimer : Timer(0, null) {
        private var scheduled = false

        override fun restart() {
            scheduled = true
        }

        override fun stop() {
            scheduled = false
        }

        fun tick() {
            if (!scheduled) return
            stop()
            fireActionPerformed(ActionEvent(this, ActionEvent.ACTION_PERFORMED, null))
        }
    }

    private fun previewPanel(
        appearance: FreeOnboardingAppearance = FreeOnboardingAppearance { _, _ -> error("Unexpected choice") },
    ): FreeOnboardingPanel =
        FreeOnboardingPanel(project, FreeOnboardingVirtualFile(), delay, appearance).apply {
            setSize(1330, 1072)
            attach(this)
            layoutTree(this)
        }

    fun testHoveringAPresetLightsTheViewportBorderUntilExit() {
        forEachWindow { panel, host ->
            if (panel !is PremiumOnboardingPanel) return@forEachWindow
            host.settle(402, 360)
            val titles = panel.descendants().filterIsInstance<JLabel>()
            val card = titles.single { it.text == "Whisper" }.parent

            fun edge() = paint(panel, 1).getRGB(6, panel.height / 2)

            val idle = edge()
            card.dispatchEvent(MouseEvent(card, MouseEvent.MOUSE_ENTERED, 0L, 0, 5, 5, 1, 1, 0, false, 0))
            assertTrue("Expected Glow on the viewport", idle != edge())
            card.dispatchEvent(MouseEvent(card, MouseEvent.MOUSE_EXITED, 1L, 0, -1, -1, 1, 1, 0, false, 0))
            assertEquals(idle, edge())
        }
    }

    fun testLandscapeKeepsSharpEdgesAtBothDisplayScales() {
        forEachWindow { panel, host ->
            host.settle(1330, 1072)
            assertSharpLandscape(panel)
        }
    }

    private fun assertSharpLandscape(panel: JPanel) {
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

    private fun createEditors(): List<JPanel> =
        listOf(
            FreeOnboardingPanel(project, FreeOnboardingVirtualFile()) { _, _ -> error("Unexpected choice") },
            PremiumOnboardingPanel(
                project,
                OnboardingVirtualFile(),
                OnboardingFontActions({ false }, {}, { _, _, _ -> error("Unexpected install") }),
                { _, _, _ -> error("Unexpected preset") },
            ) { true },
        )

    private fun editors(): List<JPanel> =
        createEditors().onEach { panel ->
            panel.setSize(1330, 1072)
            attach(panel)
            layoutTree(panel)
        }

    private fun attach(panel: JPanel) {
        val event = AncestorEvent(panel, AncestorEvent.ANCESTOR_ADDED, panel, panel)
        panel.ancestorListeners.forEach { it.ancestorAdded(event) }
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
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
