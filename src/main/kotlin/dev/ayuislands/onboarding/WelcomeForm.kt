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

private const val EDGE = 12
private const val SPACIOUS_WIDTH = 1080
private const val SPACIOUS_HEIGHT = 900

private const val COMPACT_COLUMN = 760
private const val SPACIOUS_COLUMN = 960
private const val COMPACT_CELL_GAP = 8
private const val SPACIOUS_CELL_GAP = 12
private const val COMPACT_SECTION_GAP = 16
private const val SPACIOUS_SECTION_GAP = 24
private const val COMPACT_TRIAL_SIZE = 16
private const val SPACIOUS_TRIAL_SIZE = 19

/** Logical pixels, scaled once at the Swing boundary. */
internal enum class WelcomeSize(
    val maxWidth: Int,
    val cellGap: Int,
    val sectionGap: Int,
    val trialSize: Int,
) {
    COMPACT(COMPACT_COLUMN, COMPACT_CELL_GAP, COMPACT_SECTION_GAP, COMPACT_TRIAL_SIZE),
    SPACIOUS(SPACIOUS_COLUMN, SPACIOUS_CELL_GAP, SPACIOUS_SECTION_GAP, SPACIOUS_TRIAL_SIZE),
}

internal interface WelcomeItem {
    fun applySize(size: WelcomeSize)
}

// The rows contain 2, 3, 4, 6 or 12 items. GridLayout centers any remainder.
private const val TRACKS = 12

/** Remove the rounding remainder once so every row starts and ends on the same pixels. */
internal fun welcomeColumnWidth(
    viewportWidth: Int,
    size: WelcomeSize = WelcomeSize.COMPACT,
): Int {
    val gap = JBUI.scale(size.cellGap)
    val available = minOf(viewportWidth - 2 * JBUI.scale(EDGE), JBUI.scale(size.maxWidth))
    return (available - (available + gap) % TRACKS).coerceAtLeast(0)
}

/** Keep the original order and only wrap complete, equally populated rows. */
internal class WelcomeGrid(
    cells: List<JComponent>,
) : JPanel() {
    private var currentSize = WelcomeSize.COMPACT
    private val grid = GridLayout(0, 1, JBUI.scale(currentSize.cellGap), JBUI.scale(currentSize.cellGap))

    // The scroll pane asks for a preferred height before it assigns the first viewport width.
    private var columnWidth = JBUI.scale(currentSize.maxWidth)

    init {
        layout = grid
        isOpaque = false
        replaceCells(cells)
    }

    fun replaceCells(cells: List<JComponent>) {
        removeAll()
        for (cell in cells) {
            if (cell is WelcomeItem) cell.applySize(currentSize)
            add(cell)
        }
        fit(columnWidth)
        revalidate()
        repaint()
    }

    fun fit(
        available: Int,
        size: WelcomeSize = currentSize,
    ) {
        columnWidth = available
        if (size != currentSize) {
            currentSize = size
            grid.hgap = JBUI.scale(size.cellGap)
            grid.vgap = grid.hgap
            components.filterIsInstance<WelcomeItem>().forEach { it.applySize(size) }
            revalidate()
        }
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
    private var currentSize = WelcomeSize.COMPACT
    private val colors = header.colors
    private val trial = SimpleColoredComponent()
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
        if (column.componentCount > 0) column.add(Box.createVerticalStrut(JBUI.scale(currentSize.sectionGap)))
        section.alignmentX = JComponent.CENTER_ALIGNMENT
        column.add(section)
    }

    fun build(
        footer: List<RailCardSpec>,
        onKeepDefaults: () -> Unit,
        onOpenSettings: () -> Unit,
    ): JScrollPane {
        addSection(trialMessage())
        addRow(WelcomeGrid(footer.map { createRailCard(it, colors) }))
        addRow(
            WelcomeGrid(
                listOf(
                    createStyledButton("Keep defaults", isAccent = false, colors = colors, onClick = onKeepDefaults),
                    createStyledButton("Open Settings", isAccent = true, colors = colors, onClick = onOpenSettings),
                ),
            ),
        )
        val page = JPanel(BorderLayout())
        page.background = colors.surface
        page.add(header, BorderLayout.NORTH)
        page.add(column, BorderLayout.CENTER)
        val scroll = createScrollableTabContent(page)
        val viewport = scroll.viewport
        viewport.background = colors.surface
        val content = page.parent
        var measured: ViewportSpace? = null
        var columnHeight = 0

        fun fits(
            width: Int,
            size: WelcomeSize,
        ): Boolean {
            fitRows(width, size)
            columnHeight = column.preferredSize.height
            // Keep the landscape width stable while the scrollbar opens or closes.
            header.fit(scroll.width, viewport.height - columnHeight, size)
            return page.preferredSize.height <= viewport.height
        }

        fun fitContent() {
            val insets = content.insets
            val available = viewport.extentSize
            available.width -= insets.left + insets.right
            if (available.width <= 0 || available.height <= 0) return

            // An extra row can keep the bar open. Try the space it would release first.
            val bar = scroll.verticalScrollBar
            val width = if (bar.isVisible) minOf(scroll.width, available.width + bar.width) else available.width
            val space = ViewportSpace(available, scroll.width, width)
            if (space == measured && columnHeight == column.preferredSize.height) return
            measured = space
            val spacious = width >= JBUI.scale(SPACIOUS_WIDTH) && available.height >= JBUI.scale(SPACIOUS_HEIGHT)
            if (spacious && fits(width, WelcomeSize.SPACIOUS)) return
            if (width > available.width && fits(width, WelcomeSize.COMPACT)) return
            fits(available.width, WelcomeSize.COMPACT)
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

    // Scrollbar insets can leave the same card area at a different landscape width.
    private data class ViewportSpace(
        val content: Dimension,
        val landscapeWidth: Int,
        val widthWithoutBar: Int,
    )

    private fun fitRows(
        available: Int,
        size: WelcomeSize,
    ) {
        if (size != currentSize) {
            currentSize = size
            val gap = Dimension(0, JBUI.scale(size.sectionGap))
            for (space in column.components.filterIsInstance<Box.Filler>()) {
                space.changeShape(gap, gap, Dimension(Short.MAX_VALUE.toInt(), gap.height))
            }
            column.components.filterIsInstance<WelcomeItem>().forEach { it.applySize(size) }
            trial.font = trial.font.deriveFont(JBUI.scale(size.trialSize).toFloat())
        }
        val width = welcomeColumnWidth(available, size)
        val left = (available - width) / 2
        val bottom = JBUI.scale(size.sectionGap)
        column.border = BorderFactory.createEmptyBorder(0, left, bottom, available - width - left)
        grids.forEach { it.fit(width, size) }
    }

    private fun trialMessage(): JPanel {
        trial.apply {
            isOpaque = false
            font = JBUI.Fonts.label().deriveFont(JBUI.scale(currentSize.trialSize).toFloat())
            val muted = SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, colors.muted)
            append("All features ", muted)
            append("unlocked", SimpleTextAttributes(SimpleTextAttributes.STYLE_ITALIC, colors.emphasis))
            append(" for 30 days", muted)
        }
        return JPanel(FlowLayout(FlowLayout.CENTER, 0, 0)).apply {
            isOpaque = false
            add(trial)
        }
    }
}
