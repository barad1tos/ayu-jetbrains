package dev.ayuislands.studio.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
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
import java.awt.Dimension
import java.awt.Point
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
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JTabbedPane
import javax.swing.JToggleButton
import javax.swing.KeyStroke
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
            val caption = labels(fixture.panel).single { it.text == "Global accent sample" }
            assertEquals("Global accent sample · #FFCC66", caption.accessibleContext.accessibleName)

            val longName = StudioProfileLabel("Current appearance in this project")
            val named =
                current.profiles.rows
                    .first()
                    .copy(label = longName)
            val draftView = current.profiles.copy(preview = PreviewMode.DRAFT, rows = StudioList(listOf(named)))
            fixture.panel.render(current.copy(profiles = draftView))
            assertEquals("Global accent sample · #5CCFE6", caption.accessibleContext.accessibleName)
            assertTrue(fixture.events.previews.isEmpty())

            val panel = fixture.panel
            val sample = descendants(panel).single { it.accessibleContext?.accessibleName == "Global accent sample" }
            val comparison = descendants(panel).single { it.accessibleContext?.accessibleName == "Compare preview" }
            val palette = descendants(panel).filterIsInstance<StudioAccentPalette>().single()
            val swatch = descendants(palette).filterIsInstance<JToggleButton>().first()
            for (width in listOf(679, 646, 645, 644, 519, 402, 1059, 645, 646, 679)) {
                panel.setSize(width, 875)
                repeat(4) { layoutTree(panel) }
                val row = SwingUtilities.convertRectangle(comparison.parent, comparison.bounds, panel)
                val image = SwingUtilities.convertRectangle(sample.parent, sample.bounds, panel)
                val colors = SwingUtilities.convertRectangle(swatch.parent, swatch.bounds, panel)
                assertEquals(image.x, row.x)
                assertEquals(image.width, row.width)
                assertTrue(row.height > 0)
                assertEquals(JBUI.scale(10), image.y - row.y - row.height)
                if (width <= 645) {
                    assertEquals(image.x, colors.x, "Stack the palette below the preview at $width")
                    assertTrue(colors.y > image.y + image.height)
                    assertEquals(image.width, palette.width)
                } else {
                    assertEquals(JBUI.scale(36), colors.x - image.x - image.width)
                    assertTrue(colors.y in row.y..image.y, "Align the palette heading with the comparison")
                }
                assertTrue(image.x + image.width <= panel.width)
                assertSame(swatch, descendants(palette).filterIsInstance<JToggleButton>().first())
            }
            fixture.panel.render(current)
            assertEquals("Global accent sample · #FFCC66", caption.accessibleContext.accessibleName)
            assertEquals(caption.accessibleContext.accessibleName, sample.accessibleContext.accessibleDescription)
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
            assertEquals(1, labels(fixture.panel).count { it.text == "v3.0.0" })
            assertEquals(1, labels(fixture.panel).count { it.text == "No pending changes" })
            assertEquals(1, descendants(fixture.panel).filterIsInstance<StudioProfileControls>().size)
            assertFalse(labels(fixture.panel).any { it.text == "Quick Switcher" })
        }

    @Test
    fun `Mirage landscape shows the sun and green island in the header crop`() =
        onEdt {
            val thumbnail = labels(StudioSettingsIdentity("3.0.0", AyuVariant.MIRAGE)).single { it.icon != null }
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
            val fixture = fixture(profileActions = JPopupMenu())
            val panel = fixture.panel
            panel.render(view())
            val components = descendants(panel)
            val wordmark = components.single { it.accessibleContext?.accessibleName == "Ayu Islands" }
            val picker = components.filterIsInstance<JComboBox<*>>().single()
            val actions =
                components.filterIsInstance<JButton>().single {
                    it.accessibleContext.accessibleName == "Profile actions"
                }
            val current = components.filterIsInstance<JToggleButton>().single { it.text == "Current" }

            for (width in listOf(679, 519, 402, 519)) {
                panel.setSize(width, 955)
                layoutTree(panel)
                layoutTree(panel)
                val brand = SwingUtilities.convertRectangle(wordmark.parent, wordmark.bounds, panel)
                val profile = SwingUtilities.convertPoint(picker, Point(), panel)
                val menu = SwingUtilities.convertPoint(actions, Point(), panel)
                val preview = SwingUtilities.convertPoint(current, Point(), panel)
                if (width >= 519) {
                    assertTrue(profile.y < brand.y + brand.height, "Profile must align with the brand at $width px")
                } else {
                    assertTrue(profile.y >= brand.y + brand.height, "Profile must wrap below the brand at $width px")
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

            for (width in listOf(639, 491, 378)) checkLayout(JBUI.scale(width))
            assertEquals(listOf(7), checkLayout(rowWidths.last()))
            assertEquals(listOf(6, 1), checkLayout(rowWidths.last() - 1))
            assertEquals(listOf(5, 2), checkLayout(rowWidths[StudioSettingsSection.WORKSPACE.ordinal] - 1))
            assertEquals(listOf(7), checkLayout(rowWidths.last()))
        }

    @Test
    fun `a wrapped tab keeps its badge and responds to pointer and arrow navigation`() =
        onEdt {
            val fixture = fixture()
            val initial = view()
            fixture.panel.render(initial.copy(pendingBadgeIds = StudioList(listOf("chrome-tint-external-themes"))))
            val tabs = tabs(fixture.panel)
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

            pressTabKey(tabs, KeyEvent.VK_LEFT)
            pressTabKey(tabs, KeyEvent.VK_UP)
            pressTabKey(
                tabs,
                KeyEvent.VK_PAGE_DOWN,
                InputEvent.CTRL_DOWN_MASK,
                JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,
            )
            pressTabKey(tabs, KeyEvent.VK_KP_LEFT)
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
    fun `community actions are sent to the host only when clicked`(): Unit =
        onEdt {
            val fixture = fixture()
            fixture.panel.render(view())
            assertTrue(fixture.events.community.isEmpty())

            val links = descendants(fixture.panel).filterIsInstance<ActionLink>()
            links.single { it.text == "Share Your Setup" }.doClick()
            links.single { it.text == "Request a Feature" }.doClick()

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
            AccentHex.require("#FFCD66"),
            StudioList(emptyList()),
        )
    }

    private fun fixture(
        accent: StudioSectionContent? = null,
        profileActions: JPopupMenu? = null,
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
                "3.0.0",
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

    private fun pressTabKey(
        tabs: JTabbedPane,
        key: Int,
        modifiers: Int = 0,
        condition: Int = JComponent.WHEN_FOCUSED,
    ) {
        val binding = tabs.getInputMap(condition).get(KeyStroke.getKeyStroke(key, modifiers))
        val action = requireNotNull(tabs.actionMap.get(binding))
        action.actionPerformed(ActionEvent(tabs, ActionEvent.ACTION_PERFORMED, ""))
    }

    private fun previewPixels(
        component: JComponent,
        size: Dimension = component.preferredSize,
    ): IntArray {
        component.size = size
        layoutTree(component)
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
