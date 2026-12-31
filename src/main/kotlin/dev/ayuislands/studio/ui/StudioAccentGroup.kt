package dev.ayuislands.studio.ui

import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.JBColor
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.WcagForeground
import java.awt.Dimension
import java.awt.Graphics
import java.awt.event.KeyEvent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.UIManager

/** One header owns the entire hit area. Only a deliberate toggle remembers the expansion. */
internal class StudioAccentGroup(
    title: String,
    disclosure: StudioDisclosureBinding? = null,
    private val onExpanded: () -> Unit = {},
    build: Panel.() -> Unit,
) : JPanel(VerticalLayout(0)) {
    private val heading = AccentHeading(title)
    private val notice = JLabel().apply { isVisible = false }
    private var revealing = false
    val expanded: Boolean get() = heading.isSelected

    init {
        isOpaque = false
        minimumSize = Dimension()
        border = JBUI.Borders.customLineTop(accentFrameLine())
        heading.isSelected = disclosure?.initial == true
        val body =
            panel(build).apply {
                border = JBUI.Borders.empty(0, INDENT, BOTTOM_GAP, 0)
                isVisible = heading.isSelected
            }
        add(heading)
        add(body)
        add(notice)
        heading.addItemListener { body.isVisible = expanded }
        heading.addActionListener {
            revealing = false
            disclosure?.save(expanded, ::renderSave)
            if (expanded) onExpanded()
        }
    }

    fun summarize(
        state: String,
        color: AccentHex? = null,
    ) = heading.summarize(state, color)

    fun expand() {
        if (!expanded) heading.doClick(0)
    }

    /** A pending save failure must not hide the row the user just navigated to. */
    fun reveal() {
        revealing = true
        if (!expanded) {
            heading.isSelected = true
            onExpanded()
        }
    }

    private fun renderSave(
        message: String?,
        restore: Boolean?,
    ) {
        notice.text = message.orEmpty()
        notice.isVisible = message != null
        if (restore != null && !revealing) heading.isSelected = restore
    }
}

private const val INDENT = 26
private const val BOTTOM_GAP = 8
private const val ROW_HEIGHT = 33
private const val CHIP_SIZE = 10
private const val CHIP_RADIUS = 3

private class AccentHeading(
    title: String,
) : JToggleButton() {
    private val caption =
        TitledSeparator(title).apply {
            separator.isVisible = false
            titleFont = JBUI.Fonts.label()
            label.iconTextGap = JBUI.scale(BOTTOM_GAP)
        }
    private val status = JLabel().apply { foreground = captionColor }
    private var summaryText = ""
    private var wasStacked = false

    init {
        isOpaque = false
        isContentAreaFilled = false
        isFocusable = true
        isFocusPainted = false
        isRolloverEnabled = true
        border = JBUI.Borders.empty()
        layout = null
        add(caption)
        add(status)
        getAccessibleContext().accessibleName = title
        updateArrow()
        addItemListener { updateArrow() }
    }

    fun summarize(
        state: String,
        color: AccentHex?,
    ) {
        summaryText = state
        status.icon =
            color?.toColor()?.let { fill ->
                val size = JBUI.scale(CHIP_SIZE)
                val surface = JBColor.background()
                val target = WcagForeground.TextTarget.ICON
                val lowContrast = WcagForeground.contrastRatio(fill, surface) < target.minRatio
                val edge = if (lowContrast) WcagForeground.pickForeground(surface, target) else null
                ColorIcon(size, size, size, size, fill, edge, JBUI.scale(CHIP_RADIUS))
            }
        fitSummary()
        getAccessibleContext().accessibleDescription = if (color == null) state else "$state · ${color.value}"
    }

    private fun fitSummary() {
        val chip = status.icon?.let { it.iconWidth + status.iconTextGap } ?: 0
        val natural = status.getFontMetrics(status.font).stringWidth(summaryText) + chip
        val text =
            if (width in 1 until natural && " · " in summaryText) {
                "<html>${StringUtil.escapeXmlEntities(summaryText).replace(" · ", "<br>")}</html>"
            } else {
                summaryText
            }
        if (status.text != text) status.text = text
    }

    private fun updateArrow() {
        caption.label.icon = UIManager.getIcon(if (isSelected) "Tree.expandedIcon" else "Tree.collapsedIcon")
    }

    override fun processKeyEvent(event: KeyEvent) {
        if (event.id == KeyEvent.KEY_PRESSED && event.modifiersEx == 0) {
            when (event.keyCode) {
                KeyEvent.VK_RIGHT -> if (!isSelected) doClick(0)
                KeyEvent.VK_LEFT -> if (isSelected) doClick(0)
                KeyEvent.VK_ENTER -> doClick(0)
                else -> return super.processKeyEvent(event)
            }
            event.consume()
            return
        }
        super.processKeyEvent(event)
    }

    override fun getPreferredSize(): Dimension {
        val label = caption.preferredSize
        val summary = status.preferredSize
        val inline = label.width + JBUI.scale(INDENT) + summary.width
        val stacked = width in 1 until inline || status.text != summaryText
        val row = maxOf(JBUI.scale(ROW_HEIGHT), label.height)
        return Dimension(inline, if (stacked) row + summary.height else maxOf(row, summary.height))
    }

    override fun doLayout() {
        fitSummary()
        val label = caption.preferredSize
        val summary = status.preferredSize
        val stacked = width < preferredSize.width || status.text != summaryText
        val row = if (stacked) height - summary.height else height
        caption.setBounds(0, (row - label.height) / 2, label.width, label.height)
        val x = if (stacked) minOf(JBUI.scale(INDENT), width - summary.width) else width - summary.width
        val y = if (stacked) row else (row - summary.height) / 2
        status.setBounds(x.coerceAtLeast(0), y, summary.width, summary.height)
        if (stacked != wasStacked) {
            wasStacked = stacked
            revalidate()
        }
    }

    override fun paintBorder(g: Graphics) {
        if (hasFocus()) {
            g.color = foreground
            g.drawRect(0, 0, width - 1, height - 1)
        }
    }
}
