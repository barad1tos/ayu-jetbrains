package dev.ayuislands.studio.ui

import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.ui.ColorUtil
import com.intellij.ui.Graphics2DDelegate
import com.intellij.ui.components.ActionLink
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AccentGroup
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.settings.AyuIslandsPreviewPanel
import dev.ayuislands.settings.mappings.ProjectMappingsTableModel
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.catalogTestWork
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.DraftTracking
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinRow
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioDraftPolicy
import org.junit.Test
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.DefaultKeyboardFocusManager
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.KeyboardFocusManager
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JToggleButton
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.plaf.basic.BasicHTML
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioAccentSectionTest {
    @Test
    fun `Custom opens the color chip and the global palette keeps both actions by its title`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val panel = editor.section.content.component
            pixels(panel, 720)
            val label = descendants(panel).filterIsInstance<JLabel>().single { it.text == "Custom" }
            val tile = label.labelFor as JButton
            assertTrue(tile.isFocusable)
            assertEquals(7, tile.text.length)
            assertEquals(18, tile.icon.iconWidth)
            assertEquals("Choose custom accent color", tile.accessibleContext.accessibleName)
            assertTrue(tile.width >= 110)
            assertEquals(8, tile.x - label.x - label.width)
            val shuffle = editor.button("Shuffle")
            val reset = editor.button("Reset to default")
            assertTrue(shuffle is ActionLink && reset is ActionLink)
            val title = descendants(panel).filterIsInstance<JLabel>().single { it.text == "Global accent" }

            fun bounds(c: Component) = SwingUtilities.convertRectangle(c.parent, c.bounds, panel)
            assertTrue(bounds(title).maxX < bounds(shuffle).x)
            assertTrue(bounds(shuffle).maxX < bounds(reset).x)
            assertEquals(panel.width, bounds(reset).x + reset.width)
            assertTrue(bounds(shuffle).maxY <= bounds(editor.swatches.first()).y)
            assertTrue(bounds(tile).y >= bounds(editor.swatches.last()).maxY)
            repeat(3) { pixels(panel, 245) }
            assertTrue(bounds(title).maxY <= bounds(shuffle).y)
            assertTrue(bounds(reset).maxX <= panel.width)
            label.dispatchEvent(MouseEvent(label, MouseEvent.MOUSE_CLICKED, 0, 0, 1, 1, 1, false, MouseEvent.BUTTON1))
            assertEquals(1, editor.pickerStarts.size)
            assertTrue(editor.edits.isEmpty())
            assertFalse(editor.showsHistory())
        }
    }

    @Test
    fun `custom and generated colors can be recalled independently within their own draft and variant`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            assertFalse(editor.showsHistory())
            editor.custom = { AccentHex.require("#123abc") }
            editor.customTile.doClick()
            assertTrue(editor.showsHistory())
            assertEquals("#123ABC", editor.customTile.text)
            editor.button("Shuffle").doClick()
            editor.swatches.first().doClick()
            val saved = editor.button("Saved custom · #123ABC")
            val generated = editor.button("Last generated · #596874")
            assertFalse(editor.shows(saved))
            editor.toggleHistory()
            assertTrue(editor.shows(saved) && editor.shows(generated))
            for (width in listOf(740, 350, 740)) {
                pixels(editor.section.content.component, width)
                assertTrue(editor.shows(saved) && editor.shows(generated))
                assertTrue(generated.x + generated.width <= generated.parent.width)
            }
            saved.doClick()
            assertEquals(RawValue.Text("#123abc"), editor.raw("mirageAccent"))
            generated.doClick()
            assertEquals(RawValue.Text("#596874"), editor.raw("mirageAccent"))
            assertEquals(1, editor.pickerStarts.size)
            assertEquals(1, editor.shuffled.size)
            val original = editor.view
            editor.render(original.copy(variant = AyuVariant.LIGHT))
            assertFalse(editor.showsHistory())
            editor.render(original.copy(draft = original.draft.copy(id = DraftId("another"))))
            assertFalse(editor.showsHistory())
            editor.render(original.copy(systemPolicy = SystemAccentPolicy.FORCE_ON))
            assertTrue(editor.showsHistory())
            assertFalse(saved.isEnabled || generated.isEnabled)
            editor.render(original.copy(isEditable = false))
            assertFalse(saved.isEnabled || generated.isEnabled)
            editor.render(original)
            assertTrue(saved.isEnabled && generated.isEnabled)
            assertSame(saved, editor.button("Saved custom · #123ABC"))
            assertEquals(5, editor.edits.size)
        }
    }

    @Test
    fun `recent colors restore the last successful picks after cancellation and edits in other drafts`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val shuffle = editor.button("Shuffle")
            editor.custom = { AccentHex.require("#123ABC") }
            editor.customTile.doClick()
            shuffle.doClick()
            editor.custom = { AccentHex.require("#337799") }
            editor.customTile.doClick()
            editor.generated = AccentHex.require("#559977")
            shuffle.doClick()
            val original = editor.view
            editor.custom = { null }
            editor.customTile.doClick()
            editor.render(original.copy(draft = original.draft.copy(id = DraftId("other"))))
            editor.generated = AccentHex.require("#101234")
            shuffle.doClick()
            editor.render(original.copy(variant = AyuVariant.LIGHT))
            editor.custom = { AccentHex.require("#AABBDD") }
            editor.customTile.doClick()
            editor.render(original)
            editor.toggleHistory()
            editor.button("Saved custom · #337799").doClick()
            assertEquals(RawValue.Text("#337799"), editor.raw("mirageAccent"))
            editor.button("Last generated · #559977").doClick()
            assertEquals(RawValue.Text("#559977"), editor.raw("mirageAccent"))
        }
    }

    @Test
    fun `palette actions meet text contrast on both light and dark surfaces`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val shuffle = editor.button("Shuffle")
            for (surface in listOf(Color(0xF8F9FA), Color(0x242936), Color(0x10141C))) {
                shuffle.background = surface
                val contrast = WcagForeground.contrastRatio(shuffle.foreground, surface)
                assertTrue(contrast >= WcagForeground.TextTarget.PRIMARY_TEXT.minRatio, "Contrast was $contrast")
            }
        }
    }

    @Test
    fun `project paths keep the folder visible and the full key available on resize`() {
        SwingUtilities.invokeAndWait {
            val home = System.getProperty("user.home")
            val project = StudioPinRow("$home/git/github.com/barad1tos/noxctl", "noxctl", "#FFCC66")
            val other = project.copy(key = "${home}2/git/noxctl")
            val homeProject = project.copy(key = home, name = null)
            val literal = project.copy(key = "<html><b>literal</b>/noxctl")
            val table = StudioPinTable(StudioPinKind.PROJECT)
            table.render(listOf(project, other, homeProject, literal))
            table.selectKey(project.key)

            fun cell(
                row: Int,
                column: Int,
            ): JLabel = table.prepareRenderer(table.getCellRenderer(row, column), row, column) as JLabel

            val path = ProjectMappingsTableModel.COLUMN_PATH
            for (width in listOf(760, 315, 760)) {
                table.setSize(width, table.rowHeight * table.rowCount)
                table.doLayout()
                val label = cell(0, path)
                val text = FileUtil.toSystemIndependentName(label.text.trim())
                assertEquals(project.key, label.toolTipText)
                assertEquals(project.key, table.getValueAt(0, path))
                assertEquals(project, table.selectedPin())
                assertTrue(label.preferredSize.width <= table.getCellRect(0, path, false).width, text)
                if (width == 760) {
                    assertEquals("~/git/github.com/barad1tos/noxctl", text)
                } else {
                    assertTrue(text.startsWith("…") && text.endsWith("/noxctl"), text)
                }
                val name = cell(0, ProjectMappingsTableModel.COLUMN_PROJECT)
                assertEquals("noxctl", name.text.trim())
                assertNull(name.toolTipText)
            }
            table.setSize(1800, table.height)
            table.doLayout()
            assertEquals(other.key, cell(1, path).text.trim())
            val homeCell = cell(2, path)
            assertEquals("~", homeCell.text.trim())
            assertEquals(home, homeCell.toolTipText)
            assertEquals(home, table.getValueAt(2, path))
            val bounds = table.getCellRect(3, path, false)
            val hover = MouseEvent(table, MouseEvent.MOUSE_MOVED, 0L, 0, bounds.x + 1, bounds.y + 1, 0, false)
            val tooltip = requireNotNull(table.getToolTipText(hover))
            assertFalse(BasicHTML.isHTMLString(tooltip))
            assertEquals(literal.key, tooltip.trimStart())
            assertEquals(literal.key, table.getValueAt(3, path))
        }
    }

    @Test
    fun `removing a project color names the next rule and cannot repeat a stale edit`() {
        SwingUtilities.invokeAndWait {
            var edits = 0
            val source = StudioAccentSource { error("Opening the project is a separate action") }
            val global = StudioGlobalAccent(AccentHex.require("#F28779"), followsSystem = false)
            val pin = ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, "#5CCFE6")
            val fallback = ResolvedAccent(AccentResolver.Source.PROJECT_FALLBACK, "#73D0FF")
            source.render("Sample", pin, global, fallback) { edits++ }
            val actions = descendants(source).filterIsInstance<ActionLink>()
            val release = actions.single { it.text == "Use project fallback" }
            val edit = actions.single { it !== release }
            assertTrue(release.accessibleContext.accessibleDescription.contains("#73D0FF"))
            for (width in listOf(896, 374, 227, 896)) {
                source.setSize(width, 0)
                source.setSize(width, source.preferredSize.height)
                source.doLayout()
                for (action in actions) {
                    assertTrue(source.visibleRect.contains(action.bounds))
                    assertEquals(action.preferredSize, action.size)
                }
                assertFalse(edit.bounds.intersects(release.bounds))
            }
            assertEquals(0, edits)
            release.doClick()
            assertEquals(1, edits)
            val language = ResolvedAccent(AccentResolver.Source.LANGUAGE_FALLBACK_OVERRIDE, "#FFCC66")
            source.render("Sample", pin, global, language) { edits++ }
            assertEquals("Use language fallback", release.text)
            source.render("Sample", pin, global, language.copy(hex = "broken")) { edits++ }
            assertEquals("Remove project pin", release.text)
            assertTrue(release.toolTipText.contains("invalid color"))
            val palette = ResolvedAccent(AccentResolver.Source.GLOBAL, global.stored.value)
            source.render("Sample", pin, global, palette) { edits++ }
            assertTrue(release.toolTipText.contains("Global palette · #F28779"))
            source.render("Sample", pin, global.copy(followsSystem = true), palette) { edits++ }
            assertEquals("Remove project pin", release.text)
            assertTrue(release.toolTipText.contains("otherwise #F28779"))
            source.render("Sample", pin, global)
            assertFalse(release.isVisible)
            assertEquals("View color source", edit.text)
            release.doClick()
            assertEquals(1, edits)
        }
    }

    @Test
    fun `the source keeps the hex visible for long project names and never invents a project or system color`() {
        SwingUtilities.invokeAndWait {
            var opened = 0
            val source = StudioAccentSource { opened++ }
            val link = descendants(source).filterIsInstance<ActionLink>().single { it.text == "View color source" }
            val manual = StudioGlobalAccent(AccentHex.require("#11ddaa"), followsSystem = false)
            source.render(null, null, manual)
            assertEquals("Global palette · #11DDAA", link.accessibleContext.accessibleDescription)
            source.render(null, null, manual.copy(followsSystem = true))
            assertEquals("Follow system accent", link.accessibleContext.accessibleDescription)
            val name = "<html>" + "long-project-".repeat(10)
            source.render(name, null, manual.copy(followsSystem = true))
            pixels(source, 227)
            val projectPin = AccentResolver.Source.PROJECT_OVERRIDE
            source.render(name, ResolvedAccent(projectPin, "#ccbbaa"), manual)
            for (width in listOf(805, 227, 374, 805)) {
                source.setSize(width, 0)
                assertTrue(Color(0xCCBBAA).rgb in pixels(source, width))
                val code = descendants(source).filterIsInstance<JLabel>().single { "#CCBBAA" in it.text.orEmpty() }
                assertTrue(code.isVisible && code.width > 0 && code.x + code.width <= source.width)
                assertFalse(code.bounds.intersects(link.bounds))
                assertTrue(link.y + link.height <= source.height)
                assertFalse(code.text.contains(name))
                assertTrue(code.toolTipText.contains(name))
                assertFalse(code.toolTipText.startsWith("<html>"))
                assertTrue(link.accessibleContext.accessibleDescription.contains(name))
            }
            assertEquals(0, opened)
            link.doClick()
            assertEquals(1, opened)
            source.render(name, ResolvedAccent(projectPin, "not a color"), manual)
            assertTrue(link.accessibleContext.accessibleDescription.contains("Invalid color"))
            assertFalse(Color(0xCCBBAA).rgb in pixels(source, 805))
        }
    }

    @Test
    fun `the standalone and form previews use the same variant and editor height as Studio`() {
        SwingUtilities.invokeAndWait {
            val preview = AyuIslandsPreviewPanel()
            val form = panel { preview.buildPanel(this, AyuVariant.LIGHT) }
            assertEquals(AyuVariant.LIGHT.defaultAccent, preview.previewAccentHex)
            val standalone = preview.createComponent()
            val embedded = preview.createComponent(leadingInset = 0)
            assertTrue(standalone.preferredSize.width > embedded.preferredSize.width)
            assertEquals(embedded.preferredSize.height, standalone.preferredSize.height)
            assertTrue(form.preferredSize.height >= embedded.preferredSize.height)
        }
    }

    @Test
    fun `the miniature keeps its panes separated and moves the controls below the editor before text gets cramped`() {
        SwingUtilities.invokeAndWait {
            val preview = AyuIslandsPreviewPanel().apply { previewGlowEnabled = false }
            val sample = preview.createComponent(leadingInset = 0)
            val accent = Color.decode(preview.previewAccentHex).rgb
            val original = pixels(sample, 805)
            val expectedGaps = mapOf(805 to 2, 651 to 2, 588 to 2, 491 to 1, 374 to 0, 258 to 0, 896 to 2)
            for (width in expectedGaps.keys) {
                val image = pixels(sample, width)
                val height = sample.height
                val gap = JBUI.scale(6)
                val top = height / 5
                val row = top * width
                val surface = image[row + 2 * gap]
                val frame = image[row + gap / 2]
                assertTrue(frame != surface, "Outer inset at $width")
                val gaps = (gap until width - gap).count { image[row + it] == frame && image[row + it - 1] != frame }
                assertEquals(expectedGaps.getValue(width), gaps, "Panel gaps at $width")
                val progress = AccentElementId.PROGRESS_BAR
                preview.previewToggles = mapOf(progress to false)
                val neutral = pixels(sample, width)
                preview.previewToggles = emptyMap()
                val track = image.indices.filter { image[it] != neutral[it] }
                assertTrue(track.isNotEmpty())
                if (width >= 588) {
                    assertTrue(track.all { it % width > width * 2 / 3 })
                } else {
                    assertTrue(track.all { it / width > height * 2 / 3 })
                    assertTrue(track.any { it % width < width * 2 / 3 }, "Progress below the editor at $width")
                }
                val rightInk = neutral.indices.count { it % width >= width * 3 / 4 && neutral[it] == accent }
                assertTrue(rightInk > 400, "Filled button at $width")
            }
            assertContentEquals(original, pixels(sample, 805))
        }
    }

    @Test
    fun `miniature text stays readable on the actual layered colors and light accents keep visible marks`() {
        SwingUtilities.invokeAndWait {
            val themes = mapOf(0x0D1017 to 0x9DA5B0, 0x1F2430 to 0xCCCAC2, 0xFFFFFF to 0x535763)
            for (background in themes.keys) {
                val surface = Color(background)
                val foreground = Color(themes.getValue(background))
                val previousText = UIManager.put("Label.foreground", foreground)
                val previousSurface = UIManager.put("TextField.background", surface)
                try {
                    val preview = AyuIslandsPreviewPanel().apply { previewGlowEnabled = false }
                    val sample = preview.createComponent(leadingInset = 0)
                    val hints = mutableMapOf<String, Int>()
                    val failures = mutableListOf<String>()
                    val colors = listOf("#FAFAFA", "#242936", "#F28779", "#5CCFE6", "#FFCC66", "#FFFFFF", "#1F2430")
                    val slate = "#8A9199"
                    for (hex in colors + slate) {
                        preview.previewAccentHex = hex
                        val normal = pixels(sample, 805)
                        val edge = sample.width * (sample.height / 2) + JBUI.scale(6)
                        assertEquals(surface.rgb, normal[edge], "Only controls should have accent outlines")
                        val image = BufferedImage(sample.width, sample.height, BufferedImage.TYPE_INT_RGB)
                        val contrast = mutableMapOf<String, Double>()
                        val paint = PreviewContrast(image.createGraphics(), image, contrast)
                        val hint = AccentElementId.INLAY_HINTS
                        if (hex == slate) preview.highlightedElement = hint
                        try {
                            sample.paint(paint)
                        } finally {
                            preview.highlightedElement = null
                            paint.dispose()
                        }
                        hints[hex] = paint.inks.getValue(": Color")
                        if (hex == slate) assertTrue(hint.displayName in contrast)
                        val examples = listOf("theme.color", "Palette.kt", "<b>", "</b>", "13", "preview")
                        assertTrue(contrast.keys.containsAll(examples))
                        for (token in contrast.keys) {
                            val ratio = contrast.getValue(token)
                            if (ratio < 4.5) failures.add("Text $token on $surface with $hex produced $ratio")
                        }
                        for (target in listOf(AccentElementId.PROGRESS_BAR, AccentElementId.SCROLLBAR)) {
                            preview.previewToggles = mapOf(target to false)
                            val neutral = pixels(sample, 805)
                            preview.previewToggles = emptyMap()
                            val changed = normal.indices.filter { normal[it] != neutral[it] }
                            val visible =
                                changed.any { WcagForeground.contrastRatio(Color(normal[it]), surface) >= 3.0 }
                            assertTrue(visible, "$target on $surface with $hex")
                            if (target == AccentElementId.SCROLLBAR) {
                                val band = changed.filter { it / sample.width == sample.height / 2 }
                                preview.highlightedElement = hint
                                val hovering = pixels(sample, 805)
                                preview.highlightedElement = null
                                for (frame in listOf(normal, hovering)) {
                                    val thumb = Color(frame[band[band.size / 2]])
                                    val track = Color(frame[band.first() - 1])
                                    val ratio = WcagForeground.contrastRatio(thumb, track)
                                    assertTrue(ratio >= 3.0, "Scrollbar over caret line with $hex produced $ratio")
                                }
                            }
                        }
                    }
                    if (hints.getValue("#F28779") == hints.getValue("#5CCFE6")) {
                        failures.add("Coral and Cyan painted the same inlay hint on $surface")
                    }
                    assertTrue(failures.isEmpty(), failures.joinToString())
                } finally {
                    UIManager.put("TextField.background", previousSurface)
                    UIManager.put("Label.foreground", previousText)
                }
            }
        }
    }

    @Test
    fun `each checkbox visibly changes its own mark even while the pointer stays on it`() {
        SwingUtilities.invokeAndWait {
            val preview = AyuIslandsPreviewPanel().apply { previewGlowEnabled = false }
            val sample = preview.createComponent(leadingInset = 0)
            val failures = mutableListOf<String>()
            val themes = mapOf(0x1F2430 to 0xCCCAC2, 0xFFFFFF to 0x535763, 0x0D1017 to 0x9DA5B0)
            for (surface in themes.keys) {
                val previousText = UIManager.put("Label.foreground", Color(themes.getValue(surface)))
                val previousSurface = UIManager.put("TextField.background", Color(surface))
                try {
                    for (accent in listOf("#F28779", "#8A9199")) {
                        preview.previewAccentHex = accent
                        for (width in listOf(785, 374)) {
                            failures += indistinctMarks(preview, sample, width, surface)
                        }
                    }
                } finally {
                    UIManager.put("TextField.background", previousSurface)
                    UIManager.put("Label.foreground", previousText)
                }
            }
            assertTrue(failures.isEmpty(), failures.take(8).joinToString())
        }
    }

    private fun indistinctMarks(
        preview: AyuIslandsPreviewPanel,
        sample: JComponent,
        width: Int,
        surface: Int,
    ): List<String> {
        val failures = mutableListOf<String>()
        val owners = mutableMapOf<Int, AccentElementId>()
        for (target in AccentElementId.entries.filter { it.group != AccentGroup.CHROME }) {
            for (hovered in listOf(false, true)) {
                preview.highlightedElement = target.takeIf { hovered }
                val enabled = pixels(sample, width)
                preview.previewToggles = mapOf(target to false)
                val disabled = pixels(sample, width)
                preview.previewToggles = emptyMap()
                val difference = enabled.indices.filter { enabled[it] != disabled[it] }
                val distinct =
                    difference.count {
                        WcagForeground.contrastRatio(Color(enabled[it]), Color(disabled[it])) >= 2.0
                    }
                // A visible stroke must change, not just a barely different tint or an antialiased edge.
                if (distinct < JBUI.scale(12)) {
                    val palette = "${surface.toString(16)} with ${preview.previewAccentHex}"
                    failures += "$target on $palette, $width px, hover=$hovered"
                }
                if (hovered) {
                    assertTrue(
                        difference.all { owners[it] == target },
                        "$target changed pixels outside its mark on hover",
                    )
                } else {
                    assertTrue(difference.none { it in owners }, "$target repainted another effect")
                    difference.forEach { owners[it] = target }
                }
                assertContentEquals(enabled, pixels(sample, width))
            }
        }
        preview.highlightedElement = null
        return failures
    }

    @Test
    fun `the miniature keeps every element visible and restores it after a hover or conflict`() {
        SwingUtilities.invokeAndWait {
            val preview = AyuIslandsPreviewPanel().apply { previewGlowEnabled = false }
            val sample = preview.createComponent(leadingInset = 0)
            val normal = pixels(sample)
            for (target in AccentElementId.entries.filter { it.group != AccentGroup.CHROME }) {
                preview.previewToggles = mapOf(target to false)
                assertFalse(normal.contentEquals(pixels(sample)), target.displayName)
                preview.previewToggles = emptyMap()
                preview.previewConflicts = setOf(target)
                assertFalse(normal.contentEquals(pixels(sample)), target.displayName)
                preview.previewConflicts = emptySet()
                preview.highlightedElement = target
                assertFalse(normal.contentEquals(pixels(sample)), target.displayName)
                preview.highlightedElement = null
                assertContentEquals(normal, pixels(sample))
            }
        }
    }

    @Test
    fun `the rounded editor follows the comparison independently of the draft palette`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val section = editor.section.content
            val sample = editor.sample
            pixels(section.component, 720)
            val initial = pixels(sample)
            editor.swatches.first { !it.isSelected }.doClick()
            val draft = editor.view.draft
            section.preview(PreviewMode.DRAFT)
            val draftHex = editor.customTile.text
            assertEquals(RawValue.Text(draftHex), editor.raw("mirageAccent"))
            val changed = pixels(sample)
            assertEquals(JBUI.scale(146), sample.height)
            assertTrue(changed.first() != changed[sample.width * 12 + 12])
            assertTrue(initial.indices.any { it < sample.width * 32 && initial[it] != changed[it] })
            val tabEnd = sample.width * JBUI.scale(29)
            assertTrue(
                (0..<tabEnd).any { it % sample.width > sample.width * 3 / 4 && initial[it] != changed[it] },
                "The global HEX should change independently of the progress bar",
            )
            section.preview(PreviewMode.CURRENT)
            assertEquals(draftHex, editor.customTile.text)
            assertContentEquals(initial, pixels(sample))
            assertEquals(draft, editor.view.draft)
            assertEquals(1, editor.edits.size)
        }
    }

    @Test
    fun `an accent gesture updates Draft immediately while Current and Cancel keep the accepted sample`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val sample = editor.sample
            val accepted = editor.view.accepted
            val acceptedHex = editor.customTile.text
            val acceptedPixels = pixels(sample)
            val preset = AYU_ACCENT_PRESETS.single { it.name == "Gold" }
            val custom = editor.customTile
            assertTrue(custom.isSelected)
            assertFalse(editor.swatch(preset.hex).isSelected)

            editor.section.content.preview(PreviewMode.DRAFT)
            assertContentEquals(acceptedPixels, pixels(sample))
            editor.swatch(preset.hex).doClick()

            assertEquals(RawValue.Text(preset.hex), editor.raw("mirageAccent"))
            with(editor.view.draft.tracking) {
                assertEquals(listOf("mirageAccent"), touched.map { it.field.name })
                assertEquals(RotationAcceptanceOrigin.LOCAL_APPEARANCE_EDIT, rotationOrigin)
            }
            assertEquals(accepted, editor.view.accepted)
            assertEquals(preset.hex, custom.text)
            assertFalse(acceptedPixels.contentEquals(pixels(sample)))
            assertTrue(editor.swatch(preset.hex).isSelected)
            assertFalse(custom.isSelected)

            editor.section.content.preview(PreviewMode.CURRENT)
            assertEquals(preset.hex, custom.text)
            assertContentEquals(acceptedPixels, pixels(sample))
            editor.render(editor.view.copy(draft = StudioDraftPolicy.discard(editor.view.draft)))
            editor.section.content.preview(PreviewMode.DRAFT)
            assertContentEquals(acceptedPixels, pixels(sample))
            assertSame(sample, editor.sample)
            assertEquals(acceptedHex, custom.text)
            assertTrue(custom.isSelected)
            assertEquals(1, editor.edits.size)
            val discarded = editor.view.draft
            assertTrue(discarded.tracking.touched.isEmpty())
        }
    }

    @Test
    fun `host profile selection updates only the draft sample and preserves raw hex when selected again`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val preset = AYU_ACCENT_PRESETS.first()
            val accepted = pixels(editor.sample)
            val stored = " ${preset.hex.lowercase()} "
            val selected = editor.setColor("mirageAccent", RawValue.Text(stored))
            val profileDraft = selected.copy(tracking = DraftTracking(selected.appearance))
            editor.render(editor.view.copy(draft = profileDraft))
            assertContentEquals(accepted, pixels(editor.sample))
            editor.section.content.preview(PreviewMode.DRAFT)
            assertFalse(accepted.contentEquals(pixels(editor.sample)))
            assertTrue(editor.swatch(preset.hex).isSelected)
            editor.swatch(preset.hex).doClick()
            assertEquals(RawValue.Text(stored), editor.raw("mirageAccent"))
            assertTrue(editor.edits.isEmpty())

            editor.swatch(AYU_ACCENT_PRESETS[1].hex).doClick()
            editor.swatch(preset.hex).doClick()
            assertEquals(RawValue.Text(stored), editor.raw("mirageAccent"))
            assertEquals(selected.appearance, editor.view.draft.appearance)
            assertFalse(StudioDraftPolicy.isDirty(editor.view.draft))
        }
    }

    @Test
    fun `manual palette stays disabled for read-only and system-controlled views`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture(systemAppearanceAvailable = false)
            val before = pixels(editor.sample)
            editor.render(editor.view.copy(isEditable = false))
            assertTrue(editor.swatches.none { it.isEnabled })
            editor.customTile.doClick()
            assertFalse(editor.button("Shuffle").isEnabled)
            assertFalse(editor.button("Reset to default").isEnabled)
            assertTrue(editor.pickerStarts.isEmpty())

            editor.render(editor.view.copy(isEditable = true, systemPolicy = SystemAccentPolicy.FORCE_ON))
            assertTrue(editor.swatches.none { it.isEnabled })
            val controls = descendants(editor.section.frame)
            val notice = controls.filterIsInstance<JLabel>().single { it.text == "Following system accent" }
            assertFalse(notice.isVisible)
            assertTrue(editor.button("Reset to default").isEnabled)
            editor.section.content.preview(PreviewMode.DRAFT)
            assertTrue(notice.isVisible)
            editor.swatches.first().doClick()
            assertTrue(editor.edits.isEmpty())
            assertContentEquals(before, pixels(editor.sample))

            editor.render(editor.view.copy(systemPolicy = SystemAccentPolicy.FORCE_OFF))
            assertFalse(notice.isVisible)
            assertTrue(editor.swatches.all { it.isEnabled })
        }
    }

    @Test
    fun `custom and shuffle edit the selected variant and discard a stale picker result`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            editor.render(editor.view.copy(variant = AyuVariant.DARK))
            val originalMirage = editor.raw("mirageAccent")

            editor.customTile.doClick()
            assertEquals(listOf(AyuVariant.DARK.defaultAccent), editor.pickerStarts.map { it.value })
            assertTrue(editor.edits.isEmpty())

            editor.custom = { AccentHex.require("#123ABC") }
            editor.customTile.doClick()
            assertEquals(RawValue.Text("#123ABC"), editor.raw("darkAccent"))
            assertEquals(originalMirage, editor.raw("mirageAccent"))
            assertEquals(1, editor.edits.size)

            editor.custom = {
                editor.render(editor.view.copy(variant = AyuVariant.LIGHT))
                AccentHex.require("#ABC123")
            }
            editor.customTile.doClick()
            assertEquals(1, editor.edits.size)
            assertFalse(editor.showsHistory())
            editor.button("Shuffle").doClick()
            assertEquals(RawValue.Text("#596874"), editor.raw("lightAccent"))
            assertEquals(RawValue.Text("#123ABC"), editor.raw("darkAccent"))
            assertEquals(listOf(AyuVariant.LIGHT), editor.shuffled)
        }
    }

    @Test
    fun `an unknown preset keeps its raw value and exposes the fallback without selecting a swatch`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val fallback = pixels(editor.sample)
            editor.render(editor.view.copy(draft = editor.setColor("mirageAccent", RawValue.Text("unrecognized"))))
            editor.section.content.preview(PreviewMode.DRAFT)
            assertContentEquals(fallback, pixels(editor.sample))
            assertEquals(RawValue.Text("unrecognized"), editor.raw("mirageAccent"))
            assertTrue(editor.edits.isEmpty())
            assertEquals(StudioSettingsSection.ACCENT, editor.section.content.section)
            val content = editor.section.content.component
            val fallbackLabel = "Default · ${AyuVariant.MIRAGE.defaultAccent}"
            assertTrue(descendants(content).filterIsInstance<JLabel>().any { it.text == fallbackLabel })
            assertEquals(AyuVariant.MIRAGE.defaultAccent, editor.customTile.text)
            assertTrue(editor.swatches.none { it.isSelected })
            assertFalse(editor.customTile.isSelected)
        }
    }

    @Test
    fun `swatches reflow without visible names and keep accessible colors and the draft`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val content = editor.section.content.component
            val swatches = editor.swatches
            val sample = editor.sample
            assertTrue(swatches.all { it.text.isNullOrEmpty() })
            assertEquals(AYU_ACCENT_PRESETS.map { it.hex }, swatches.map { it.toolTipText })
            assertEquals(
                AYU_ACCENT_PRESETS.map { (hex, name) -> "$name ($hex)" },
                swatches.map { it.accessibleContext.accessibleName },
            )
            val first = swatches.first()
            first.doClick()
            val draft = editor.view.draft

            fun bounds(c: Component) = SwingUtilities.convertRectangle(c.parent, c.bounds, content)
            for (width in listOf(896, 651, 588, 491, 374, 896)) {
                repeat(3) {
                    content.setSize(width, content.preferredSize.height)
                    layout(content)
                }
                val columns =
                    when (width) {
                        896 -> 12
                        374 -> 4
                        else -> 6
                    }
                val rows = swatches.groupBy { it.y }.values
                assertEquals(12 / columns, rows.size, "Grid at $width")
                for (row in rows) {
                    assertEquals(columns, row.size)
                    assertEquals(bounds(sample).x, bounds(row.first()).x)
                    assertEquals(bounds(sample).maxX, bounds(row.last()).maxX)
                }
                for (button in swatches) {
                    assertTrue(button.isFocusable)
                    assertTrue(button.width >= JBUI.scale(64))
                    assertEquals(JBUI.scale(42), button.height)
                }
                assertTrue(bounds(sample).y > bounds(swatches.last()).maxY)
                assertSame(sample, editor.sample)
                assertSame(first, editor.swatches.first())
                assertSame(draft, editor.view.draft)
                assertTrue(first.isSelected)
                assertEquals(1, editor.edits.size)
            }
        }
    }

    @Test
    fun `arrows move the active preset by the visible grid stride and never edit disabled colors`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val panel = editor.section.content.component
            val presets = editor.swatches

            fun move(
                at: Int,
                key: Int,
            ) {
                val button = presets[at]
                val binding = button.inputMap[KeyStroke.getKeyStroke(key, 0)]
                val action = checkNotNull(button.actionMap[binding]) { "Missing palette binding for key $key" }
                action.actionPerformed(ActionEvent(button, ActionEvent.ACTION_PERFORMED, "key"))
            }
            repeat(3) { pixels(panel, 374) }
            presets.first().doClick()
            move(0, KeyEvent.VK_DOWN)
            assertEquals(RawValue.Text(AYU_ACCENT_PRESETS[4].hex), editor.raw("mirageAccent"))
            move(4, KeyEvent.VK_RIGHT)
            assertTrue(presets[5].isSelected)
            repeat(3) { pixels(panel, 600) }
            move(5, KeyEvent.VK_UP)
            assertTrue(presets[11].isSelected)
            move(11, KeyEvent.VK_LEFT)
            assertEquals(RawValue.Text(AYU_ACCENT_PRESETS[10].hex), editor.raw("mirageAccent"))
            editor.render(editor.view.copy(isEditable = false))
            move(10, KeyEvent.VK_LEFT)
            assertTrue(presets[10].isSelected)
            assertEquals(5, editor.edits.size)
        }
    }

    @Test
    fun `a selected preset marks the chip without tinting its color or changing its size`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val preset = AYU_ACCENT_PRESETS.first { !editor.swatch(it.hex).isSelected }
            val swatch = editor.swatch(preset.hex)
            val initialSize = swatch.preferredSize
            val width = initialSize.width
            val centerY = initialSize.height / 2
            val fill = AccentHex.require(preset.hex).toColor().rgb
            val idlePixels = pixels(swatch, width)
            assertEquals(fill, idlePixels[centerY * width + width / 4])

            swatch.doClick()

            assertTrue(swatch.isSelected)
            val selectedPixels = pixels(swatch, width)
            assertEquals(fill, selectedPixels[centerY * width + width / 4])
            assertEquals(width, swatch.preferredSize.width)
            assertEquals(initialSize.height, swatch.preferredSize.height)
            val ring = centerY * width + 1
            assertEquals(0, idlePixels[ring])
            assertEquals(swatch.foreground.rgb, selectedPixels[ring])
            val center = centerY * width + width / 2
            assertTrue((center - 4..center + 4).any { selectedPixels[it] != idlePixels[it] })
        }
    }

    @Test
    fun `the chip stays distinct on a matching surface and the hex label remains legible`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val tile = editor.customTile
            val color = tile.background
            editor.custom = { AccentHex.require("#${ColorUtil.toHex(color)}") }
            tile.doClick()
            val icon = tile.icon
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val canvas = image.createGraphics()
            try {
                icon.paintIcon(tile, canvas, 0, 0)
            } finally {
                canvas.dispose()
            }
            val center = image.height / 2
            assertEquals(color.rgb, image.getRGB(center, center))
            assertTrue(WcagForeground.contrastRatio(color, Color(image.getRGB(0, center))) >= 3.0)
            assertTrue(WcagForeground.contrastRatio(color, tile.foreground) >= 4.5)
            val idle = pixels(tile, tile.preferredSize.width)
            tile.model.isRollover = true
            assertFalse(idle.contentEquals(pixels(tile, tile.preferredSize.width)))
        }
    }

    @Test
    fun `an armed press is visible before a swatch changes the draft`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val swatch = editor.swatches.first { !it.isSelected }
            val width = 70
            swatch.model.isRollover = true
            val hover = pixels(swatch, width)

            swatch.model.isArmed = true
            swatch.model.isPressed = true
            val pressed = pixels(swatch, width)

            assertFalse(hover.contentEquals(pressed))
            assertFalse(swatch.isSelected)
            assertTrue(editor.edits.isEmpty())
        }
    }

    @Test
    fun `both palettes distinguish focus from pressing Space before selection`() {
        SwingUtilities.invokeAndWait {
            val compact = StudioAccentPalette({}, {}).apply { render(null, editable = true) }
            val preset = descendants(compact).filterIsInstance<JToggleButton>().first()
            val description = AYU_ACCENT_PRESETS.first().let { (hex, name) -> "$name ($hex)" }
            assertEquals(JBUI.scale(34), preset.preferredSize.width)
            assertEquals(JBUI.scale(25), preset.preferredSize.height)
            assertEquals(description, preset.toolTipText)
            assertEquals(description, preset.accessibleContext.accessibleName)
            val previous = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            try {
                for (button in listOf(preset, AccentFixture().swatches.first { !it.isSelected })) {
                    val idle = pixels(button, 70)
                    val focus =
                        object : DefaultKeyboardFocusManager() {
                            override fun getFocusOwner(): Component = button
                        }
                    KeyboardFocusManager.setCurrentKeyboardFocusManager(focus)
                    val focused = pixels(button, 70)
                    assertFalse(idle.contentEquals(focused))
                    button.model.isArmed = true
                    button.model.isPressed = true
                    assertFalse(focused.contentEquals(pixels(button, 70)))
                    assertFalse(button.isSelected)
                }
            } finally {
                KeyboardFocusManager.setCurrentKeyboardFocusManager(previous)
            }
        }
    }

    @Test
    fun `the swatch and custom color chip scale once with the native IDE scale`() {
        SwingUtilities.invokeAndWait {
            val originalScale = JBUIScale.scale(1f)
            try {
                JBUIScale.setUserScaleFactorForTest(1f)
                val standard = AccentFixture()
                val standardSwatch = standard.swatches.first()
                assertEquals(42, standardSwatch.preferredSize.height)
                standardSwatch.doClick()
                val standardChipWidth = standard.customTile.icon.iconWidth
                JBUIScale.setUserScaleFactorForTest(2f)
                val editor = AccentFixture()
                val swatch = editor.swatches.first()
                assertEquals(84, swatch.preferredSize.height)
                swatch.doClick()
                val customIcon = editor.customTile.icon
                assertEquals(standardChipWidth * 2, customIcon.iconWidth)
            } finally {
                JBUIScale.setUserScaleFactorForTest(originalScale)
            }
        }
    }

    private class AccentFixture(
        systemAppearanceAvailable: Boolean = SystemInfo.isMac,
    ) {
        private val document = catalogTestDocument()
        private val startingDraft = catalogTestWork(document).drafts.single()
        var view =
            StudioAccentView(
                variant = AyuVariant.MIRAGE,
                draft = startingDraft,
                accepted = document.currents.global.appearance,
                systemPolicy = SystemAccentPolicy.BY_PROFILE,
                isEditable = true,
            )
            private set
        val edits = mutableListOf<DraftRecord>()
        val pickerStarts = mutableListOf<AccentHex>()
        val shuffled = mutableListOf<AyuVariant>()
        var custom: () -> AccentHex? = { null }
        var generated = AccentHex.require("#596874")
        val section =
            StudioAccentSection(
                onDraftChanged = {
                    edits += it
                    render(view.copy(draft = it))
                },
                chooseCustom = {
                    pickerStarts += it
                    custom()
                },
                systemAppearanceAvailable = systemAppearanceAvailable,
                shuffleColor = {
                    shuffled += it
                    generated
                },
            ).also { it.render(view) }

        val sample: JComponent
            get() =
                descendants(section.content.component)
                    .filterIsInstance<JComponent>()
                    .single { it.accessibleContext?.accessibleName == "Global accent sample" }

        val swatches: List<JToggleButton>
            get() {
                val palette = descendants(section.content.component).filterIsInstance<StudioAccentPalette>().single()
                return descendants(palette).filterIsInstance<JToggleButton>()
            }

        fun render(next: StudioAccentView) {
            view = next
            section.render(next)
        }

        fun swatch(hex: String): JToggleButton =
            swatches.single { it.accessibleContext.accessibleName.endsWith("($hex)") }

        val customTile: JButton
            get() =
                descendants(section.content.component).filterIsInstance<JButton>().single {
                    it.accessibleContext.accessibleName == "Choose custom accent color"
                }

        fun button(text: String): JButton =
            descendants(section.content.component).filterIsInstance<JButton>().single { it.text == text }

        private val historyHeading: JToggleButton
            get() =
                descendants(section.content.component).filterIsInstance<JToggleButton>().single {
                    it.text == "Recent colors"
                }

        fun showsHistory(): Boolean = shows(historyHeading)

        fun shows(component: Component): Boolean = generateSequence(component) { it.parent }.all { it.isVisible }

        fun toggleHistory() {
            assertTrue(historyHeading.isFocusable)
            historyHeading.doClick()
        }

        fun raw(name: String): RawValue = field(name).value

        fun setColor(
            name: String,
            color: RawValue,
        ): DraftRecord = StudioDraftPolicy.edit(view.draft, FieldAddress(field(name).key), FieldValue.Present(color))

        private fun field(name: String): StudioField {
            val appearance = view.draft.appearance
            return appearance.accent.records.single { it.key.name == name }
        }
    }
}

