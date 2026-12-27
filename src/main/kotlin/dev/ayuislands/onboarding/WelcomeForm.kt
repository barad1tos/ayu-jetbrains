package dev.ayuislands.onboarding

import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.JBUI
import dev.ayuislands.settings.createScrollableTabContent
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridLayout
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollPane

private const val CELL_GAP = 8
private const val SECTION_GAP = 16
private const val EDGE = 12
private const val MAX_WIDTH = 760
private const val TRIAL_SIZE = 16

// The rows contain 2, 3, 4, 6 or 12 items. GridLayout centers any remainder.
private const val TRACKS = 12

/** Remove the rounding remainder once so every row starts and ends on the same pixels. */
internal fun welcomeColumnWidth(viewportWidth: Int): Int {
    val gap = JBUI.scale(CELL_GAP)
    val available = minOf(viewportWidth - 2 * JBUI.scale(EDGE), JBUI.scale(MAX_WIDTH))
    return (available - (available + gap) % TRACKS).coerceAtLeast(0)
}

/** Keep the original order and only wrap complete, equally populated rows. */
internal class WelcomeGrid(
    cells: List<JComponent>,
) : JPanel() {
    private val grid = GridLayout(0, 1, JBUI.scale(CELL_GAP), JBUI.scale(CELL_GAP))

    // The scroll pane asks for a preferred height before it assigns the first viewport width.
    private var columnWidth = JBUI.scale(MAX_WIDTH)

    init {
        layout = grid
        isOpaque = false
        replaceCells(cells)
    }

    fun replaceCells(cells: List<JComponent>) {
        removeAll()
        cells.forEach { add(it) }
        fit(columnWidth)
        revalidate()
        repaint()
    }

    fun fit(available: Int) {
        columnWidth = available
        val widest = components.maxOfOrNull { it.preferredSize.width } ?: return
        val columns =
            (componentCount downTo 1).first { count ->
                count == 1 || (componentCount % count == 0 && count * widest + (count - 1) * grid.hgap <= available)
            }
        if (grid.columns != columns) {
            grid.columns = columns
            revalidate()
        }
    }
}

/** The viewport owns the width. Short editors scroll without changing the user's choices. */
internal class WelcomeForm(
    private val header: WelcomeHeader,
) {
    private val grids = mutableListOf<WelcomeGrid>()
    private val column =
        JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
        }

    fun addRow(
        grid: WelcomeGrid,
        view: JComponent = grid,
    ) {
        grids.add(grid)
        addSection(view)
    }

    private fun addSection(section: JComponent) {
        if (column.componentCount > 0) column.add(Box.createVerticalStrut(JBUI.scale(SECTION_GAP)))
        section.alignmentX = JComponent.CENTER_ALIGNMENT
        column.add(section)
    }

    fun build(
        footer: List<RailCardSpec>,
        onKeepDefaults: () -> Unit,
        onOpenSettings: () -> Unit,
    ): JScrollPane {
        addSection(trialMessage())
        addRow(WelcomeGrid(footer.map(::createRailCard)))
        addRow(
            WelcomeGrid(
                listOf(
                    createStyledButton("Keep defaults", isAccent = false, onClick = onKeepDefaults),
                    createStyledButton("Open Settings", isAccent = true, onClick = onOpenSettings),
                ),
            ),
        )
        val page = JPanel(BorderLayout())
        page.background = OnboardingColors.SURFACE
        page.add(header, BorderLayout.NORTH)
        page.add(column, BorderLayout.CENTER)
        val scroll = createScrollableTabContent(page)
        val viewport = scroll.viewport
        viewport.background = OnboardingColors.SURFACE
        val content = page.parent
        var measured = Dimension()

        // Keep the landscape width stable while the scrollbar opens or closes.
        fun fitHeader() = header.fit(scroll.width, viewport.height - column.preferredSize.height)

        fun fitContent() {
            val insets = content.insets
            val available = viewport.extentSize
            available.width -= insets.left + insets.right
            if (available.width <= 0 || available.height <= 0) return
            if (available != measured) {
                measured = available
                // An extra row can keep the bar open. It may consume width or add a view inset.
                val bar = scroll.verticalScrollBar
                if (bar.isVisible && available.width < scroll.width) {
                    fitRows(minOf(scroll.width, available.width + bar.width))
                    fitHeader()
                    if (page.preferredSize.height <= available.height) return
                }
                fitRows(available.width)
            }
            fitHeader()
        }

        viewport.addChangeListener { fitContent() }
        // Overlay scrollbars can resize the page without changing the viewport.
        page.addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(event: ComponentEvent) = fitContent()
            },
        )
        return scroll
    }

    private fun fitRows(available: Int) {
        val width = welcomeColumnWidth(available)
        val left = (available - width) / 2
        column.border = BorderFactory.createEmptyBorder(0, left, JBUI.scale(SECTION_GAP), available - width - left)
        grids.forEach { it.fit(width) }
    }

    private fun trialMessage(): JPanel {
        val message =
            SimpleColoredComponent().apply {
                isOpaque = false
                font = JBUI.Fonts.label().deriveFont(JBUI.scale(TRIAL_SIZE).toFloat())
                val muted = SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, OnboardingColors.MUTED)
                append("All features ", muted)
                append("unlocked", SimpleTextAttributes(SimpleTextAttributes.STYLE_ITALIC, OnboardingColors.ACCENT))
                append(" for 30 days", muted)
            }
        return JPanel(FlowLayout(FlowLayout.CENTER, 0, 0)).apply {
            isOpaque = false
            add(message)
        }
    }
}
