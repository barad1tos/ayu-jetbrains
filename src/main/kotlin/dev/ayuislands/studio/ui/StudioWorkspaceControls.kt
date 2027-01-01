package dev.ayuislands.studio.ui

import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import dev.ayuislands.commitpanel.CommitPathShortener
import dev.ayuislands.commitpanel.CommitPathShorteningRequest
import dev.ayuislands.settings.CommitPathDisplayMode
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspacePanelEvent
import dev.ayuislands.settings.WorkspacePanelView
import dev.ayuislands.settings.WorkspaceSettings
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.settings.WorkspaceToggle
import dev.ayuislands.settings.WorkspaceWidth
import dev.ayuislands.toolwindow.AutoFitCalculator
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.MouseEvent
import javax.swing.DefaultComboBoxModel
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel
import javax.swing.UIManager
import javax.swing.plaf.basic.BasicGraphicsUtils

private const val UNSET_MODE = "not set"

/** Render explicit Workspace facts without reading services or changing the working values. */
internal class StudioWorkspaceControls(
    private val onEvent: (WorkspacePanelEvent) -> Unit,
) : JPanel(BorderLayout()) {
    private var rendered: WorkspacePanelView? = null
    private var isRendering = false
    private val locked = AtomicBooleanProperty(false)
    private val preview = WorkspaceSample()
    private val toggles = WorkspaceToggle.entries.associateWith { JCheckBox(it.title) }
    private val widths = WorkspaceSurface.entries.associateWith { WidthControls(it, ::emit) }
    private val pathMode = modeCombo()
    private val pathMinimum = WorkspaceSpinner("Commit path minimum hidden levels", PATH_LEVEL_RANGE, 1)
    private val pathMaximum = WorkspaceSpinner("Commit path maximum hidden levels", PATH_LEVEL_RANGE, 1)

    init {
        for (target in toggles.keys) {
            val checkbox = toggles.getValue(target)
            checkbox.accessibleContext.accessibleName = target.description
            checkbox.addActionListener {
                if (checkbox.isEnabled) {
                    emit(
                        WorkspacePanelEvent.Toggle(target, checkbox.isSelected),
                    )
                }
            }
        }
        pathMode.accessibleContext.accessibleName = "Commit path display"
        pathMode.addActionListener {
            val selection = pathMode.selectedItem as? CommitPathDisplayMode
            if (pathMode.isEnabled && selection != null) emit(WorkspacePanelEvent.PathMode(selection))
        }
        pathMinimum.onEdit { emit(WorkspacePanelEvent.PathMinimum(it)) }
        pathMaximum.onEdit { emit(WorkspacePanelEvent.PathMaximum(it)) }
        add(panel { buildRows() }, BorderLayout.CENTER)
    }

    fun render(view: WorkspacePanelView) {
        isRendering = true
        try {
            rendered = view
            locked.set(!view.isLicensed)
            val editable = view.isEditable && view.isLicensed
            for (target in toggles.keys) {
                val checkbox = toggles.getValue(target)
                checkbox.isSelected = view.settings.isHidden(target)
                checkbox.isEnabled = editable
            }
            for (surface in widths.keys) {
                val controls = widths.getValue(surface)
                controls.render(
                    view.settings.width(surface),
                    editable,
                    !view.isLicensed,
                )
            }
            renderPaths(view.settings, editable)
            showPreview(view.preview)
            revalidate()
            repaint()
        } finally {
            isRendering = false
        }
    }

    fun showPreview(settings: WorkspaceSettings) = preview.render(settings)

    private fun Panel.buildRows() {
        row { cell(preview).resizableColumn().align(Align.FILL) }
        row { comment("Workspace customization is a Pro feature. Preview its controls here.") }.visibleIf(locked)
        row { link("Unlock") { emit(WorkspacePanelEvent.Unlock) } }.visibleIf(locked)
        group("Editor") {
            buildToggle(WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR)
            buildToggle(WorkspaceToggle.EDITOR_HORIZONTAL_SCROLLBAR)
        }
        group("Project View Display") {
            buildToggle(WorkspaceToggle.PROJECT_ROOT_PATH)
            buildToggle(WorkspaceToggle.PROJECT_HORIZONTAL_SCROLLBAR)
        }
        group("Tool Window Width") {
            for (surface in widths.keys) {
                val controls = widths.getValue(surface)
                row(surface.title) {
                    cell(controls.mode)
                    cell(controls.dimensions).resizableColumn().align(Align.FILL)
                }
            }
        }
        group("Path Display") {
            row("Commit Panel") {
                cell(pathMode)
                cell(pathDimensions()).resizableColumn().align(Align.FILL)
            }
            row { comment("Min/max levels control how many leading directories Ayu can hide when shortening paths.") }
        }
    }

    private fun Panel.buildToggle(target: WorkspaceToggle) {
        row { cell(toggles.getValue(target)).comment(target.description) }
    }

    private fun pathDimensions(): JPanel =
        JPanel(StudioResponsiveLayout()).apply {
            add(JLabel("min").apply { labelFor = pathMinimum })
            add(pathMinimum)
            add(JLabel("max levels").apply { labelFor = pathMaximum })
            add(pathMaximum)
        }

    private fun renderPaths(
        settings: WorkspaceSettings,
        editable: Boolean,
    ) {
        selectMode(pathMode, CommitPathDisplayMode.entries, settings.paths.mode)
        val commitMode = PanelWidthMode.entries.firstOrNull { it.name == settings.commit.mode }
        pathMode.isEnabled = editable && commitMode != null && commitMode != PanelWidthMode.DEFAULT
        val levelsEnabled = pathMode.isEnabled && settings.paths.mode == CommitPathDisplayMode.INLINE.name
        pathMinimum.render(settings.paths.minimum)
        pathMaximum.render(settings.paths.maximum)
        pathMinimum.isEnabled = levelsEnabled
        pathMaximum.isEnabled = levelsEnabled
    }

    private fun emit(event: WorkspacePanelEvent) {
        if (isRendering) return
        with(rendered ?: return) {
            if (event == WorkspacePanelEvent.Unlock || (isLicensed && isEditable)) onEvent(event)
        }
    }

    private companion object {
        val PATH_LEVEL_RANGE = 0..20
    }
}

