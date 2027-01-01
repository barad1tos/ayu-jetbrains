package dev.ayuislands.studio.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.accent.toolbar.popup.AccentStripe
import dev.ayuislands.font.FontWeight
import dev.ayuislands.glow.GlowShape
import dev.ayuislands.glow.GlowStyle
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.settings.FontPreviewComponent
import dev.ayuislands.settings.GlowGroupPanel
import dev.ayuislands.settings.GlowPreview
import dev.ayuislands.settings.VcsColorPreviewComponent
import dev.ayuislands.settings.VcsPreviewIntensities
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.catalogTestWork
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProfileChoice
import dev.ayuislands.studio.model.StudioProfileKind
import dev.ayuislands.studio.model.StudioProfileLabel
import dev.ayuislands.studio.model.StudioProfileRow
import dev.ayuislands.studio.model.StudioProfileView
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.StudioSettingsView
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioAccentEditing
import org.junit.Test
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.DefaultKeyboardFocusManager
import java.awt.Dimension
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.JToggleButton
import javax.swing.KeyStroke
import javax.swing.RepaintManager
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioSettingsPanelTest {
    @Test
    fun `the native Accent tab follows Current and Draft from the shell`(): Unit =
        onEdt {
            val document = catalogTestDocument()
            val draft = catalogTestWork(document).drafts.single()
            val accent =
                StudioAccentSection(
                    onDraftChanged = { error("Render must not dispatch edits") },
                    chooseCustom = { null },
                    shuffleColor = { error("Render must not shuffle") },
                )
            accent.render(
                StudioAccentView(
                    AyuVariant.MIRAGE,
                    StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, AccentHex.require("#5CCFE6")),
                    document.currents.global.appearance,
                    SystemAccentPolicy.BY_PROFILE,
                    isEditable = true,
                ),
            )
            val fixture = fixture(accent = accent.content)
            val current = view()
            fixture.panel.render(current)
            assertTrue(descendants(fixture.panel).contains(accent.content.component))
            val panel = fixture.panel
            val sample = descendants(panel).single { it.accessibleContext?.accessibleName == "Global accent sample" }
            val title = labels(panel).single { it.text == "Preview" }
            assertTrue(title.font.isBold)
            assertEquals("Global accent sample · #FFCC66", sample.accessibleContext.accessibleDescription)

            val longName = StudioProfileLabel("Current appearance in this project")
            val named =
                current.profiles.rows
                    .first()
                    .copy(label = longName)
            val draftView = current.profiles.copy(preview = PreviewMode.DRAFT, rows = StudioList(listOf(named)))
            fixture.panel.render(current.copy(profiles = draftView, previewAccent = AccentHex.require("#5CCFE6")))
            assertEquals("Global accent sample · #5CCFE6", sample.accessibleContext.accessibleDescription)
            assertTrue(fixture.events.previews.isEmpty())

            val comparison = descendants(panel).single { it.accessibleContext?.accessibleName == "Compare preview" }
            val palette = descendants(panel).filterIsInstance<StudioAccentPalette>().single()
            val swatch = descendants(palette).filterIsInstance<JToggleButton>().first()
            val stripe = descendants(panel).filterIsInstance<AccentStripe>().single()
            for (width in listOf(679, 646, 645, 644, 519, 402, 1059, 645, 646, 679)) {
                panel.setSize(width, 875)
                repeat(4) { layoutTree(panel) }
                val row = SwingUtilities.convertRectangle(comparison.parent, comparison.bounds, panel)
                val image = SwingUtilities.convertRectangle(sample.parent, sample.bounds, panel)
                val colors = SwingUtilities.convertRectangle(swatch.parent, swatch.bounds, panel)
                val heading = SwingUtilities.convertRectangle(title.parent, title.bounds, panel)
                assertEquals(image.x, heading.x)
                assertTrue(heading.maxX < row.x)
                assertEquals(image.maxX, row.maxX)
                assertEquals(heading.centerY, row.centerY, 1.0)
                assertTrue(row.height > 0)
                assertEquals(JBUI.scale(10), image.y - row.y - row.height)
                val edge = SwingUtilities.convertRectangle(stripe.parent, stripe.bounds, panel)
                assertEquals(edge.x, colors.x, "Align the palette with the header at $width")
                assertEquals(image.x, colors.x, "Align the palette and preview at $width")
                assertTrue(colors.y + colors.height < row.y)
                assertEquals(image.width, palette.width)
                assertTrue(image.x + image.width <= panel.width)
                assertSame(swatch, descendants(palette).filterIsInstance<JToggleButton>().first())
            }
            fixture.panel.render(current)
            assertEquals("Global accent sample · #FFCC66", sample.accessibleContext.accessibleDescription)
            fixture.panel.render(current.copy(section = StudioSettingsSection.FONT))
            assertFalse(title.isVisible)
            fixture.panel.render(current)
            assertTrue(title.isVisible)
            assertTrue(fixture.events.previews.isEmpty())
        }

    @Test
    fun `one comparison follows the selected sample and keeps the browsed profile while showing Current`() =
        onEdt {
            val fixture = fixture()
            val panel = fixture.panel
            val original = view()
            val profiles = original.profiles
            val browsing = profiles.copy(selected = profiles.rows.last().choice, hasPendingChanges = true)
            panel.render(original.copy(profiles = browsing))
            val pages = tabs(panel)
            val buttons = descendants(panel).filterIsInstance<JToggleButton>()
            val current = buttons.single { it.text == "Current" }
            val draft = buttons.single { it.text == "Draft" }
            val picker = descendants(panel).filterIsInstance<JComboBox<*>>().single()
            val before = previewPixels(current)

            for (section in StudioSettingsSection.entries) {
                pages.selectedIndex = section.ordinal
                assertTrue(SwingUtilities.isDescendingFrom(current, pages.selectedComponent), section.title)
                assertTrue(SwingUtilities.isDescendingFrom(draft, pages.selectedComponent), section.title)
                for (mode in listOf(PreviewMode.CURRENT, PreviewMode.DRAFT, PreviewMode.CURRENT)) {
                    panel.render(original.copy(section = section, profiles = browsing.copy(preview = mode)))
                    val expected = if (mode == PreviewMode.CURRENT) "Current appearance" else "Ambient · Draft"
                    assertTrue(descendants(panel).any { it.accessibleContext?.accessibleName == expected }, expected)
                    assertEquals("Ambient", requireNotNull(picker.selectedItem).toString())
                    assertEquals(mode == PreviewMode.CURRENT, current.isSelected)
                    assertEquals(mode == PreviewMode.DRAFT, draft.isSelected)
                    assertEquals(mode == PreviewMode.CURRENT, before.contentEquals(previewPixels(current)))
                    assertEquals(1, labels(panel).count { it.text == "Pending changes" })
                    val shared = labels(panel).any { it.text == "Shared across profiles" && it.isVisible }
                    assertEquals(section.isShared, shared)
                }
            }
            assertTrue(fixture.events.selections.isEmpty())
            assertTrue(fixture.events.previews.isEmpty())
        }

    @Test
    fun `a compact comparison paints hover and selection without shifting the profile or editing the draft`() =
        onEdt {
            val fixture = fixture()
            val panel = fixture.panel
            val original = view()
            panel.render(original)
            val picker = descendants(panel).filterIsInstance<JComboBox<*>>().single()
            val comparison = descendants(panel).filterIsInstance<StudioPreviewComparison>().single()
            val draft = descendants(comparison).filterIsInstance<JToggleButton>().single { it.text == "Draft" }
            val originalSize = picker.preferredSize
            val size = Dimension(JBUI.scale(258), comparison.preferredSize.height)
            val initial = previewPixels(comparison, size)
            draft.model.isRollover = true
            val hovering = previewPixels(comparison, size)
            assertFalse(initial.contentEquals(hovering))
            draft.model.isRollover = false
            assertTrue(initial.contentEquals(previewPixels(comparison, size)))

            val profiles = original.profiles
            val browsing = profiles.copy(selected = profiles.rows.last().choice, preview = PreviewMode.DRAFT)
            panel.render(original.copy(profiles = browsing))
            assertEquals(originalSize, picker.preferredSize)
            assertFalse(initial.contentEquals(previewPixels(comparison, size)))
            assertTrue(fixture.events.selections.isEmpty())
            assertTrue(fixture.events.previews.isEmpty())
        }

    @Test
    fun `shell keeps the brand one picker seven familiar tabs and one pending status`(): Unit =
        onEdt {
            val fixture = fixture()
            fixture.panel.render(view())

            assertEquals(
                listOf("Accent", "Font", "Glow", "Syntax", "VCS", "Workspace", "Plugins"),
                tabTitles(fixture.panel),
            )
            assertEquals(1, descendants(fixture.panel).filterIsInstance<JComboBox<*>>().size)
            val identity = descendants(fixture.panel).filterIsInstance<StudioSettingsIdentity>().single()
            assertEquals(1, descendants(identity).count { it.accessibleContext?.accessibleName == "Ayu Islands" })
            val landscape = labels(identity).mapNotNull(JLabel::getIcon).single()
            assertEquals(JBUI.scale(44), landscape.iconWidth)
            assertEquals(JBUI.scale(29), landscape.iconHeight)
            val version = labels(identity).single { it.text == "3.0.0" }
            val title = wordmark(fixture.panel)
            identity.size = identity.preferredSize
            layoutTree(identity)
            val titleBox = SwingUtilities.convertRectangle(title.parent, title.bounds, identity)
            val versionBox = SwingUtilities.convertRectangle(version.parent, version.bounds, identity)
            assertTrue(title.font.isBold)
            assertTrue(versionBox.x >= titleBox.x + titleBox.width, "The version belongs beside the title")
            assertEquals(
                titleBox.y + title.getBaseline(title.width, title.height),
                versionBox.y + version.getBaseline(version.width, version.height),
            )
            assertEquals(1, labels(fixture.panel).count { it.text == "No pending changes" })
            assertEquals(1, descendants(fixture.panel).filterIsInstance<StudioProfileControls>().size)
            assertFalse(labels(fixture.panel).any { it.text == "Quick Switcher" })
        }

    @Test
    fun `the first word follows the accent while the second word keeps its neutral color`() =
        onEdt {
            val panel = fixture().panel
            val title = wordmark(panel)
            val initial = view()
            val surface = Color(0x242936)
            descendants(panel).filterIsInstance<JPanel>().forEach { it.background = surface }
            panel.render(initial)
            val gold = previewPixels(title)
            val coral = AccentHex.require("#F28779")
            panel.render(initial.copy(previewAccent = coral))
            val changed = previewPixels(title)
            assertTrue(initial.acceptedAccent.toColor().rgb in gold, "Ayu should use Gold")
            assertTrue(coral.toColor().rgb in changed, "Ayu should follow Coral")
            val split = title.width / 2
            val right = gold.indices.filter { it % title.width >= split }
            assertTrue(right.any { gold[it] ushr 24 == 255 }, "Islands must remain visible")
            assertTrue(right.all { gold[it] == changed[it] }, "Islands should stay neutral")
        }

    @Test
    fun `a custom accent matching the surface keeps the title legible after a theme change`() =
        onEdt {
            val panel = fixture().panel
            val title = wordmark(panel)
            for (hex in listOf("#242936", "#FAFAFA")) {
                val surface = Color.decode(hex)
                descendants(panel).filterIsInstance<JPanel>().forEach { it.background = surface }
                panel.render(view().copy(previewAccent = AccentHex.require(hex)))
                val pixels = previewPixels(title)
                val letters =
                    pixels.indices.filter { it % title.width < title.width / 4 && pixels[it] ushr 24 == 255 }
                assertTrue(letters.isNotEmpty(), "Ayu should paint on $hex")
                assertTrue(
                    letters.any { WcagForeground.contrastRatio(Color(pixels[it]), surface) >= 3.0 },
                    "The large title should contrast with $hex",
                )
            }
        }

    private fun wordmark(panel: StudioSettingsPanel): JComponent =
        descendants(panel).filterIsInstance<JComponent>().single {
            it.accessibleContext?.accessibleName == "Ayu Islands"
        }

    @Test
    fun `light surface retains the literal stripe and a visible selection indicator`() =
        onEdt {
            val panel = fixture().panel
            val surface = Color(0xFAFAFA)
            val stripe = descendants(panel).filterIsInstance<AccentStripe>().single()
            val tabs = tabs(panel)
            stripe.background = surface
            tabs.background = surface
            panel.render(view().copy(previewAccent = AccentHex.require("#FAFAFA")))
            val line = previewPixels(stripe, Dimension(100, stripe.preferredSize.height))
            assertEquals(surface.rgb, line.first())
            assertTrue(WcagForeground.contrastRatio(Color(line.last()), surface) >= 3.0, "Stripe edge")
            val sample = previewPixels(tabs, Dimension(800, 300))
            val tab = tabs.getBoundsAt(tabs.selectedIndex)
            val underline = sample[(tab.y + tab.height - 1) * tabs.width + tab.x + tab.width / 2]
            assertTrue(WcagForeground.contrastRatio(Color(underline), surface) >= 3.0, "Tab underline")
        }

    @Test
    fun `Mirage landscape shows the sun and green island in the header crop`() =
        onEdt {
            val identity = StudioSettingsIdentity("3.0.0", AyuVariant.MIRAGE) { null }
            val thumbnail = labels(identity).single { it.icon != null }
            val landscape = thumbnail.icon
            val pixels = BufferedImage(landscape.iconWidth, landscape.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val canvas = pixels.createGraphics()
            try {
                landscape.paintIcon(thumbnail, canvas, 0, 0)
            } finally {
                canvas.dispose()
            }

            val sun = Color(pixels.getRGB(JBUI.scale(31), JBUI.scale(7)), true)
            val island = Color(pixels.getRGB(JBUI.scale(14), JBUI.scale(13)), true)
            assertTrue(sun.red > 200 && sun.green > 100 && sun.blue < 170, "The top right should show the warm sun")
            assertTrue(
                island.green > island.red && island.green > island.blue,
                "The center should show the green island",
            )
        }

    @Test
    fun `brand and profile share a header until the whole profile group needs to wrap`() =
        onEdt {
            val version = "3.0.0-preview"
            val fixture = fixture(profileActions = JPopupMenu(), version = version)
            val panel = fixture.panel
            panel.render(view())
            val components = descendants(panel)
            val wordmark = wordmark(panel)
            val caption = labels(panel).single { it.text == version }
            val picker = components.filterIsInstance<JComboBox<*>>().single()
            val actions =
                components.filterIsInstance<JButton>().single {
                    it.accessibleContext.accessibleName == "Profile actions"
                }
            val current = components.filterIsInstance<JToggleButton>().single { it.text == "Current" }

            for (width in listOf(833, 679, 616, 519, 402, 519, 833)) {
                panel.setSize(width, 955)
                layoutTree(panel)
                layoutTree(panel)
                val brand = SwingUtilities.convertRectangle(wordmark.parent, wordmark.bounds, panel)
                val subtitle = SwingUtilities.convertRectangle(caption.parent, caption.bounds, panel)
                assertEquals(caption.preferredSize, subtitle.size)
                assertFalse(brand.intersects(subtitle), "Version overlaps the title at $width px")
                val profile = SwingUtilities.convertPoint(picker, Point(), panel)
                val menu = SwingUtilities.convertPoint(actions, Point(), panel)
                val preview = SwingUtilities.convertPoint(current, Point(), panel)
                if (width >= 519) {
                    assertTrue(profile.y < brand.y + brand.height, "Profile must align with the brand at $width px")
                    assertTrue(maxOf(brand.maxX, subtitle.maxX) <= profile.x)
                } else {
                    assertTrue(profile.y >= brand.y + brand.height, "Profile must wrap below the brand at $width px")
                }
                if (width == 519) {
                    assertEquals(brand.x, subtitle.x)
                    assertTrue(subtitle.y >= brand.maxY)
                } else {
                    assertTrue(subtitle.x >= brand.maxX)
                }
                assertTrue(menu.x >= profile.x + picker.width, "Profile actions must stay next to the picker")
                assertEquals(actions.width, actions.height, "Profile actions must keep a square target")
                assertTrue(preview.y >= menu.y + actions.height, "Preview controls must have a separate row")
                assertTrue(fixture.events.selections.isEmpty())
                assertTrue(fixture.events.previews.isEmpty())
            }
        }

    @Test
    fun `render updates existing native previews without issuing selection or navigation commands`(): Unit =
        onEdt {
            val fixture = fixture()

            fun captureSamples() = fixture.samples.mapValues { previewPixels(it.value) }

            val current = view()
            fixture.panel.render(current)
            val acceptedSamples = captureSamples()
            fixture.panel.render(current)
            fixture.panel.render(current.copy(section = StudioSettingsSection.GLOW))
            val different =
                current.profiles.rows
                    .first { it.choice != current.profiles.selected }
                    .choice
            fixture.panel.render(
                current.copy(profiles = current.profiles.copy(selected = different, preview = PreviewMode.DRAFT)),
            )
            val draftSamples = captureSamples()
            fixture.panel.render(current)
            val restoredSamples = captureSamples()
            for (section in acceptedSamples.keys) {
                val accepted = acceptedSamples.getValue(section)
                assertFalse(accepted.contentEquals(draftSamples.getValue(section)), "$section did not show its draft")
                assertTrue(
                    accepted.contentEquals(restoredSamples.getValue(section)),
                    "$section did not return to Current",
                )
            }

            assertTrue(fixture.events.selections.isEmpty())
            assertTrue(fixture.events.previews.isEmpty())
            assertTrue(fixture.events.navigation.isEmpty())
            assertEquals(StudioSettingsSection.entries.toSet(), fixture.rendered.keys)
            assertTrue(
                fixture.rendered.values.all {
                    it == listOf(PreviewMode.CURRENT, PreviewMode.DRAFT, PreviewMode.CURRENT)
                },
            )
            assertSame(
                fixture.samples.getValue(StudioSettingsSection.FONT),
                descendants(fixture.panel).filterIsInstance<FontPreviewComponent>().single(),
            )
            assertSame(
                fixture.samples.getValue(StudioSettingsSection.VCS),
                descendants(fixture.panel).filterIsInstance<VcsColorPreviewComponent>().single(),
            )
            assertSame(
                fixture.samples.getValue(StudioSettingsSection.GLOW),
                descendants(fixture.panel).filterIsInstance<GlowGroupPanel>().single(),
            )
        }

    @Test
    fun `retry after a failed preview refresh updates every section`(): Unit =
        onEdt {
            var shouldFail = true
            val fixture =
                fixture { section, mode ->
                    if (shouldFail && section == StudioSettingsSection.GLOW && mode == PreviewMode.DRAFT) {
                        shouldFail = false
                        error("Glow preview failed")
                    }
                }
            val current = view()
            val draft = current.copy(profiles = current.profiles.copy(preview = PreviewMode.DRAFT))
            fixture.panel.render(current)
            assertFailsWith<IllegalStateException> { fixture.panel.render(draft) }
            fixture.panel.render(draft)
            assertTrue(fixture.rendered.values.all { it.last() == PreviewMode.DRAFT })
        }

    @Test
    fun `tab switching and profile refresh preserve native content identity order and disclosure state`(): Unit =
        onEdt {
            val fixture = fixture()
            val initial = view()
            fixture.panel.render(initial)
            val tabs = tabs(fixture.panel)
            val original = (0 until tabs.tabCount).map(tabs::getComponentAt)
            val childOrder = fixture.sections.map { (it.component as JPanel).components.toList() }
            val disclosure = fixture.groups.getValue(StudioSettingsSection.ACCENT).disclosure
            disclosure.doClick()

            tabs.selectedIndex = StudioSettingsSection.GLOW.ordinal
            fixture.panel.render(
                initial.copy(
                    section = StudioSettingsSection.GLOW,
                    profiles = initial.profiles.copy(preview = PreviewMode.DRAFT),
                ),
            )
            tabs.selectedIndex = StudioSettingsSection.ACCENT.ordinal

            assertEquals(listOf(StudioSettingsSection.GLOW, StudioSettingsSection.ACCENT), fixture.events.navigation)
            assertEquals(original, (0 until tabs.tabCount).map(tabs::getComponentAt))
            fixture.sections.forEachIndexed { index, section ->
                val shown = descendants(tabs.getComponentAt(index) as Container)
                assertTrue(shown.any { it === section.component }, "Missing original ${section.section} body")
                assertEquals(childOrder[index], (section.component as JPanel).components.toList())
            }
            assertTrue(disclosure.isSelected)
            assertTrue(
                fixture.groups
                    .getValue(StudioSettingsSection.ACCENT)
                    .details.isVisible,
            )
            assertTrue(fixture.events.selections.isEmpty())
        }

    @Test
    fun `restored selected section and shared caption are presentation only`(): Unit =
        onEdt {
            val fixture = fixture()
            fixture.panel.render(view().copy(section = StudioSettingsSection.WORKSPACE))

            assertEquals(StudioSettingsSection.WORKSPACE.ordinal, tabs(fixture.panel).selectedIndex)
            assertTrue(labels(fixture.panel).any { it.text == "Shared across profiles" && it.isVisible })
            assertTrue(fixture.events.navigation.isEmpty())
            fixture.panel.render(view().copy(section = StudioSettingsSection.FONT))
            assertEquals(StudioSettingsSection.FONT.ordinal, tabs(fixture.panel).selectedIndex)
            assertFalse(labels(fixture.panel).any { it.text == "Shared across profiles" && it.isVisible })
            assertTrue(fixture.events.navigation.isEmpty())
        }

    @Test
    fun `unselected tab captions stay readable when the platform supplies a dim inactive color`() =
        onEdt {
            val bright = JBColor.isBright()
            val key = "TabbedPane.inactiveForeground"
            val previous = UIManager.put(key, Color(0x4C4F56))
            try {
                val tabs = StudioSettingsTabs { null }
                val accent = requireNotNull(tabs.addSection("Accent", JPanel()))
                val font = requireNotNull(tabs.addSection("Font", JPanel()))
                for (surface in listOf(0x242936, 0x10141C, 0xF8F9FA)) {
                    JBColor.setDark(surface != 0xF8F9FA)
                    for (index in 0..1) {
                        tabs.selectedIndex = index
                        val idle = if (index == 0) font else accent
                        val contrast = WcagForeground.contrastRatio(idle.foreground, Color(surface))
                        assertTrue(contrast >= WcagForeground.TextTarget.PRIMARY_TEXT.minRatio, "Contrast: $contrast")
                        assertEquals(tabs.foreground.rgb, tabs.getTabComponentAt(index).foreground.rgb)
                    }
                }
            } finally {
                JBColor.setDark(!bright)
                UIManager.put(key, previous)
            }
        }

    @Test
    fun `each Studio page leaves room for an overlay scrollbar exactly once`() =
        onEdt {
            val fixture = fixture()
            val tabs = tabs(fixture.panel)
            for (index in 0 until tabs.tabCount) {
                tabs.selectedIndex = index
                val page = tabs.selectedComponent as JScrollPane
                val column = fixture.sections.single { it.section.ordinal == index }.component
                val bar = page.verticalScrollBar
                page.setSize(600, 300)
                for (opaque in listOf(false, true)) {
                    bar.isOpaque = opaque
                    column.preferredSize = Dimension(600, 500)
                    repeat(3) { layoutTree(page) }
                    assertTrue(bar.isVisible && bar.width > 0)
                    val right = SwingUtilities.convertPoint(column, column.width, 0, page).x
                    assertEquals(bar.x, right, tabs.getTitleAt(index))
                    column.preferredSize = Dimension(600, 100)
                    repeat(3) { layoutTree(page) }
                    assertFalse(bar.isVisible)
                    assertEquals(page.viewport.width, column.width)
                }
            }
        }

    @Test
    fun `tabs wrap in reading order and keep every section reachable on resize`() =
        onEdt {
            val fixture = fixture()
            fixture.panel.render(view().copy(section = StudioSettingsSection.PLUGINS))
            val tabs = tabs(fixture.panel)
            val rowWidths = measureRowWidths(tabs)
            val pages = (0 until tabs.tabCount).map(tabs::getComponentAt)

            fun checkLayout(width: Int): List<Int> {
                tabs.setSize(width, JBUI.scale(400))
                layoutTree(tabs)
                val bounds = (0 until tabs.tabCount).map(tabs::getBoundsAt)
                val rows =
                    bounds
                        .groupBy { it.y }
                        .toSortedMap()
                        .values
                        .toList()
                assertEquals(bounds, rows.flatten(), "Tabs must keep reading order at $width px")
                assertTrue(rows.all { it.first().x == tabs.insets.left }, "Tabs must align to the leading edge")
                val starts = rows.map { row -> tabs.getTabComponentAt(bounds.indexOf(row.first())) }
                assertEquals(1, starts.map { SwingUtilities.convertPoint(it, Point(), tabs).x }.distinct().size)
                rows.zipWithNext { row, next ->
                    val remaining = width - tabs.insets.right - row.last().maxX
                    assertTrue(remaining < next.first().width, "Tab wrapped with room to spare at $width px")
                }
                bounds.forEachIndexed { index, rect ->
                    assertTrue(rect.width >= tabs.getTabComponentAt(index).preferredSize.width)
                    assertTrue(rect.maxX <= width - tabs.insets.right)
                    assertEquals(index, tabs.indexAtLocation(rect.x + rect.width / 2, rect.y + rect.height / 2))
                }
                assertSame(pages.last(), tabs.selectedComponent)
                assertEquals(pages, (0 until tabs.tabCount).map(tabs::getComponentAt))
                assertTrue(fixture.events.navigation.isEmpty())
                return rows.map { it.size }
            }

            for (width in listOf(639, 491, 378)) {
                val available = JBUI.scale(width)
                val fitting = rowWidths.count { it <= available }
                assertEquals(fitting, checkLayout(available).first(), "Native labels at $width px")
            }
            assertEquals(listOf(7), checkLayout(rowWidths.last()))
            assertEquals(listOf(6, 1), checkLayout(rowWidths.last() - 1))
            assertEquals(listOf(5, 2), checkLayout(rowWidths[StudioSettingsSection.WORKSPACE.ordinal] - 1))
            assertEquals(listOf(7), checkLayout(rowWidths.last()))

            // The 519 px reference panel leaves 491 px for tabs. Other native fonts can be wider.
            val referenceWidths = listOf(45, 30, 33, 44, 26, 70, 48)
            referenceWidths.forEachIndexed { index, width ->
                val label = tabs.getTabComponentAt(index)
                label.preferredSize = Dimension(JBUI.scale(width), label.preferredSize.height)
            }
            assertEquals(listOf(7), checkLayout(JBUI.scale(491)))
        }

    @Test
    fun `a new settings dot does not move the Accent label or extend its underline`() =
        onEdt {
            val panel = fixture().panel
            val tabs = tabs(panel)
            tabs.background = Color(0x242936)
            val clear = view()
            val pending = clear.copy(pendingBadgeIds = StudioList(listOf("accent-from-project-icon")))

            fun underline(state: StudioSettingsView): List<Int> {
                panel.render(state)
                val width = measureRowWidths(tabs)[StudioSettingsSection.VCS.ordinal]
                val image = previewPixels(tabs, Dimension(width, JBUI.scale(400)))
                val accent = tabs.getTabComponentAt(0)
                val label = accent as? JLabel ?: labels(accent as Container).single { it.text == "Accent" }
                val start = SwingUtilities.convertPoint(label, Point(), tabs).x
                val workspace = tabs.getTabComponentAt(StudioSettingsSection.WORKSPACE.ordinal)
                assertEquals(SwingUtilities.convertPoint(workspace, Point(), tabs).x, start)
                val bounds = tabs.getBoundsAt(0)
                val row = (bounds.y + bounds.height - 1) * width
                val line = (0 until width).filter { image[row + it] == state.acceptedAccent.toColor().rgb }
                assertEquals((start until start + label.width).toList(), line)
                return line
            }

            assertEquals(underline(pending), underline(clear))
        }

    @Test
    fun `hover repaints both affected tabs and clears on exit without selecting a section`() =
        onEdt {
            val tabs = StudioSettingsTabs { Color(0xFFCD66) }
            for (section in StudioSettingsSection.entries) tabs.addSection(section.title, JPanel())
            val stripWidth = measureRowWidths(tabs)[StudioSettingsSection.VCS.ordinal]
            tabs.setSize(stripWidth, JBUI.scale(300))
            val previous = RepaintManager.currentManager(tabs)
            val dirty = mutableListOf<Rectangle>()
            val observer =
                object : RepaintManager() {
                    override fun addDirtyRegion(
                        component: JComponent,
                        x: Int,
                        y: Int,
                        width: Int,
                        height: Int,
                    ) {
                        if (component === tabs) dirty.add(Rectangle(x, y, width, height))
                        previous.addDirtyRegion(component, x, y, width, height)
                    }
                }
            // A detached strip relays out on every paint, which clears Swing's rollover state.
            tabs.addNotify()
            try {
                tabs.validate()
                val fontTab = tabs.getBoundsAt(StudioSettingsSection.FONT.ordinal)
                val workspace = tabs.getBoundsAt(StudioSettingsSection.WORKSPACE.ordinal)
                val fontPixel = (fontTab.y + 1) * stripWidth + fontTab.x + 1
                val workspacePixel = (workspace.y + 1) * stripWidth + workspace.x + 1
                val idle = paintedPixels(tabs)
                RepaintManager.setCurrentManager(observer)

                fun move(
                    event: Int,
                    x: Int,
                    y: Int,
                ) {
                    dirty.clear()
                    tabs.dispatchEvent(MouseEvent(tabs, event, 0, 0, x, y, x, y, 0, false, MouseEvent.NOBUTTON))
                }

                move(MouseEvent.MOUSE_MOVED, fontTab.x + 1, fontTab.y + 1)
                assertTrue(dirty.any { it.contains(fontTab) }, "Entering the tab must repaint it")
                assertTrue(idle[fontPixel] != paintedPixels(tabs)[fontPixel])
                move(MouseEvent.MOUSE_MOVED, workspace.x + 1, workspace.y + 1)
                assertTrue(dirty.any { it.contains(fontTab) } && dirty.any { it.contains(workspace) })
                val moved = paintedPixels(tabs)
                assertEquals(idle[fontPixel], moved[fontPixel])
                assertTrue(idle[workspacePixel] != moved[workspacePixel])
                move(MouseEvent.MOUSE_EXITED, -1, -1)
                assertTrue(dirty.any { it.contains(workspace) })
                assertEquals(idle[workspacePixel], paintedPixels(tabs)[workspacePixel])
                assertEquals(StudioSettingsSection.ACCENT.ordinal, tabs.selectedIndex)
            } finally {
                RepaintManager.setCurrentManager(previous)
                tabs.removeNotify()
            }
        }

    @Test
    fun `keyboard focus reaches the leading edge of a wrapped row and stays inset between tabs`() =
        onEdt {
            val fixture = fixture()
            val tabs = tabs(fixture.panel)
            val width = measureRowWidths(tabs)[StudioSettingsSection.VCS.ordinal]
            val previous = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            val focus =
                object : DefaultKeyboardFocusManager() {
                    override fun getFocusOwner(): Component = tabs
                }
            try {
                KeyboardFocusManager.setCurrentKeyboardFocusManager(focus)
                for (section in listOf(StudioSettingsSection.WORKSPACE, StudioSettingsSection.PLUGINS)) {
                    fixture.panel.render(view().copy(section = section))
                    val image = previewPixels(tabs, Dimension(width, JBUI.scale(400)))
                    val bounds = tabs.getBoundsAt(section.ordinal)
                    val inset = JBUI.scale(3)
                    val left = if (section == StudioSettingsSection.WORKSPACE) 0 else inset
                    val row = (bounds.y + inset) * width + bounds.x
                    val focusColor = UIManager.getColor("Component.focusColor") ?: tabs.foreground
                    assertEquals(focusColor.rgb, image[row + left])
                    if (left > 0) assertTrue(image[row] != focusColor.rgb)
                }
                assertTrue(fixture.events.navigation.isEmpty())
            } finally {
                KeyboardFocusManager.setCurrentKeyboardFocusManager(previous)
            }
        }

    @Test
    fun `a wrapped tab keeps its badge and responds to pointer and arrow navigation`() =
        onEdt {
            val fixture = fixture()
            val initial = view().copy(previewAccent = AccentHex.require("#F28779"))
            fixture.panel.render(initial.copy(pendingBadgeIds = StudioList(listOf("chrome-tint-external-themes"))))
            val tabs = tabs(fixture.panel)
            tabs.background = Color(0x242936)
            val widthThroughVcs = measureRowWidths(tabs)[StudioSettingsSection.VCS.ordinal]
            tabs.setSize(widthThroughVcs, JBUI.scale(400))
            layoutTree(tabs)
            assertEquals(tabs.insets.left, tabs.getBoundsAt(StudioSettingsSection.WORKSPACE.ordinal).x)
            val plugins = StudioSettingsSection.PLUGINS.ordinal
            val badge = tabs.getTabComponentAt(plugins) as JComponent
            assertEquals("Plugins, contains new settings", badge.accessibleContext.accessibleName)
            val accentLabel = tabs.getTabComponentAt(StudioSettingsSection.ACCENT.ordinal)
            val pluginsLabel = labels(badge).single { it.text == "Plugins" }
            val selectedText = accentLabel.foreground.rgb
            val idleText = pluginsLabel.foreground.rgb
            assertTrue(selectedText != idleText, "The active tab label should stand out")
            val bounds = tabs.getBoundsAt(plugins)
            tabs.dispatchEvent(
                MouseEvent(
                    tabs,
                    MouseEvent.MOUSE_PRESSED,
                    0,
                    0,
                    bounds.x + bounds.width / 2,
                    bounds.y + bounds.height / 2,
                    1,
                    false,
                    MouseEvent.BUTTON1,
                ),
            )
            assertEquals(plugins, tabs.selectedIndex)
            assertEquals(selectedText, pluginsLabel.foreground.rgb)
            assertEquals(idleText, accentLabel.foreground.rgb)

            val image = BufferedImage(tabs.width, tabs.height, BufferedImage.TYPE_INT_ARGB)
            val canvas = image.createGraphics()
            try {
                tabs.paint(canvas)
            } finally {
                canvas.dispose()
            }
            assertEquals(
                initial.acceptedAccent.toColor().rgb,
                image.getRGB(bounds.x + bounds.width / 2, bounds.y + bounds.height - 1),
            )
            assertEquals(
                (UIManager.getColor("Separator.separatorColor") ?: JBColor.border()).rgb,
                image.getRGB(bounds.x, bounds.y + bounds.height),
            )

            pressKey(tabs, KeyEvent.VK_LEFT)
            pressKey(tabs, KeyEvent.VK_UP)
            pressKey(
                tabs,
                KeyEvent.VK_PAGE_DOWN,
                InputEvent.CTRL_DOWN_MASK,
                JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,
            )
            pressKey(tabs, KeyEvent.VK_KP_LEFT)
            assertEquals(
                listOf(
                    StudioSettingsSection.PLUGINS,
                    StudioSettingsSection.WORKSPACE,
                    StudioSettingsSection.ACCENT,
                    StudioSettingsSection.FONT,
                    StudioSettingsSection.ACCENT,
                ),
                fixture.events.navigation,
                "Look and feel ${UIManager.getLookAndFeel().name}, " +
                    "selection follows focus=${UIManager.get("TabbedPane.selectionFollowsFocus")}",
            )
        }

    @Test
    fun `read only and recovery status reuse explicit control permissions without semantic commands`(): Unit =
        onEdt {
            val fixture = fixture()
            val initial = view()
            val profiles =
                initial.profiles.copy(
                    rows = StudioList(initial.profiles.rows.map { it.copy(isEnabled = false) }),
                )
            fixture.panel.render(initial.copy(profiles = profiles, authority = AuthorityStatus.READ_ONLY))
            assertTrue(labels(fixture.panel).any { it.text == "Read-only settings" })
            assertFalse(descendants(fixture.panel).filterIsInstance<JComboBox<*>>().single().isEnabled)
            fixture.panel.render(initial.copy(profiles = profiles, authority = AuthorityStatus.RECOVERY))
            assertTrue(labels(fixture.panel).any { it.text == "Recovery required" })
            assertTrue(
                descendants(fixture.panel).filterIsInstance<JToggleButton>().single { it.text == "Draft" }.isEnabled,
            )
            assertTrue(fixture.events.selections.isEmpty())
            assertTrue(fixture.events.previews.isEmpty())
            assertTrue(fixture.events.navigation.isEmpty())
        }

    @Test
    fun `accepted badge refresh keeps visible row hints until the dialog reopens`(): Unit =
        onEdt {
            val first = fixture().panel
            first.render(view().copy(pendingBadgeIds = StudioList(listOf("work-profiles", "settings-draft-preview"))))
            assertEquals(2, labels(first).count { it.text == "New" && it.isVisible })

            first.render(view())
            assertEquals(2, labels(first).count { it.text == "New" && it.isVisible })

            val reopened = fixture().panel
            reopened.render(view())
            assertFalse(labels(reopened).any { it.text == "New" && it.isVisible })
        }

    @Test
    fun `status and community stay in the header without displacing tabs when the draft changes`() =
        onEdt {
            val fixture = fixture(profileActions = JPopupMenu(), version = "3.0.0-preview")
            val panel = fixture.panel
            val initial = view()
            panel.render(initial)
            val pages = tabs(panel)
            val status = labels(panel).single { it.text == "No pending changes" }
            val community = descendants(panel).filterIsInstance<ActionLink>().single { it.text == "Community" }
            val version = labels(panel).single { it.text == "3.0.0-preview" }
            val profile = labels(panel).single { it.text == "Profile" }

            fun bounds(item: Component) = SwingUtilities.convertRectangle(item.parent, item.bounds, panel)

            fun checkHeader(state: StudioSettingsView): Rectangle {
                panel.render(state)
                repeat(4) { layoutTree(panel) }
                val message = bounds(status)
                val menu = bounds(community)
                val page = bounds(pages.selectedComponent)
                for (item in listOf(status, community)) {
                    val area = bounds(item)
                    assertTrue(panel.bounds.contains(area), "Offscreen ${item.javaClass.simpleName} at ${panel.width}")
                    assertTrue(area.width >= item.preferredSize.width)
                    assertTrue(area.maxY <= page.y)
                    assertFalse(area.intersects(bounds(profile)))
                    for (index in 0 until pages.tabCount) {
                        val tab = SwingUtilities.convertRectangle(pages, pages.getBoundsAt(index), panel)
                        assertFalse(area.intersects(tab))
                    }
                }
                assertFalse(message.intersects(menu))
                if (panel.width >= 924) {
                    assertTrue(message.x >= bounds(version).maxX)
                    assertTrue(message.maxX <= bounds(profile).x)
                    assertEquals(
                        bounds(version).y + version.getBaseline(version.width, version.height),
                        message.y + status.getBaseline(status.width, status.height),
                    )
                    assertEquals(bounds(pages).y + pages.getBoundsAt(0).centerY, menu.centerY, 1.0)
                } else if (panel.width == 402) {
                    assertTrue(message.y >= bounds(profile).maxY)
                    if (message.maxX + StudioUiTokens.spacing().pairedGap <= menu.x) {
                        assertEquals(message.centerY, menu.centerY, 1.0)
                    } else {
                        assertTrue(message.maxY + StudioUiTokens.spacing().fieldGap <= menu.y)
                    }
                }
                return page
            }

            val pending = initial.copy(profiles = initial.profiles.copy(hasPendingChanges = true))
            for (width in listOf(924, 829, 679, 616, 519, 402, 924)) {
                panel.setSize(width, 550)
                val before = checkHeader(initial)
                assertEquals(before, checkHeader(pending))
                assertEquals("Pending changes", status.text)
            }
            panel.setSize(402, 550)
            val recovery =
                initial.copy(
                    authority = AuthorityStatus.RECOVERY,
                    acceptedCleanupPending = true,
                    pendingBadgeIds = StudioList(listOf("accent-from-project-icon")),
                )
            val notice = "Applied; cleanup needs attention"
            val twoLines = "Applied;\ncleanup needs attention"
            val margins = panel.insets.left + panel.insets.right

            fun oneLineWidth() = status.getFontMetrics(status.font).stringWidth(notice) + margins

            status.font = status.font.deriveFont(20f)
            checkHeader(recovery)
            assertEquals(if (panel.width >= oneLineWidth()) notice else twoLines, status.text)
            val review = descendants(panel).filterIsInstance<ActionLink>().single { it.text == "Review new settings" }
            assertTrue(review.isVisible)
            assertTrue(bounds(review).maxY <= bounds(status).y)
            status.font = status.font.deriveFont(26f)
            checkHeader(recovery)
            assertEquals(notice, status.accessibleContext.accessibleName)
            val fittingWidth = oneLineWidth()
            panel.setSize(fittingWidth - 1, 550)
            checkHeader(recovery)
            assertEquals(twoLines, status.text)
            val wrapped = status.height
            panel.setSize(fittingWidth, 550)
            repeat(4) { layoutTree(panel) }
            assertEquals(notice, status.text)
            assertTrue(status.height < wrapped)
            assertTrue(fixture.events.navigation.isEmpty())
        }

    @Test
    fun `Community remains legible on both light and dark surfaces`() =
        onEdt {
            val panel = fixture().panel
            val link = descendants(panel).filterIsInstance<ActionLink>().single { it.text == "Community" }
            for (surface in listOf(Color(0xF8F9FA), Color(0x242936))) {
                link.background = surface
                val contrast = WcagForeground.contrastRatio(link.foreground, surface)
                assertTrue(contrast >= WcagForeground.TextTarget.PRIMARY_TEXT.minRatio, "Contrast: $contrast")
            }
        }

    @Test
    fun `community actions are sent to the host only when selected from their own menu`(): Unit =
        onEdt {
            val profileMenu = JPopupMenu()
            val fixture = fixture(profileActions = profileMenu)
            fixture.panel.render(view().copy(authority = AuthorityStatus.READ_ONLY))
            val link = descendants(fixture.panel).filterIsInstance<ActionLink>().single { it.text == "Community" }
            val menu = requireNotNull(link.componentPopupMenu)
            assertTrue(menu !== profileMenu)
            assertTrue(link.isEnabled && link.isFocusable)
            assertTrue(link.icon.iconWidth > 0)
            val actions = menu.components.filterIsInstance<JMenuItem>()
            assertEquals(listOf("Share Your Setup", "Request a Feature"), actions.map { it.text })
            var openedBy: Component?
            link.componentPopupMenu =
                object : JPopupMenu() {
                    override fun show(
                        invoker: Component,
                        x: Int,
                        y: Int,
                    ) {
                        openedBy = invoker
                    }
                }
            for (key in listOf(KeyEvent.VK_DOWN, KeyEvent.VK_ENTER)) {
                openedBy = null
                pressKey(link, key)
                assertSame(link, openedBy)
            }
            link.componentPopupMenu = menu
            assertTrue(fixture.events.community.isEmpty())

            actions.forEach { it.doClick(0) }

            assertEquals(
                listOf(StudioCommunityLink.SHARE_SETUP, StudioCommunityLink.REQUEST_FEATURE),
                fixture.events.community,
            )
        }

    private fun view(): StudioSettingsView {
        val whisper = StudioProfileChoice.Profile(ProfileId("whisper"))
        val ambient = StudioProfileChoice.Profile(ProfileId("ambient"))
        val rows =
            mapOf(whisper to "Whisper", ambient to "Ambient").map { entry ->
                StudioProfileRow(
                    entry.key,
                    StudioProfileLabel(entry.value),
                    StudioProfileKind.FACTORY,
                    StudioList(emptyList()),
                    isCurrent = entry.key == whisper,
                    isEnabled = true,
                )
            }
        return StudioSettingsView(
            StudioProfileView(
                StudioList(rows),
                whisper,
                "Whisper",
                PreviewMode.CURRENT,
                isPreviewEnabled = true,
                hasPendingChanges = false,
            ),
            StudioSettingsSection.ACCENT,
            AuthorityStatus.READY,
            acceptedAccent = AccentHex.require("#FFCD66"),
            previewAccent = AccentHex.require("#FFCD66"),
            pendingBadgeIds = StudioList(emptyList()),
        )
    }

    private fun fixture(
        accent: StudioSectionContent? = null,
        profileActions: JPopupMenu? = null,
        version: String = "3.0.0",
        beforePreview: (StudioSettingsSection, PreviewMode) -> Unit = { _, _ -> },
    ): Fixture {
        val selections = mutableListOf<StudioProfileChoice>()
        val previews = mutableListOf<PreviewMode>()
        val navigation = mutableListOf<StudioSettingsSection>()
        val community = mutableListOf<StudioCommunityLink>()
        val rendered = mutableMapOf<StudioSettingsSection, MutableList<PreviewMode>>()
        val groups = mutableMapOf<StudioSettingsSection, DetailGroup>()
        val font = FontPreviewComponent()
        val vcs = VcsColorPreviewComponent(AyuVariant.MIRAGE)
        val glow = GlowGroupPanel()
        val sections =
            StudioSettingsSection.entries.map { section ->
                if (section == StudioSettingsSection.ACCENT && accent != null) return@map accent
                val sample =
                    when (section) {
                        StudioSettingsSection.FONT -> font
                        StudioSettingsSection.VCS -> vcs
                        StudioSettingsSection.GLOW -> glow
                        else -> JPanel()
                    }
                val detail =
                    JPanel().apply {
                        add(JCheckBox("Retained option", true))
                        isVisible = false
                    }
                val disclosure =
                    JToggleButton("More settings").apply {
                        addActionListener { detail.isVisible = isSelected }
                    }
                groups[section] = DetailGroup(disclosure, detail)
                val body =
                    JPanel(BorderLayout()).apply {
                        add(sample, BorderLayout.NORTH)
                        add(disclosure, BorderLayout.CENTER)
                        add(detail, BorderLayout.SOUTH)
                    }
                StudioSectionContent(section, body, preview = { mode ->
                    beforePreview(section, mode)
                    rendered.getOrPut(section) { mutableListOf() }.add(mode)
                    updatePreview(sample, mode)
                })
            }
        val panel =
            StudioSettingsPanel(
                sections.reversed(),
                version,
                selections::add,
                previews::add,
                navigation::add,
                community::add,
                profileActions,
            )
        return Fixture(
            panel,
            sections,
            Events(selections, previews, navigation, community),
            rendered,
            groups,
            mapOf(
                StudioSettingsSection.FONT to font,
                StudioSettingsSection.VCS to vcs,
                StudioSettingsSection.GLOW to glow,
            ),
        )
    }

    private fun updatePreview(
        component: JComponent,
        mode: PreviewMode,
    ) {
        val isDraft = mode == PreviewMode.DRAFT
        when (component) {
            is FontPreviewComponent -> {
                component.updateSettings(
                    if (isDraft) 18f else 13f,
                    1.3f,
                    true,
                    FontWeight.REGULAR,
                )
            }

            is VcsColorPreviewComponent -> {
                component.updatePreview(
                    AyuVariant.MIRAGE,
                    VcsPreviewIntensities(diffViewer = if (isDraft) 80 else 20),
                )
            }

            is GlowGroupPanel -> {
                component.updatePreview(
                    GlowPreview(
                        GlowShape.SOLID,
                        GlowStyle.SOFT,
                        if (isDraft) 80 else 20,
                        2,
                        Color.ORANGE,
                        true,
                        WaveformConfig(),
                    ),
                )
            }
        }
    }

    private class Fixture(
        val panel: StudioSettingsPanel,
        val sections: List<StudioSectionContent>,
        val events: Events,
        val rendered: Map<StudioSettingsSection, List<PreviewMode>>,
        val groups: Map<StudioSettingsSection, DetailGroup>,
        val samples: Map<StudioSettingsSection, JComponent>,
    )

    private data class Events(
        val selections: List<StudioProfileChoice>,
        val previews: List<PreviewMode>,
        val navigation: List<StudioSettingsSection>,
        val community: List<StudioCommunityLink>,
    )

    private data class DetailGroup(
        val disclosure: JToggleButton,
        val details: JPanel,
    )

    private fun tabs(panel: StudioSettingsPanel): JTabbedPane =
        descendants(panel).filterIsInstance<JTabbedPane>().single()

    // Each native label has its own platform font. Measure how much space the row needs through each tab.
    private fun measureRowWidths(tabs: JTabbedPane): List<Int> {
        tabs.setSize(JBUI.scale(1200), JBUI.scale(400))
        layoutTree(tabs)
        return (0 until tabs.tabCount).map { index ->
            val bounds = tabs.getBoundsAt(index)
            assertEquals(tabs.getBoundsAt(0).y, bounds.y)
            bounds.x + bounds.width + tabs.insets.right
        }
    }

    private fun pressKey(
        component: JComponent,
        key: Int,
        modifiers: Int = 0,
        condition: Int = JComponent.WHEN_FOCUSED,
    ) {
        val binding = component.getInputMap(condition).get(KeyStroke.getKeyStroke(key, modifiers))
        val action = requireNotNull(component.actionMap.get(binding))
        action.actionPerformed(ActionEvent(component, ActionEvent.ACTION_PERFORMED, ""))
    }

    private fun previewPixels(
        component: JComponent,
        size: Dimension = component.preferredSize,
    ): IntArray {
        component.size = size
        layoutTree(component)
        return paintedPixels(component)
    }

    private fun paintedPixels(component: JComponent): IntArray {
        val size = component.size
        val image = BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            component.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image.getRGB(0, 0, size.width, size.height, null, 0, size.width)
    }

    private fun tabTitles(panel: StudioSettingsPanel): List<String> =
        tabs(panel).let { pane -> (0 until pane.tabCount).map(pane::getTitleAt) }

    private fun labels(container: Container): List<JLabel> = descendants(container).filterIsInstance<JLabel>()

    private fun layoutTree(container: Container) {
        container.doLayout()
        container.components.filterIsInstance<Container>().forEach(::layoutTree)
    }

    private fun descendants(container: Container): List<Component> =
        container.components.flatMap { child ->
            listOf(child) +
                if (child is Container) descendants(child) else emptyList()
        }

    private fun onEdt(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action() else SwingUtilities.invokeAndWait(action)
    }
}
