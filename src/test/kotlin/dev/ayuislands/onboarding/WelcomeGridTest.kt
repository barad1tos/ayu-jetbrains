package dev.ayuislands.onboarding

import com.intellij.util.ui.JBUI
import java.awt.Dimension
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WelcomeGridTest {
    @Test
    fun `narrow tabs keep all twelve swatches in two equal rows`() {
        val grid = WelcomeGrid(List(12) { cell(38) })
        grid.arrange(402)
        val first = grid.components.map { it.bounds }
        assertEquals(listOf(6, 6), grid.rows())
        grid.arrange(680)
        assertEquals(listOf(12), grid.rows())
        grid.arrange(402)
        assertEquals(first, grid.components.map { it.bounds })
    }

    @Test
    fun `a wider installed font reflows the entire row without reordering`() {
        val grid = WelcomeGrid(List(4) { cell(120) })
        grid.arrange(680)
        assertEquals(listOf(4), grid.rows())

        val fonts = listOf(cell(120), cell(120), cell(180), cell(120))
        grid.replaceCells(fonts)
        grid.setSize(grid.width, grid.preferredSize.height)
        grid.doLayout()
        assertEquals(listOf(2, 2), grid.rows())
        assertEquals(fonts, grid.components.toList())
        for (font in fonts) assertTrue(font.width >= font.preferredSize.width)
    }

    @Test
    fun `footer cells fill the same column as presets and actions`() {
        for (width in listOf(402, 519, 680, 1330)) {
            for (count in listOf(2, 3, 4, 6, 12)) {
                val grid = WelcomeGrid(List(count) { cell(112) })
                grid.arrange(width)
                val cells = grid.components
                assertEquals(0, cells.first().x)
                assertEquals(grid.width, cells.last().x + cells.last().width)
                assertTrue(cells.all { it.width >= it.preferredSize.width })
            }
        }
    }

    @Test
    fun `a zero size before attachment does not collapse the next layout`() {
        val grid = WelcomeGrid(listOf(cell(128), cell(128)))
        grid.arrange(0)
        assertEquals(0, grid.width)
        grid.arrange(220)
        assertEquals(listOf(1, 1), grid.rows())
        grid.arrange(402)
        assertEquals(listOf(2), grid.rows())
    }

    private fun cell(width: Int): JPanel =
        JPanel().apply { preferredSize = Dimension(JBUI.scale(width), JBUI.scale(38)) }

    private fun WelcomeGrid.arrange(tabWidth: Int) {
        val available = welcomeColumnWidth(JBUI.scale(tabWidth))
        fit(available)
        setSize(available, preferredSize.height)
        doLayout()
    }

    private fun WelcomeGrid.rows(): List<Int> = components.groupBy { it.y }.values.map { it.size }
}