private class WidthControls(
    private val surface: WorkspaceSurface,
    private val emit: (WorkspacePanelEvent) -> Unit,
) {
    val mode = modeCombo()
    private val minimum = widthSpinner("minimum", MINIMUM_WIDTH)
    private val maximum = widthSpinner("maximum", surface.maximumLowerBound)
    private val fixed = widthSpinner("fixed", AutoFitCalculator.MIN_FIXED_WIDTH)
    private val minimumLabel = JLabel("min").apply { labelFor = minimum }
    private val maximumLabel = JLabel("max px").apply { labelFor = maximum }
    private val fixedLabel = JLabel("px").apply { labelFor = fixed }
    val dimensions =
        JPanel(StudioResponsiveLayout()).apply {
            add(minimumLabel)
            add(minimum)
            add(maximumLabel)
            add(maximum)
            add(fixedLabel)
            add(fixed)
        }

    init {
        mode.accessibleContext.accessibleName = "${surface.title} width mode"
        mode.addActionListener {
            val selected = mode.selectedItem as? PanelWidthMode
            if (mode.isEnabled && selected != null) emit(WorkspacePanelEvent.Mode(surface, selected))
        }
        minimum.onEdit { emit(WorkspacePanelEvent.Minimum(surface, it)) }
        maximum.onEdit { emit(WorkspacePanelEvent.Maximum(surface, it)) }
        fixed.onEdit { emit(WorkspacePanelEvent.Fixed(surface, it)) }
    }

    fun render(
        values: WorkspaceWidth,
        editable: Boolean,
        showPreview: Boolean,
    ) {
        selectMode(mode, PanelWidthMode.entries, values.mode)
        mode.isEnabled = editable
        minimum.render(values.minimum)
        maximum.render(values.maximum)
        fixed.render(values.fixed)
        minimum.isEnabled = editable
        maximum.isEnabled = editable
        fixed.isEnabled = editable
        val autoFitVisible = showPreview || values.mode == PanelWidthMode.AUTO_FIT.name
        val fixedVisible = showPreview || values.mode == PanelWidthMode.FIXED.name
        minimumLabel.isVisible = autoFitVisible
        minimum.isVisible = autoFitVisible
        maximumLabel.isVisible = autoFitVisible
        maximum.isVisible = autoFitVisible
        fixedLabel.isVisible = fixedVisible
        fixed.isVisible = fixedVisible
    }

    private fun widthSpinner(
        kind: String,
        lowerBound: Int,
    ): WorkspaceSpinner = WorkspaceSpinner("${surface.title} $kind width", lowerBound..MAXIMUM_WIDTH, WIDTH_STEP)

    private companion object {
        const val MINIMUM_WIDTH = 50
        const val MAXIMUM_WIDTH = 800
        const val WIDTH_STEP = 50
    }
}

