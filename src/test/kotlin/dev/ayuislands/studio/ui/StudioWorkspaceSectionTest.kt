package dev.ayuislands.studio.ui

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.ui.TitledSeparator
import dev.ayuislands.commitpanel.CommitPanelAutoFitManager
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.gitpanel.GitPanelAutoFitManager
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.CommitPathDisplayMode
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspacePanelEvent
import dev.ayuislands.settings.WorkspacePanelView
import dev.ayuislands.settings.WorkspacePaths
import dev.ayuislands.settings.WorkspaceSettings
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.settings.WorkspaceWidth
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.session.StudioWorkspaceEditing
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.awt.Component
import java.awt.Container
import java.awt.Font
import java.awt.RenderingHints
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.AbstractButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JSpinner
import javax.swing.SwingUtilities
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioWorkspaceSectionTest {
    private val ambientServices =
        arrayOf(
            AyuIslandsSettings.Companion,
            LicenseChecker,
            ProjectViewScrollbarManager.Companion,
            CommitPanelAutoFitManager.Companion,
            GitPanelAutoFitManager.Companion,
            EditorScrollbarManager.Companion,
        )

    @Before
    fun forbidAmbientEffects() {
        mockkStatic(ActionManager::class)
        every { ActionManager.getInstance() } returns mockk(relaxed = true)
        mockkObject(*ambientServices)
        every { AyuIslandsSettings.getInstance() } throws AssertionError("Workspace controls must use explicit facts")
        every { LicenseChecker.isLicensedOrGrace() } throws AssertionError("Entitlement must be supplied explicitly")
        every { LicenseChecker.requestLicense(any()) } throws AssertionError("Unlock belongs to the host")
        every { ProjectViewScrollbarManager.getInstance(any()) } throws
            AssertionError("Project effects belong to Apply")
        every { CommitPanelAutoFitManager.getInstance(any()) } throws AssertionError("Commit effects belong to Apply")
        every { GitPanelAutoFitManager.getInstance(any()) } throws AssertionError("Git effects belong to Apply")
        every { EditorScrollbarManager.getInstance(any()) } throws AssertionError("Editor effects belong to Apply")
    }

    @After
    fun cleanup() {
        SwingUtilities.invokeAndWait {}
        unmockkObject(*ambientServices)
        unmockkStatic(ActionManager::class)
    }

    @Test
    fun `render retains every existing control and familiar groups without ambient reads or events`() {
        SwingUtilities.invokeAndWait {
            val events = mutableListOf<WorkspacePanelEvent>()
            val controls = StudioWorkspaceControls(events::add)
            val initial = view()
            controls.render(initial)
            controls.render(initial.copy(settings = initial.settings.copy(hideEditorVertical = true)))
            controls.render(initial)

            val visible = descendants(controls).filter { visibleWithin(it, controls) }
            assertEquals(4, visible.filterIsInstance<JCheckBox>().size)
            assertEquals(4, visible.filterIsInstance<JComboBox<*>>().size)
            assertEquals(7, visible.filterIsInstance<JSpinner>().size)
            assertEquals(
                listOf("Editor", "Project View Display", "Tool Window Width", "Path Display"),
                descendants(controls).filterIsInstance<TitledSeparator>().map { it.text },
            )
            assertTrue(events.isEmpty())
        }
    }

    @Test
    fun `current draft selection changes only the structural sample and checkbox dispatch remains shared`() {
        SwingUtilities.invokeAndWait {
            val fields = catalogTestDocument().shared.workspace
            val working = StudioWorkspaceEditing.settings(fields)
            val current = working.copy(hideEditorVertical = !working.hideEditorVertical)
            val staged = mutableListOf<List<SharedIntent.Field>>()
            var unlocks = 0
            var latest = fields
            val section =
                StudioWorkspaceSection({ edit ->
                    val edits = edit(latest)
                    staged.add(edits)
                    val replacements = edits.associate { it.after.key to it.after }
                    latest = latest.copy(records = StudioList(latest.records.map { replacements[it.key] ?: it }))
                }) { unlocks++ }
            section.render(fields, WorkspacePanelView(working, working, isEditable = true, isLicensed = true), current)
            val component = section.content.component
            val spinners = descendants(component).filterIsInstance<JSpinner>()
            val originalModels = spinners.map { it.model }
            val acceptedPixels = pixels(component)

            section.content.preview(PreviewMode.DRAFT)
            assertFalse(acceptedPixels.contentEquals(pixels(component)))
            for (index in spinners.indices) assertSame(originalModels[index], spinners[index].model)
            section.content.preview(PreviewMode.CURRENT)
            assertTrue(acceptedPixels.contentEquals(pixels(component)))
            assertTrue(staged.isEmpty())
            assertEquals(0, unlocks)

            button(component, "Hide vertical scrollbar").doClick()
            val firstEdit =
                staged.single().single().run {
                    assertEquals("hideEditorVScrollbar", before.key.name)
                    assertEquals(fields.records.single { it.key == before.key }, before)
                    after
                }
            button(component, "Hide vertical scrollbar").doClick()
            assertEquals(working, StudioWorkspaceEditing.settings(latest))
            assertEquals(firstEdit, staged.last().single().before)
            section.render(fields, WorkspacePanelView(working, working, isEditable = true, isLicensed = false), current)
            button(component, "Unlock").doClick()
            assertEquals(1, unlocks)
            assertEquals(2, staged.size)
        }
    }

    @Test
    fun `locked controls preserve full preview while readonly controls cannot stage edits`() {
        SwingUtilities.invokeAndWait {
            val events = mutableListOf<WorkspacePanelEvent>()
            val controls = StudioWorkspaceControls(events::add)
            val initial = view()
            controls.render(initial.copy(isLicensed = false))
            val spinners = descendants(controls).filterIsInstance<JSpinner>()

            assertTrue(spinners.all { !it.isEnabled && visibleWithin(it, controls) })
            assertEquals(1199, spinner(controls, "Project View fixed width").value)
            assertEquals(-40, spinner(controls, "Commit Panel fixed width").value)
            assertTrue(descendants(controls).filterIsInstance<JCheckBox>().all { !it.isEnabled })
            spinners.first().value = 420
            button(controls, "Hide vertical scrollbar").doClick()
            assertTrue(events.isEmpty())
            button(controls, "Unlock").doClick()
            assertEquals(listOf<WorkspacePanelEvent>(WorkspacePanelEvent.Unlock), events.toList())

            events.clear()
            controls.render(initial.copy(isEditable = false))
            spinner(controls, "Project View fixed width").value = 477
            assertTrue(events.isEmpty())
            controls.render(initial)
            assertEquals(1199, spinner(controls, "Project View fixed width").value)
        }
    }

    @Test
    fun `mode gates preserve hidden values and path levels while enabling only relevant controls`() {
        SwingUtilities.invokeAndWait {
            val events = mutableListOf<WorkspacePanelEvent>()
            val controls = StudioWorkspaceControls(events::add)
            val initial = view()
            val defaults = initial.settings.copy(commit = initial.settings.commit.copy(mode = "DEFAULT"))
            controls.render(initial.copy(settings = defaults))

            assertFalse(spinner(controls, "Commit path minimum hidden levels").isEnabled)
            assertFalse(spinner(controls, "Commit path maximum hidden levels").isEnabled)
            val tooltip = initial.settings.copy(paths = initial.settings.paths.copy(mode = "TOOLTIP"))
            controls.render(initial.copy(settings = tooltip))
            assertFalse(spinner(controls, "Commit path minimum hidden levels").isEnabled)
            assertEquals(3, spinner(controls, "Commit path minimum hidden levels").value)
            controls.render(initial)
            assertTrue(spinner(controls, "Commit path minimum hidden levels").isEnabled)
            assertEquals(3, spinner(controls, "Commit path minimum hidden levels").value)

            spinner(controls, "Project View minimum width").value = 350
            spinner(controls, "Project View maximum width").value = 550
            spinner(controls, "Commit Panel fixed width").value = 0
            spinner(controls, "Commit path minimum hidden levels").value = 2
            spinner(controls, "Commit path maximum hidden levels").value = 6
            val combos = descendants(controls).filterIsInstance<JComboBox<*>>()
            combos.single { it.accessibleContext.accessibleName == "Commit path display" }.selectedItem =
                CommitPathDisplayMode.TOOLTIP
            assertEquals(
                listOf(
                    WorkspacePanelEvent.Minimum(WorkspaceSurface.PROJECT, 350),
                    WorkspacePanelEvent.Maximum(WorkspaceSurface.PROJECT, 550),
                    WorkspacePanelEvent.Fixed(WorkspaceSurface.COMMIT, 100),
                    WorkspacePanelEvent.PathMinimum(2),
                    WorkspacePanelEvent.PathMaximum(6),
                    WorkspacePanelEvent.PathMode(CommitPathDisplayMode.TOOLTIP),
                ),
                events,
            )
        }
    }

    @Test
    fun `workspace controls fit supported narrow and wide content without label clipping`() {
        SwingUtilities.invokeAndWait {
            val controls = StudioWorkspaceControls { error("Layout must not dispatch") }
            controls.render(view())
            for (width in listOf(480, 720, 1080)) {
                controls.setSize(width, controls.preferredSize.height)
                layout(controls)
                for (label in descendants(controls).filterIsInstance<JLabel>().filter { visibleWithin(it, controls) }) {
                    assertTrue(label.width >= label.minimumSize.width, "Clipped Workspace label: ${label.text}")
                    val position = SwingUtilities.convertPoint(label.parent, label.location, controls)
                    assertTrue(
                        position.x >= 0 && position.x + label.width <= width,
                        "Workspace label outside content: ${label.text}",
                    )
                }
            }
        }
    }

    @Test
    fun `sample preserves both path ends and restores complete names after resizing`() {
        SwingUtilities.invokeAndWait {
            val controls = StudioWorkspaceControls { error("Painting must not dispatch") }
            val initial = view()
            val defaults = initial.settings.commit.copy(mode = PanelWidthMode.DEFAULT.name)
            val settings = initial.settings.copy(commit = defaults)
            controls.render(initial.copy(settings = settings, preview = settings))
            val sample = workspaceSample(controls)
            controls.showPreview(settings.copy(hideProjectRootPath = true))
            assertSampleRows(sample, 358, "project", "project/…/Main.kt")
            controls.showPreview(settings)
            val wide = pixels(sample)
            assertSampleRows(sample, 358, "project ~/…/project", "project/…/Main.kt")
            assertSampleRows(sample, 635, "project ~/workspace/project", sample.assertFullCommitPath())
            assertTrue(wide.contentEquals(pixels(sample)))
        }
    }

    @Test
    fun `fitting the sample respects inline levels and tooltip mode`() {
        SwingUtilities.invokeAndWait {
            val controls = StudioWorkspaceControls { error("The sample must not stage edits") }
            val initial = view()
            controls.render(initial)
            val sample = workspaceSample(controls)
            assertSampleRows(sample, 635, "project ~/workspace/project", ".../kotlin/Main.kt")
            assertSampleRows(sample, 358, "project ~/…/project", "...")
            controls.showPreview(initial.settings.copy(paths = WorkspacePaths("INLINE", 1, 1)))
            assertSampleRows(sample, 358, "project ~/…/project", ".../kotlin/Main.kt")
            controls.showPreview(initial.settings.copy(paths = WorkspacePaths("TOOLTIP", 3, 5)))
            assertSampleRows(sample, 635, "project ~/workspace/project", "Main.kt · path on hover")
            assertEquals(3, spinner(controls, "Commit path minimum hidden levels").value)
        }
    }

    @Test
    fun `a narrow sample keeps the width range and offers full paths only in their own panes`() {
        SwingUtilities.invokeAndWait {
            val controls = StudioWorkspaceControls { error("Hover must not dispatch") }
            val initial = view()
            controls.render(initial)
            val sample = workspaceSample(controls)

            val tooltip = initial.settings.copy(paths = WorkspacePaths("TOOLTIP", 0, 0))
            controls.showPreview(tooltip)
            sample.setSize(300, sample.preferredSize.height)
            assertEquals("~/workspace/project", sample.hover(20, 30))
            sample.assertFullCommitPath()
            assertEquals(sample.toolTipText, sample.hover(220, 130))
            assertEquals(sample.toolTipText, sample.hover(20, 100))
            controls.showPreview(tooltip.copy(hideProjectRootPath = true))
            assertEquals(sample.toolTipText, sample.hover(20, 30))
            assertSampleRows(sample, 300, "project", "Main.kt · hover", "Auto · 300–500px")
        }
    }

    @Test
    fun `unavailable modes survive a narrow preview and show their original names after widening`() {
        SwingUtilities.invokeAndWait {
            val controls = StudioWorkspaceControls { error("A preview must not replace unavailable modes") }
            val initial = view()
            val settings =
                initial.settings.copy(
                    project = initial.settings.project.copy(mode = "MATCH_EDITOR_WIDTH"),
                    paths = WorkspacePaths("PACKAGE_FROM_ROOT", 2, 4),
                )
            controls.render(initial.copy(settings = settings, preview = settings))
            val sample = workspaceSample(controls)
            val narrow = pixels(sample, 358)
            val unavailableWidth = "Unavailable: MATCH_EDITOR_WIDTH"
            val unavailablePath = "Unavailable: PACKAGE_FROM_ROOT"
            assertSampleRows(sample, 635, "project ~/workspace/project", unavailablePath, unavailableWidth)
            assertTrue(narrow.contentEquals(pixels(sample, 358)))
            val modes =
                descendants(controls)
                    .filterIsInstance<JComboBox<*>>()
                    .associateBy { it.accessibleContext.accessibleName }
            assertEquals(unavailableWidth, modes.getValue("Project View width mode").selectedItem)
            assertEquals(unavailablePath, modes.getValue("Commit path display").selectedItem)
        }
    }

    private fun JComponent.assertFullCommitPath(): String {
        val path = checkNotNull(hover(20, 130))
        assertEquals(listOf("project", "src", "main", "kotlin", "Main.kt"), path.split('/'))
        return path
    }

    private fun JComponent.hover(
        x: Int,
        y: Int,
    ): String? = getToolTipText(MouseEvent(this, MouseEvent.MOUSE_MOVED, 1, 0, x, y, 0, false))

    private fun workspaceSample(controls: StudioWorkspaceControls): JComponent =
        descendants(controls)
            .filterIsInstance<JComponent>()
            .single { it.toolTipText == "Workspace layout sample" }
            .apply { font = Font(Font.MONOSPACED, Font.PLAIN, 12) }

    private fun assertSampleRows(
        sample: JComponent,
        width: Int,
        project: String,
        commit: String,
        projectWidth: String? = null,
    ) {
        sample.setSize(width, sample.preferredSize.height)
        val image = BufferedImage(sample.width, sample.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF)
            sample.paint(graphics)
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            graphics.font = sample.font
            val metrics = graphics.fontMetrics
            val gap = StudioUiTokens.spacing().fieldGap
            val paneWidth = (width - gap) / 2
            val paneHeight = (sample.height - gap) / 2

            fun checkText(
                offset: Int,
                expected: String,
                line: Int = 3,
            ) {
                val baseline = offset + gap + metrics.height * line
                val top = baseline - metrics.ascent
                val span = paneWidth - gap * 2
                val available = if (offset == 0) span - gap else span
                assertTrue(metrics.stringWidth(expected) <= available, "Expected label must fit the pane: $expected")
                val actual = image.getRGB(gap, top, span, metrics.height, null, 0, span)
                graphics.color = sample.background
                graphics.fillRect(gap, top, span, metrics.height)
                graphics.color = sample.foreground
                graphics.drawString(expected, gap, baseline)
                val reference = image.getRGB(gap, top, span, metrics.height, null, 0, span)
                assertTrue(actual.contentEquals(reference), "Expected '$expected' inside the sample at $width px")
            }

            projectWidth?.let { checkText(0, it, line = 2) }
            checkText(0, project)
            checkText(paneHeight + gap, commit)
        } finally {
            graphics.dispose()
        }
    }

    private fun view(): WorkspacePanelView {
        val settings =
            WorkspaceSettings(
                hideEditorVertical = false,
                hideEditorHorizontal = false,
                hideProjectRootPath = false,
                hideProjectHorizontal = false,
                project = WorkspaceWidth(PanelWidthMode.AUTO_FIT.name, 300, 500, 1199),
                commit = WorkspaceWidth(PanelWidthMode.FIXED.name, 300, 500, -40),
                git = WorkspaceWidth(PanelWidthMode.AUTO_FIT.name, 300, 500, 450),
                paths = WorkspacePaths("INLINE", 3, 5),
            )
        return WorkspacePanelView(settings, settings, isEditable = true, isLicensed = true)
    }

    private fun spinner(
        container: Container,
        name: String,
    ): JSpinner =
        descendants(container).filterIsInstance<JSpinner>().single { it.accessibleContext.accessibleName == name }

    private fun button(
        container: Container,
        title: String,
    ): AbstractButton = descendants(container).filterIsInstance<AbstractButton>().single { it.text == title }

    private fun pixels(
        component: JComponent,
        width: Int = 720,
    ): IntArray {
        component.setSize(width, component.preferredSize.height)
        layout(component)
        val image = BufferedImage(component.width, component.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            component.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
    }

    private fun layout(container: Container) {
        container.doLayout()
        container.components.filterIsInstance<Container>().forEach(::layout)
    }

    private fun visibleWithin(
        component: Component,
        root: Component,
    ): Boolean {
        var current: Component? = component
        while (current != null && current !== root) {
            if (!current.isVisible) return false
            current = current.parent
        }
        return current === root && root.isVisible
    }

    private fun descendants(root: Container): List<Component> =
        buildList {
            for (child in root.components) {
                add(child)
                if (child is Container) addAll(descendants(child))
            }
        }
}
