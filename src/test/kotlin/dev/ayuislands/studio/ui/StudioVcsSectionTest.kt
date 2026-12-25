package dev.ayuislands.studio.ui

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.ui.TitledSeparator
import com.intellij.ui.dsl.builder.IntelliJSpacingConfiguration
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.accessibility.ScreenReader
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.VcsColorPreviewComponent
import dev.ayuislands.settings.VcsSection
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.catalogTestWork
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioVcsEdit
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.StudioDraftPolicy
import dev.ayuislands.studio.session.StudioVcsEditing
import dev.ayuislands.studio.session.StudioVcsProjection
import dev.ayuislands.studio.session.disclosure
import dev.ayuislands.studio.session.vcsField
import dev.ayuislands.vcs.VcsColorCategory
import dev.ayuislands.vcs.VcsColorPalette
import dev.ayuislands.vcs.VcsColorPreset
import dev.ayuislands.vcs.VcsIntensity
import dev.ayuislands.vcs.VcsWriteMode
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.AbstractButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JSlider
import javax.swing.JToggleButton
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.plaf.basic.BasicHTML
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioVcsSectionTest {
    @Before
    fun forbidAmbientEffects() {
        mockkStatic(ActionManager::class)
        every { ActionManager.getInstance() } returns mockk(relaxed = true)
        mockkObject(AyuIslandsSettings.Companion, LicenseChecker)
        every { AyuIslandsSettings.getInstance() } throws AssertionError("VCS controls must use explicit facts")
        every { LicenseChecker.isLicensedOrGrace() } throws AssertionError("Entitlement belongs to the host")
        every { LicenseChecker.requestLicense(any()) } throws AssertionError("Unlock belongs to the host")
    }

    @After
    fun cleanup() {
        SwingUtilities.invokeAndWait {}
        unmockkObject(AyuIslandsSettings.Companion, LicenseChecker)
        unmockkStatic(ActionManager::class)
    }

    @Test
    fun `Current and Draft compare the native VCS colors without editing or remounting controls`() {
        SwingUtilities.invokeAndWait {
            val initial = draft()
            val working = setDiffIntensity(initial, 91)
            val section = section()
            val root = section.content.component
            section.render(view(initial, working))
            val sample = descendants(root).filterIsInstance<VcsColorPreviewComponent>().single()
            val sliders = descendants(root).filterIsInstance<JSlider>()
            assertEquals(18, sample.intensityForTest(VcsColorCategory.DIFF_VIEWER))
            val acceptedColor = diffColor(sample)
            section.content.preview(PreviewMode.DRAFT)
            assertEquals(91, sample.intensityForTest(VcsColorCategory.DIFF_VIEWER))
            assertNotEquals(acceptedColor, diffColor(sample))
            section.content.preview(PreviewMode.CURRENT)
            assertEquals(acceptedColor, diffColor(sample))
            assertEquals(sliders, descendants(root).filterIsInstance<JSlider>())
            assertSame(sample, descendants(root).filterIsInstance<VcsColorPreviewComponent>().single())
            assertTrue(master(root).isSelected)
        }
    }

    @Test
    fun `each group keeps its disclosure state when VCS is disabled and re-enabled`() {
        SwingUtilities.invokeAndWait {
            val opened = mutableListOf<Pair<VcsSection, Boolean>>()
            var working = draft()
            val section =
                section(
                    stage = { working = it(working) },
                    disclose = { group, expanded ->
                        opened += group to expanded
                        StudioDisclosureSave.Saved(expanded)
                    },
                )
            val root = section.content.component
            section.render(view(working))
            val groups = descendants(root).filterIsInstance<TitledSeparator>()
            assertEquals(VcsSection.entries.map { it.title }, groups.map { it.text })
            assertEquals(5, visibleSliders(root).size)
            val merge = groups.single { it.text == VcsSection.MERGE.title }
            merge.dispatchEvent(
                MouseEvent(merge, MouseEvent.MOUSE_RELEASED, 0, 0, 1, 1, 1, false, MouseEvent.BUTTON1),
            )
            assertEquals(4, visibleSliders(root).size)
            assertEquals(listOf(VcsSection.MERGE to false), opened)
            val before = working
            master(root).doClick()
            section.render(view(before, working))
            assertTrue(visibleSliders(root).isEmpty())
            section.content.preview(PreviewMode.DRAFT)
            val sample = descendants(root).filterIsInstance<VcsColorPreviewComponent>().single()
            assertEquals(VcsColorPalette.stock("DIFF_INSERTED", AyuVariant.MIRAGE), diffColor(sample))
            master(root).doClick()
            section.render(view(before, working))
            assertEquals(before.appearance, working.appearance)
            assertEquals(18, sample.intensityForTest(VcsColorCategory.DIFF_VIEWER))
            assertEquals(4, visibleSliders(root).size)
            assertEquals(groups, descendants(root).filterIsInstance<TitledSeparator>())
            assertEquals(listOf(VcsSection.MERGE to false), opened)
        }
    }

    @Test
    fun `a failed disclosure write restores the confirmed group`() {
        SwingUtilities.invokeAndWait {
            val writes = mutableListOf<Pair<VcsSection, Boolean>>()
            val section =
                section(
                    disclose = { group, expanded ->
                        writes += group to expanded
                        StudioDisclosureSave.Failed(confirmedExpansion = true)
                    },
                )
            val root = section.content.component
            section.render(view(draft()))
            val merge =
                descendants(root).filterIsInstance<TitledSeparator>().single { it.text == VcsSection.MERGE.title }
            merge.dispatchEvent(MouseEvent(merge, MouseEvent.MOUSE_RELEASED, 0, 0, 1, 1, 1, false, MouseEvent.BUTTON1))
            assertEquals(5, visibleSliders(root).size)
            assertEquals(listOf(VcsSection.MERGE to false), writes)
            val notices = descendants(root).filterIsInstance<JLabel>().map { it.text }
            assertTrue("Couldn't save Merge and Conflict expansion" in notices)
        }
    }

    @Test
    fun `successive slider edits update the working draft and preserve an unavailable preset`() {
        SwingUtilities.invokeAndWait {
            val rawName = "<html>Future VCS preset</html>"
            val initial =
                StudioDraftPolicy.edit(
                    draft(),
                    FieldAddress(vcsField("vcsBlamePreset")),
                    FieldValue.Present(RawValue.Text(rawName)),
                )
            var working = initial
            val section = section(stage = { working = it(working) })
            val root = section.content.component
            section.render(view(initial))
            val sliders = visibleSliders(root)
            assertEquals(4, sliders.size)
            sliders[0].value = 84
            sliders[3].value = 75
            with(StudioVcsProjection.settings(working.appearance)) {
                assertEquals(84, intensities.getValue(VcsColorCategory.DIFF_VIEWER))
                assertEquals(75, intensities.getValue(VcsColorCategory.CONFLICT_MARKERS))
                assertEquals(rawName, presets.getValue(VcsSection.BLAME))
            }
            assertEquals(initial.appearance.accent, working.appearance.accent)
            val presetHelp = descendants(root).filterIsInstance<JLabel>().single { rawName in it.toolTipText.orEmpty() }
            assertFalse(BasicHTML.isHTMLString(presetHelp.toolTipText), "The complete raw name must stay literal")
            resize(root, 358)
            assertTrue(compactChoices(root, VcsSection.BLAME).none { it.isSelected })
            resize(root, 635)
            section.render(view(initial, working))
            resize(root, 358)
            assertTrue(compactChoices(root, VcsSection.BLAME).none { it.isSelected })
            assertEquals("Saved preset: $rawName", presetHelp.toolTipText)
        }
    }

    @Test
    fun `the intensity readout matches the slider while preserving the saved value`() {
        SwingUtilities.invokeAndWait {
            val raw = -19
            val initial =
                StudioDraftPolicy.edit(
                    draft(),
                    FieldAddress(vcsField("vcsDiffIntensity")),
                    FieldValue.Present(RawValue.Integer(raw)),
                )
            val section = section()
            val root = section.content.component
            section.render(view(initial))
            val slider = visibleSliders(root).first()
            assertEquals(0, slider.value)
            val readout = descendants(root).filterIsInstance<JLabel>().single { it.text == slider.value.toString() }
            assertEquals("Saved intensity: $raw", readout.toolTipText)
            val stored = StudioVcsProjection.settings(initial.appearance)
            assertEquals(raw, stored.intensities.getValue(VcsColorCategory.DIFF_VIEWER))
        }
    }

    @Test
    fun `locked controls expose the existing groups and delegate Unlock to the host`() {
        SwingUtilities.invokeAndWait {
            val disabled = StudioVcsEditing.edit(draft(), StudioVcsEdit.Enable(false))
            var unlockRequests = 0
            val section = section(unlock = { unlockRequests++ })
            val root = section.content.component
            section.render(view(disabled).copy(isLicensed = false))
            assertFalse(master(root).isEnabled)
            val sliders = visibleSliders(root)
            assertEquals(5, sliders.size)
            assertTrue(sliders.none { it.isEnabled })
            sliders.first().value = 92
            val button = descendants(root).filterIsInstance<AbstractButton>().single { it.text == "Unlock" }
            button.doClick()
            assertEquals(1, unlockRequests)
            section.render(view(draft()).copy(isEditable = false))
            assertFalse(master(root).isEnabled)
            assertTrue(sliders.none { it.isEnabled })
            assertFalse(visibleWithin(button, root))
        }
    }

    @Test
    fun `screen reader preset edits remain independent and locked choices cannot change the draft`() {
        mockkStatic(ScreenReader::class)
        try {
            every { ScreenReader.isActive() } returns true
            SwingUtilities.invokeAndWait {
                val initial = draft()
                var working = initial
                val section = section(stage = { working = it(working) })
                val root = section.content.component
                section.render(view(initial))
                resize(root, 358)
                val presets = descendants(root).filterIsInstance<JComboBox<*>>().filter { visibleWithin(it, root) }
                assertEquals(3, presets.size)
                assertTrue(presets.all { it.selectedItem == VcsColorPreset.CUSTOM })
                presets[1].selectedItem = VcsColorPreset.NEON
                for (width in listOf(635, 358)) {
                    resize(root, width)
                    assertTrue(presets.all { visibleWithin(it, root) })
                    assertEquals(VcsColorPreset.NEON, presets[1].selectedItem)
                }
                val requested = StudioVcsProjection.settings(working.appearance)
                assertEquals("NEON", requested.presets.getValue(VcsSection.MERGE))
                assertEquals("CUSTOM", requested.presets.getValue(VcsSection.DIFF))
                assertEquals("CUSTOM", requested.presets.getValue(VcsSection.BLAME))
                section.render(view(initial, working).copy(isLicensed = false))
                assertTrue(presets.none { it.isEnabled })
                presets[1].selectedItem = VcsColorPreset.WHISPER
                assertEquals(requested, StudioVcsProjection.settings(working.appearance))
            }
        } finally {
            unmockkStatic(ScreenReader::class)
        }
    }

    @Test
    fun `all three groups keep full preset names when Settings narrows and grows again`() {
        SwingUtilities.invokeAndWait {
            val section = section()
            val root = section.content.component
            section.render(view(draft()))
            val names = VcsColorPreset.entries.map { it.displayName }
            resize(root, 635)
            val native = presetButtons(root, names)
            // Content widths inside the 679, 519 and 402 px Settings panels.
            for (width in listOf(635, 475, 358, 475, 635)) {
                resize(root, width)
                val choices = presetButtons(root, names)
                assertEquals(VcsSection.entries.flatMap { names }, choices.map { it.accessibleContext.accessibleName })
                if (width > 358) assertEquals(native, choices)
                for (group in choices.chunked(names.size)) {
                    val rows = group.groupingBy { SwingUtilities.convertPoint(it, 0, 0, root).y }.eachCount()
                    assertEquals(if (width == 358) listOf(3, 2) else listOf(5), rows.values.toList())
                }
                for (choice in choices) assertPresetFits(choice, width)
                assertEquals(5, visibleSliders(root).size)
            }
        }
    }

    @Test
    fun `a native arrow visibly selects a compact preset and stages that choice once`() {
        SwingUtilities.invokeAndWait {
            val initial = draft()
            val edits = mutableListOf<DraftRecord>()
            val section = section(stage = { edits.add(it(initial)) })
            val root = section.content.component
            section.render(view(initial))
            resize(root, 358)
            val choices = compactChoices(root, VcsSection.DIFF)
            val custom = choices.single { it.isSelected }
            val cyberpunk = choices.single { it.text == "Cyberpunk" }
            val before = pixels(cyberpunk)
            val key = KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0)
            val binding = custom.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)[key]
            val action = assertNotNull(custom.actionMap[binding])
            val event = KeyEvent(custom, KeyEvent.KEY_PRESSED, 0, 0, KeyEvent.VK_LEFT, KeyEvent.CHAR_UNDEFINED)
            assertTrue(SwingUtilities.notifyAction(action, key, event, custom, 0))
            assertTrue(cyberpunk.isSelected)
            val saved = StudioVcsProjection.settings(edits.single().appearance)
            assertEquals("CYBERPUNK", saved.presets.getValue(VcsSection.DIFF))
            assertFalse(before.contentEquals(pixels(cyberpunk)))
        }
    }

    private fun pixels(button: JToggleButton): IntArray {
        val image = BufferedImage(button.width, button.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            button.printAll(graphics)
        } finally {
            graphics.dispose()
        }
        return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
    }

    @Test
    fun `a compact preset edits only its group and survives resizing without extra writes`() {
        SwingUtilities.invokeAndWait {
            val initial = draft()
            var working = initial
            var writes = 0
            val section =
                section(stage = { edit ->
                    writes++
                    working = edit(working)
                })
            val root = section.content.component
            section.render(view(initial))
            resize(root, 358)
            val merge = compactChoices(root, VcsSection.MERGE)
            assertEquals("Custom", merge.single { it.isSelected }.text)
            merge.single { it.text == "Cyberpunk" }.doClick()
            val edit = StudioVcsEdit.Preset(VcsSection.MERGE, VcsColorPreset.CYBERPUNK)
            val expected = StudioVcsEditing.edit(initial, edit)
            assertEquals(expected.appearance, working.appearance)
            resize(root, 635)
            section.render(view(initial, working))
            resize(root, 358)
            assertEquals(merge, compactChoices(root, VcsSection.MERGE))
            assertEquals("Cyberpunk", merge.single { it.isSelected }.text)
            val current = view(initial, working)
            for (locked in listOf(current.copy(isLicensed = false), current.copy(isEditable = false))) {
                section.render(locked)
                assertTrue(merge.none { it.isEnabled })
                merge.first().doClick()
            }
            assertEquals(1, writes)
        }
    }

    private fun resize(
        root: Container,
        width: Int,
    ) {
        root.setSize(JBUI.scale(width), JBUI.scale(875))
        repeat(4) { layout(root) }
    }

    private fun compactChoices(
        root: Container,
        group: VcsSection,
    ): List<JToggleButton> =
        descendants(root)
            .filterIsInstance<JToggleButton>()
            .filter { visibleWithin(it, root) && it.accessibleContext.accessibleDescription == group.title }
            .also { assertEquals(VcsColorPreset.entries.size, it.size, group.title) }

    private fun presetButtons(
        root: Container,
        names: List<String>,
    ): List<JComponent> =
        descendants(root).filterIsInstance<JComponent>().filter {
            visibleWithin(it, root) && it.accessibleContext?.accessibleName in names
        }

    private fun assertPresetFits(
        choice: JComponent,
        width: Int,
    ) {
        // Only the extra horizontal spacing of a native segment can shrink without clipping its text.
        val gap = IntelliJSpacingConfiguration().segmentedButtonHorizontalGap
        val padding = if (choice is JToggleButton) 0 else JBUI.scale(gap)
        val required = choice.preferredSize.width - 2 * padding
        val visible = choice.visibleRect
        val name = choice.accessibleContext.accessibleName
        assertTrue(visible.width >= required, "$name at $width needs $required px but has ${visible.width}")
        assertTrue(visible.height >= choice.preferredSize.height, "$name at $width")
    }

    @Test
    fun `slider labels and fields fit the narrow tab in one consistent column`() {
        SwingUtilities.invokeAndWait {
            val section = section()
            val root = section.content.component
            section.render(view(draft()))
            val titles =
                VcsSection.entries
                    .flatMap { it.sliders }
                    .map { it.second }
                    .toSet()
            val fields = descendants(root).filterIsInstance<JLabel>().filter { it.text in titles }
            assertEquals(5, fields.size)
            for (width in listOf(480, 720, 1080)) {
                root.setSize(width, root.preferredSize.height)
                layout(root)
                val sliders = visibleSliders(root)
                val positions = sliders.map { SwingUtilities.convertPoint(it.parent, it.location, root).x }
                assertEquals(1, positions.distinct().size)
                for (field in fields) {
                    val left = SwingUtilities.convertPoint(field.parent, field.location, root).x
                    assertTrue(field.width >= field.getFontMetrics(field.font).stringWidth(field.text), field.text)
                    assertTrue(left >= 0 && left + field.width <= width, field.text)
                }
            }
        }
    }

    private fun draft(): DraftRecord {
        val initial = catalogTestWork(catalogTestDocument()).drafts.single()
        val enabled = StudioVcsEditing.edit(initial, StudioVcsEdit.Enable(true))
        val custom =
            VcsSection.entries.fold(enabled) { pending, group ->
                StudioVcsEditing.edit(pending, StudioVcsEdit.Preset(group, VcsColorPreset.CUSTOM))
            }
        return setDiffIntensity(custom, 18)
    }

    private fun setDiffIntensity(
        draft: DraftRecord,
        value: Int,
    ): DraftRecord =
        StudioVcsEditing.edit(
            draft,
            StudioVcsEdit.Intensity(VcsColorCategory.DIFF_VIEWER, VcsIntensity.of(value)),
        )

    private fun view(
        current: DraftRecord,
        draft: DraftRecord = current,
    ): StudioVcsView =
        StudioVcsView(
            AyuVariant.MIRAGE,
            current.appearance,
            draft.appearance,
            isEditable = true,
            isLicensed = true,
        )

    private fun section(
        stage: ((DraftRecord) -> DraftRecord) -> Unit = { error("Unexpected draft edit") },
        disclose: (VcsSection, Boolean) -> StudioDisclosureSave = { _, _ -> error("Unexpected disclosure edit") },
        unlock: () -> Unit = { error("Unexpected unlock request") },
    ): StudioVcsSection {
        val bindings =
            VcsSection.entries.associateWith { section ->
                StudioDisclosureBinding(section.disclosure, initial = true) { _, expanded, completed ->
                    completed(disclose(section, expanded))
                }
            }
        return StudioVcsSection(bindings, stage, unlock)
    }

    private fun master(root: Container): JCheckBox = descendants(root).filterIsInstance<JCheckBox>().single()

    private fun diffColor(sample: VcsColorPreviewComponent): Color =
        sample.colorForTest(VcsColorCategory.DIFF_VIEWER, "DIFF_INSERTED", VcsWriteMode.COLOR_KEY)

    private fun visibleSliders(root: Container): List<JSlider> =
        descendants(root).filterIsInstance<JSlider>().filter { visibleWithin(it, root) }

    private fun visibleWithin(
        component: Component,
        root: Component,
    ): Boolean = component.isVisible && (component === root || visibleWithin(checkNotNull(component.parent), root))

    private fun layout(root: Container) {
        root.doLayout()
        root.components.filterIsInstance<Container>().forEach(::layout)
    }

    private fun descendants(root: Container): List<Component> =
        buildList {
            for (child in root.components) {
                add(child)
                if (child is Container) addAll(descendants(child))
            }
        }
}