private fun descendants(parent: Container): List<Component> =
    parent.components.flatMap { child -> listOf(child) + if (child is Container) descendants(child) else emptyList() }

private fun layout(parent: Container) {
    parent.doLayout()
    parent.components.filterIsInstance<Container>().forEach(::layout)
}

private class PreviewContrast(
    private val canvas: Graphics2D,
    private val image: BufferedImage,
    private val samples: MutableMap<String, Double>,
    val inks: MutableMap<String, Int> = mutableMapOf(),
) : Graphics2DDelegate(canvas) {
    override fun create(): Graphics = PreviewContrast(canvas.create() as Graphics2D, image, samples, inks)

    override fun drawString(
        text: String,
        x: Int,
        y: Int,
    ) {
        val fill = Color(image.getRGB(x, y - canvas.fontMetrics.ascent / 2))
        val contrast = WcagForeground.contrastRatio(canvas.color, fill)
        samples.merge(text, contrast, ::minOf)
        inks[text] = canvas.color.rgb
        super.drawString(text, x, y)
    }
}

private fun pixels(
    component: JComponent,
    width: Int = 360,
): IntArray {
    val height = component.preferredSize.height
    component.setSize(width, height)
    layout(component)
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        component.paint(graphics)
    } finally {
        graphics.dispose()
    }
    return image.getRGB(0, 0, width, height, null, 0, width)
}
