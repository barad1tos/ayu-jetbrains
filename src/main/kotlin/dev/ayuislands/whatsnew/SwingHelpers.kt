package dev.ayuislands.whatsnew

import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.components.JBLabel
import java.awt.Dimension
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.plaf.basic.BasicHTML
import javax.swing.text.View
import kotlin.math.ceil

/**
 * Wraps [child] in an X-AXIS BoxLayout flanked by horizontal glue so the inner
 * component renders centered within whatever width the parent column provides.
 *
 * The wrapper's `alignmentX` controls how the wrapper itself sits inside its
 * own Y-axis BoxLayout parent — pass `LEFT_ALIGNMENT` when the surrounding
 * column uses left-aligned content (e.g. text labels above), `CENTER_ALIGNMENT`
 * when the wrapper itself should center within a wider container.
 */
internal fun centerInRow(
    child: JComponent,
    wrapperAlignment: Float,
): JPanel {
    val row = JPanel()
    row.layout = BoxLayout(row, BoxLayout.X_AXIS)
    row.isOpaque = false
    row.alignmentX = wrapperAlignment
    row.add(Box.createHorizontalGlue())
    row.add(child)
    row.add(Box.createHorizontalGlue())
    return row
}

// Measure after Swing assigns the new width. Changing preferred sizes inside
// doLayout leaves the enclosing BoxLayouts with the previous row heights.
internal fun JPanel.onResize(measure: (Int) -> Unit) {
    addComponentListener(
        object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) {
                if (width > 0) measure(width)
            }
        },
    )
}

internal fun JBLabel.wrapIn(row: JPanel) {
    val original: String = text

    fun measure(available: Int) {
        val textWidth = (available - insets.left - insets.right).coerceAtLeast(1)
        if (!BasicHTML.isHTMLString(original)) {
            val fits = getFontMetrics(font).stringWidth(original) <= textWidth
            val caption = if (fits) original else "<html>${StringUtil.escapeXmlEntities(original)}</html>"
            if (text != caption) text = caption
        }
        // Swing CSS pixels differ from component coordinates. Measure the actual HTML view.
        val view = getClientProperty(BasicHTML.propertyKey) as? View
        if (view == null) {
            setMeasuredSize(null)
            return
        }
        view.setSize(textWidth.toFloat(), 0f)
        val height = ceil(view.getPreferredSpan(View.Y_AXIS)).toInt() + insets.top + insets.bottom
        setMeasuredSize(Dimension(available, height))
    }

    row.onResize(::measure)
    addPropertyChangeListener("font") {
        if (row.width > 0) measure(row.width)
    }
}

internal fun JComponent.setMeasuredSize(size: Dimension?) {
    val current = if (isPreferredSizeSet) preferredSize else null
    if (current == size) return
    preferredSize = size
    revalidate()
}