// Swing's selection contains existing enum items and an optional literal unavailable value.
private fun modeCombo(): ComboBox<Any> =
    ComboBox<Any>().apply {
        renderer =
            object : ColoredListCellRenderer<Any>() {
                override fun customizeCellRenderer(
                    list: JList<out Any>,
                    value: Any?,
                    index: Int,
                    selected: Boolean,
                    hasFocus: Boolean,
                ) {
                    append(modeLabel(value))
                }
            }
        val width = JBUI.scale(MODE_WIDTH)
        preferredSize = Dimension(width, preferredSize.height)
        minimumSize = Dimension(width, minimumSize.height)
    }

private fun modeLabel(value: Any?): String =
    when (value) {
        PanelWidthMode.DEFAULT -> "Default"
        PanelWidthMode.AUTO_FIT -> "Auto-fit"
        PanelWidthMode.FIXED -> "Fixed"
        CommitPathDisplayMode.INLINE -> "Inline"
        CommitPathDisplayMode.TOOLTIP -> "Tooltip only"
        else -> value?.toString().orEmpty()
    }

private fun <T : Enum<T>> selectMode(
    combo: ComboBox<Any>,
    choices: List<T>,
    raw: String?,
) {
    val selected: Any = choices.firstOrNull { it.name == raw } ?: "Unavailable: ${raw ?: UNSET_MODE}"
    val items: List<Any> = if (selected in choices) choices else choices + selected
    combo.model = DefaultComboBoxModel(items.toTypedArray())
    combo.selectedItem = selected
    combo.toolTipText = modeLabel(selected)
}

private class WorkspaceSpinner(
    name: String,
    private val range: IntRange,
    private val step: Int,
) : JSpinner() {
    init {
        getAccessibleContext().accessibleName = name
    }

    fun onEdit(accept: (Int) -> Unit) {
        addChangeListener { if (isEnabled) accept((value as Int).coerceIn(range)) }
    }

    fun render(stored: Int) {
        model = SpinnerNumberModel(stored, minOf(stored, range.first), maxOf(stored, range.last), step)
    }
}

/** A local structural illustration; dimensions are labels, never measurements of real tool windows. */
private class WorkspaceSample : JPanel() {
    private var settings: WorkspaceSettings? = null
    private val spacing = StudioUiTokens.spacing()

    init {
        preferredSize = Dimension(JBUI.scale(SAMPLE_WIDTH), JBUI.scale(SAMPLE_HEIGHT))
        minimumSize = Dimension(JBUI.scale(MINIMUM_SAMPLE_WIDTH), preferredSize.height)
        toolTipText = "Workspace layout sample"
    }

    fun render(value: WorkspaceSettings) {
        settings = value
        repaint()
    }

    private val projectPane: Rectangle
        get() = Rectangle(0, 0, (width - spacing.fieldGap) / 2, (height - spacing.fieldGap) / 2)

    private fun commitPane(project: Rectangle): Rectangle {
        val top = project.height + spacing.fieldGap
        return Rectangle(0, top, project.width, height - top)
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val value = settings ?: return toolTipText
        val project = projectPane
        return when {
            project.contains(event.point) && !value.hideProjectRootPath -> PROJECT_PATH
            commitPane(project).contains(event.point) -> SAMPLE_PATH
            else -> toolTipText
        }
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val value = settings ?: return
        val gap = spacing.fieldGap
        val project = projectPane
        val commit = commitPane(project)
        val right = project.width + gap
        val editor = Rectangle(right, 0, width - right, project.height)
        val git = Rectangle(right, commit.y, width - right, commit.height)
        val metrics = graphics.fontMetrics
        val commitWidth = commit.width - gap * 2
        val projectWidth = commitWidth - gap // Leave space for the Project View scrollbar.
        val projectPath =
            if (value.hideProjectRootPath) {
                "project"
            } else {
                metrics.fit(projectWidth, "project $PROJECT_PATH", "project ~/…/project", "~/…/project")
            }
        val commitPath = metrics.pathSample(value, commitWidth)
        drawPane(graphics, project, "Project View", metrics.widthSummary(value.project, projectWidth), projectPath)
        drawPane(graphics, editor, "Editor", "Main.kt")
        drawPane(graphics, commit, "Commit Panel", metrics.widthSummary(value.commit, commitWidth), commitPath)
        drawPane(graphics, git, "Git Panel", metrics.widthSummary(value.git, git.width - gap * 2))
        drawScrollbars(graphics, project, vertical = true, horizontal = !value.hideProjectHorizontal)
        drawScrollbars(graphics, editor, vertical = !value.hideEditorVertical, horizontal = !value.hideEditorHorizontal)
    }

