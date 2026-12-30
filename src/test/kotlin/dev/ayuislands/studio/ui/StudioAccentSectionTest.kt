package dev.ayuislands.studio.ui

import com.intellij.openapi.util.SystemInfo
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
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioDraftPolicy
import org.junit.Test
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Point
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioAccentSectionTest {
    @Test
    fun `the custom tile has a separate clickable label beside the shuffle link`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val panel = editor.section.content.component
            pixels(panel, 720)
            val label = descendants(panel).filterIsInstance<JLabel>().single { it.text == "Custom" }
            val tile = label.labelFor as JButton
            assertTrue(tile.isFocusable && tile.text.isNullOrEmpty())
            assertEquals("Choose custom accent color", tile.accessibleContext.accessibleName)
            assertEquals(39, tile.width)
            assertEquals(29, tile.height)
            assertEquals(8, label.x - tile.x - tile.width)
            val shuffle = editor.button("Shuffle")
            assertTrue(shuffle is ActionLink)
            assertEquals(16, shuffle.x - label.x - label.width)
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
    fun `the source keeps the hex visible for long project names and never invents a project or system color`() {
        SwingUtilities.invokeAndWait {
            var opened = 0
            val source = StudioAccentSource { opened++ }
            val link = descendants(source).filterIsInstance<ActionLink>().single()
            val manual = StudioGlobalAccent(AccentHex.require("#11ddaa"), followsSystem = false)
            source.render(null, null, manual)
            assertEquals("Global palette · #11DDAA", link.accessibleContext.accessibleDescription)
            source.render(null, null, manual.copy(followsSystem = true))
            assertEquals("Follow system accent", link.accessibleContext.accessibleDescription)
            val name = "<html>" + "long-project-".repeat(10)
            source.render(name, null, manual.copy(followsSystem = true))
            pixels(source, 227)
            source.render(name, ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, "#ccbbaa"), manual)
            pixels(source, 227)
            val labels = descendants(source).filterIsInstance<JLabel>()
            val code = labels.single { it.text == " uses #CCBBAA" }
            assertEquals(code.preferredSize.width, code.width)
            assertTrue(code.x + code.width <= code.parent.width)
            val project = labels.single { it.text.endsWith(name) }
            assertFalse(project.text.startsWith("<html>"))
            assertTrue(project.toolTipText.endsWith(name))
            assertTrue(link.accessibleContext.accessibleDescription.contains(name))
            assertEquals(0, opened)
            link.doClick()
            assertEquals(1, opened)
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
    fun `the rounded editor and the section edge follow the same preview without changing the draft`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val section = editor.section.content
            val sample = editor.sample
            val before = pixels(section.component, 720)
            val initial = pixels(sample)
            editor.swatches.first { !it.isSelected }.doClick()
            val draft = editor.view.draft
            section.preview(PreviewMode.DRAFT)
            val after = pixels(section.component, 720)
            val changed = pixels(sample)
            assertEquals(JBUI.scale(132), sample.height)
            assertTrue(changed.first() != changed[sample.width * 12 + 12])
            assertTrue(before[360] != after[360])
            assertTrue(initial.indices.any { it < sample.width * 32 && initial[it] != changed[it] })
            val statusStart = initial.size - sample.width * JBUI.scale(18)
            assertTrue(
                (statusStart..<initial.size).any { it % sample.width < sample.width / 3 && initial[it] != changed[it] },
                "The global HEX should change independently of the progress bar",
            )
            section.preview(PreviewMode.CURRENT)
            assertEquals(before[360], pixels(section.component, 720)[360])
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
            val frame = editor.section.content.component
            val acceptedEdge = pixels(frame, 720)[360]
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
            assertTrue(acceptedEdge != pixels(frame, 720)[360])
            assertFalse(acceptedPixels.contentEquals(pixels(sample)))
            assertTrue(editor.swatch(preset.hex).isSelected)
            assertFalse(custom.isSelected)

            editor.section.content.preview(PreviewMode.CURRENT)
            assertEquals(acceptedEdge, pixels(frame, 720)[360])
            assertContentEquals(acceptedPixels, pixels(sample))
            editor.render(editor.view.copy(draft = StudioDraftPolicy.discard(editor.view.draft)))
            editor.section.content.preview(PreviewMode.DRAFT)
            assertContentEquals(acceptedPixels, pixels(sample))
            assertSame(sample, editor.sample)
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
            assertTrue(editor.pickerStarts.isEmpty())

            editor.render(editor.view.copy(isEditable = true, systemPolicy = SystemAccentPolicy.FORCE_ON))
            assertTrue(editor.swatches.none { it.isEnabled })
            val controls = descendants(editor.section.frame)
            val notice = controls.filterIsInstance<JLabel>().single { it.text == "Following system accent" }
            assertFalse(notice.isVisible)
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
    fun `the sample falls back safely and every named swatch fits in two rows`() {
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
            for (width in listOf(340, 720)) {
                content.setSize(width, content.preferredSize.height)
                layout(content)
                val swatches = editor.swatches
                val rows = swatches.groupBy { it.y }
                assertEquals(listOf(6, 6), rows.values.map { it.size })
                assertTrue(swatches.all { it.width > 0 && it.x + it.width <= it.parent.width })
                assertTrue(swatches.all { it.isFocusable && it.accessibleContext.accessibleName.isNotBlank() })
                assertTrue(editor.sample.width in 1..width)
            }
        }
    }

    @Test
    fun `the Accent palette moves alongside the preview and below it without losing the draft`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val content = editor.section.content.component
            val preset = AYU_ACCENT_PRESETS.first()
            val swatch = editor.swatch(preset.hex)
            swatch.doClick()
            val draft = editor.view.draft
            val sample = editor.sample

            val wideWidth = 614
            for (width in listOf(wideWidth, 454, 337, wideWidth)) {
                content.setSize(width, content.preferredSize.height)
                layout(content)
                content.setSize(width, content.preferredSize.height)
                layout(content)
                val preview = SwingUtilities.convertRectangle(sample.parent, sample.bounds, content)
                val swatchOrigin = SwingUtilities.convertPoint(swatch, Point(), content)
                if (width == wideWidth) {
                    assertTrue(
                        swatchOrigin.x >= preview.x + preview.width,
                        "Palette must sit right of the preview at $width px",
                    )
                    assertTrue(
                        swatchOrigin.y < preview.y + preview.height,
                        "Palette and preview should share a row at $width px",
                    )
                } else {
                    assertTrue(
                        abs(swatchOrigin.x - preview.x) <= 2,
                        "Palette and preview should share a left edge at $width px",
                    )
                    assertTrue(
                        swatchOrigin.y >= preview.y + preview.height,
                        "Palette must fit below the preview at $width px",
                    )
                }
                assertSame(sample, editor.sample)
                assertSame(swatch, editor.swatch(preset.hex))
                assertSame(draft, editor.view.draft)
                assertTrue(swatch.isSelected)
                assertEquals(1, editor.edits.size)
            }
        }
    }

    @Test
    fun `the swatch fills its button and marks the selected preset without tinting its color`() {
        SwingUtilities.invokeAndWait {
            val editor = AccentFixture()
            val preset = AYU_ACCENT_PRESETS.first { !editor.swatch(it.hex).isSelected }
            val swatch = editor.swatch(preset.hex)
            val width = 70
            val height = swatch.preferredSize.height
            val fill = AccentHex.require(preset.hex).toColor().rgb
            val idlePixels = pixels(swatch, width)
            assertEquals(fill, idlePixels[height / 2 * width + width / 4])

            swatch.doClick()

            assertTrue(swatch.isSelected)
            val selectedPixels = pixels(swatch, width)
            assertEquals(fill, selectedPixels[height / 2 * width + width / 4])
            val center = height / 2 * width + width / 2
            assertTrue((center - 4..center + 4).any { selectedPixels[it] != idlePixels[it] })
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
    fun `the swatch and custom color chip scale once with the native IDE scale`() {
        SwingUtilities.invokeAndWait {
            val originalScale = JBUIScale.scale(1f)
            try {
                JBUIScale.setUserScaleFactorForTest(1f)
                val standard = AccentFixture()
                val standardSwatch = standard.swatches.first()
                val standardHeight = standardSwatch.preferredSize.height
                standardSwatch.doClick()
                val standardChipWidth = standard.customTile.icon.iconWidth
                JBUIScale.setUserScaleFactorForTest(2f)
                assertEquals(25, standardHeight)
                val editor = AccentFixture()
                val swatch = editor.swatches.first()
                assertEquals(standardHeight * 2, swatch.preferredSize.height)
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

private fun pixels(
    component: JComponent,
    width: Int = 360,
): IntArray {
    val height = component.preferredSize.height
    component.setSize(width, height)
    layout(component)
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val graphics = image.createGraphics()
    try {
        component.paint(graphics)
    } finally {
        graphics.dispose()
    }
    return image.getRGB(0, 0, width, height, null, 0, width)
}
