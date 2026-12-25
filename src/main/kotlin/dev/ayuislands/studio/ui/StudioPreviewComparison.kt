package dev.ayuislands.studio.ui

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.accent.WcagForeground.TextTarget
import dev.ayuislands.settings.newFeatureBadgeLabel
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.StudioProfileView
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.ItemEvent
import javax.swing.ButtonGroup
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.plaf.basic.BasicGraphicsUtils

private const val SAMPLE_GAP = 10

/** The active comparison occupies the north slot, next to its own sample. */
internal fun studioPreviewColumn(sample: JComponent): JPanel =
    JPanel(BorderLayout(0, JBUI.scale(SAMPLE_GAP))).apply { add(sample, BorderLayout.CENTER) }

/** One keyboard-accessible comparison belongs to the currently displayed sample. */
internal class StudioPreviewComparison(
    select: (PreviewMode) -> Unit,
) : JPanel(BorderLayout(StudioUiTokens.spacing().fieldGap, 0)) {
    val badge = newFeatureBadgeLabel(false)
    private val caption =
        SimpleColoredComponent().apply {
            isOpaque = false
            ipad = JBUI.emptyInsets()
            font = JBUI.Fonts.smallFont()
        }
    private val current = PreviewSegment("Current") { select(PreviewMode.CURRENT) }
    private val draft = PreviewSegment("Draft") { select(PreviewMode.DRAFT) }

    init {
        isOpaque = false
        getAccessibleContext().accessibleName = "Compare preview"
        val heading =
            JPanel(BorderLayout(StudioUiTokens.spacing().fieldGap, 0)).apply {
                isOpaque = false
                add(caption, BorderLayout.CENTER)
                add(badge, BorderLayout.EAST)
            }
        add(heading, BorderLayout.CENTER)
        add(PreviewTrack(current, draft), BorderLayout.EAST)
    }

    // The sample sets its column width. A longer name must never move the inspector below it.
    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply { width = 0 }

    fun render(
        view: StudioProfileView,
        draftName: String?,
    ) {
        val isCurrent = view.preview == PreviewMode.CURRENT
        current.isSelected = isCurrent
        draft.isSelected = !isCurrent
        current.isEnabled = view.isPreviewEnabled
        draft.isEnabled = view.isPreviewEnabled
        val name = if (isCurrent) "Current appearance" else draftName ?: "Draft"
        val suffix = if (!isCurrent && draftName != null) " · Draft" else ""
        caption.clear()
        caption.appendWithClipping(name + suffix) { label, canvas, _, _, available ->
            val metrics = canvas.fontMetrics
            val nameWidth = (available - metrics.stringWidth(suffix)).coerceAtLeast(0)
            BasicGraphicsUtils.getClippedString(label, metrics, name, nameWidth) + suffix
        }
        caption.accessibleContext.accessibleName = name + suffix
        caption.toolTipText = if (isCurrent) "Current appearance: ${view.currentName}" else "Draft: $name"
    }
}

private class PreviewTrack(
    current: PreviewSegment,
    draft: PreviewSegment,
) : JPanel(FlowLayout(FlowLayout.LEADING, 0, 0)) {
    init {
        isOpaque = false
        border = JBUI.Borders.empty(TRACK_INSET)
        val selection = ButtonGroup()
        for (segment in listOf(current, draft)) {
            selection.add(segment)
            add(segment)
        }
    }

    override fun paintComponent(graphics: Graphics) {
        val canvas = graphics.create() as Graphics2D
        try {
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(TRACK_ARC)
            canvas.color = trackColor()
            canvas.fillRoundRect(0, 0, width, height, arc, arc)
            canvas.color = JBColor.namedColor("Separator.separatorColor", JBColor.border())
            canvas.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
        } finally {
            canvas.dispose()
        }
    }

    private companion object {
        const val TRACK_INSET = 3
        const val TRACK_ARC = 10
    }
}

private class PreviewSegment(
    title: String,
    onSelected: () -> Unit,
) : StudioSegment(title, onSelected) {
    init {
        font = JBUI.Fonts.smallFont()
    }

    override fun getPreferredSize(): Dimension {
        val metrics = getFontMetrics(font)
        return Dimension(
            metrics.stringWidth(text) + JBUI.scale(LABEL_PADDING),
            maxOf(JBUI.scale(MIN_HEIGHT), metrics.height + StudioUiTokens.spacing().fieldGap),
        )
    }

    private companion object {
        const val MIN_HEIGHT = 23
        const val LABEL_PADDING = 18
    }
}

/** A grouped toggle with the same selection mark for mouse and keyboard input. */
internal open class StudioSegment(
    title: String,
    onSelected: () -> Unit,
) : JToggleButton(title) {
    init {
        isOpaque = false
        isBorderPainted = false
        isContentAreaFilled = false
        isRolloverEnabled = true
        // Native arrow navigation selects a grouped toggle without firing an ActionEvent.
        addItemListener { if (it.stateChange == ItemEvent.SELECTED) onSelected() }
    }

    override fun paintComponent(graphics: Graphics) {
        val canvas = graphics.create() as Graphics2D
        try {
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val surface = trackColor()
            val ink = JBColor.namedColor("Label.foreground", JBColor.foreground())
            val fill = ColorUtil.mix(surface, ink, tint())
            val arc = JBUI.scale(SEGMENT_ARC)
            canvas.color = fill
            canvas.fillRoundRect(0, 0, width, height, arc, arc)
            val accent = JBColor.namedColor("Component.focusColor", ink).readableOn(fill, TextTarget.ICON)
            if (isSelected) {
                val mark = JBUI.scale(MARK_WIDTH)
                val depth = JBUI.scale(2)
                val bottom = height - if (hasFocus()) JBUI.scale(FOCUS_CLEARANCE) else 0
                canvas.color = accent
                canvas.fillRoundRect((width - mark) / 2, bottom - depth, mark, depth, depth, depth)
            }
            val label = if (isSelected) ink else JBColor.namedColor("Label.infoForeground", ink)
            canvas.color = if (isEnabled) label.readableOn(fill, TextTarget.PRIMARY_TEXT) else JBColor.GRAY
            val metrics = canvas.fontMetrics
            canvas.drawString(
                text,
                (width - metrics.stringWidth(text)) / 2,
                (height - metrics.height) / 2 + metrics.ascent,
            )
            if (hasFocus()) {
                val inset = JBUI.scale(1)
                canvas.color = accent
                canvas.stroke = BasicStroke(2f * inset)
                canvas.drawRoundRect(inset, inset, width - 2 * inset, height - 2 * inset, arc, arc)
            }
        } finally {
            canvas.dispose()
        }
    }

    private fun tint(): Double =
        when {
            model.isPressed && model.isArmed -> PRESSED_TINT
            isSelected -> SELECTED_TINT
            model.isRollover -> HOVER_TINT
            else -> 0.0
        }

    private companion object {
        const val MARK_WIDTH = 14
        const val FOCUS_CLEARANCE = 4
        const val SEGMENT_ARC = 6
        const val SELECTED_TINT = 0.10
        const val HOVER_TINT = 0.05
        const val PRESSED_TINT = 0.16
    }
}

private fun trackColor(): Color = JBColor.namedColor("ComboBox.background", JBColor.background())

private fun Color.readableOn(
    surface: Color,
    target: TextTarget,
): Color {
    if (WcagForeground.contrastRatio(this, surface) >= target.minRatio) return this
    return WcagForeground.pickForeground(surface, target)
}