    private fun drawPane(
        graphics: Graphics,
        bounds: Rectangle,
        title: String,
        detail: String,
        path: String? = null,
    ) {
        val pane = graphics.create(bounds.x, bounds.y, bounds.width, bounds.height) as Graphics2D
        try {
            pane.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            pane.color = UIManager.getColor("Separator.foreground") ?: foreground
            pane.drawRect(0, 0, bounds.width - 1, bounds.height - 1)
            pane.color = foreground
            val lineHeight = pane.fontMetrics.height
            pane.drawString(title, spacing.fieldGap, pane.fontMetrics.ascent + spacing.fieldGap)
            pane.drawString(detail, spacing.fieldGap, lineHeight * 2 + spacing.fieldGap)
            if (path != null) pane.drawString(path, spacing.fieldGap, lineHeight * DETAIL_LINE + spacing.fieldGap)
        } finally {
            pane.dispose()
        }
    }

    private fun drawScrollbars(
        graphics: Graphics,
        bounds: Rectangle,
        vertical: Boolean,
        horizontal: Boolean,
    ) {
        graphics.color = UIManager.getColor("ScrollBar.thumb") ?: foreground
        val gap = spacing.fieldGap
        if (vertical) graphics.fillRect(bounds.x + bounds.width - gap, bounds.y + gap, gap / 2, bounds.height / 2)
        if (horizontal) graphics.fillRect(bounds.x + gap, bounds.y + bounds.height - gap, bounds.width / 2, gap / 2)
    }

    private fun FontMetrics.fit(
        available: Int,
        text: String,
        vararg alternatives: String,
    ): String {
        if (stringWidth(text) <= available) return text
        alternatives.firstOrNull { stringWidth(it) <= available }?.let { return it }
        val shortest = alternatives.lastOrNull() ?: text
        return BasicGraphicsUtils.getClippedString(this@WorkspaceSample, this, shortest, available.coerceAtLeast(0))
    }

    private fun FontMetrics.widthSummary(
        value: WorkspaceWidth,
        available: Int,
    ): String =
        when (value.mode) {
            PanelWidthMode.DEFAULT.name -> "Default"
            PanelWidthMode.AUTO_FIT.name -> {
                val limits = "${value.minimum}–${value.maximum}px"
                fit(available, "Auto-fit · $limits", "Auto · $limits", limits)
            }

            PanelWidthMode.FIXED.name -> fit(available, "Fixed · ${value.fixed}px", "${value.fixed}px")
            else -> fit(available, "Unavailable: ${value.mode ?: UNSET_MODE}")
        }

    private fun FontMetrics.pathSample(
        settings: WorkspaceSettings,
        available: Int,
    ): String {
        val widthMode = settings.commit.mode
        val customWidth = widthMode == PanelWidthMode.AUTO_FIT.name || widthMode == PanelWidthMode.FIXED.name
        val path =
            with(settings.paths) {
                when {
                    !customWidth -> SAMPLE_PATH
                    mode == CommitPathDisplayMode.TOOLTIP.name ->
                        return fit(available, "Main.kt · path on hover", "Main.kt · hover", "Main.kt")
                    mode == CommitPathDisplayMode.INLINE.name -> {
                        val fullWidth = stringWidth(SAMPLE_PATH)
                        CommitPathShortener.shorten(
                            CommitPathShorteningRequest(SAMPLE_PATH, fullWidth, available, minimum, maximum),
                        )
                    }

                    else -> return fit(available, "Unavailable: ${mode ?: UNSET_MODE}")
                }
            }
        return when {
            path == SAMPLE_PATH -> fit(available, path, "project/…/Main.kt", "…/Main.kt")
            path.endsWith("/kotlin/Main.kt") -> fit(available, path, ".../kotlin/Main.kt", ".../Main.kt")
            else -> fit(available, path)
        }
    }

    private companion object {
        const val DETAIL_LINE = 3
        const val SAMPLE_WIDTH = 480
        const val SAMPLE_HEIGHT = 200
        const val MINIMUM_SAMPLE_WIDTH = 300
        const val PROJECT_PATH = "~/workspace/project"
        const val SAMPLE_PATH = "project/src/main/kotlin/Main.kt"
    }
}

private const val MODE_WIDTH = 124
