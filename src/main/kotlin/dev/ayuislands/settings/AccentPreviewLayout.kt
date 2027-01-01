package dev.ayuislands.settings

import com.intellij.util.ui.JBUI
import java.awt.FontMetrics
import java.awt.Rectangle

/** Reserve a readable editor first. Move the controls below it before dropping the project tree. */
internal class AccentPreviewLayout(
    width: Int,
    height: Int,
    labels: FontMetrics,
    code: FontMetrics,
) {
    val gap = JBUI.scale(GAP)
    val padding = JBUI.scale(AyuIslandsPreviewPanel.CODE_INDENT)
    val markPadding = JBUI.scale(2)
    val tree: Rectangle?
    val editor: Rectangle
    val controls: Rectangle
    val stacked: Boolean
    val tabHeight: Int
    val lineHeight: Int
    val codeX: Int
    private val fullCode: Boolean

    init {
        val inside = width - 2 * gap
        val treeInset = TREE_PADDING_COUNT * padding
        val treeWidth = maxOf(labels.stringWidth("theme.json") + treeInset, (width * TREE_SHARE).toInt())
        val controlInset = 2 * padding + JBUI.scale(CHECKBOX_SIZE) + gap
        val controlWidth = maxOf(labels.stringWidth("Checkbox") + controlInset, (width * CONTROL_SHARE).toInt())
        val gutter = code.stringWidth("13") + 2 * padding
        // The inlay and both brackets keep their horizontal padding with the accent off.
        val markInsets = (2 * OUTLINED_TOKENS + 1) * markPadding
        val compact = code.stringWidth("val c: Color = hue(4)") + markInsets + gutter + padding + gap
        val minimumEditor = maxOf(JBUI.scale(MIN_EDITOR), compact)
        stacked = inside - treeWidth - controlWidth - 2 * gap < minimumEditor
        val withTree = !stacked || inside - treeWidth - gap >= minimumEditor
        val trayHeight = maxOf(JBUI.scale(TRAY_HEIGHT), labels.height + 2 * gap)
        val paneHeight = height - 2 * gap - if (stacked) trayHeight + gap else 0
        tree = if (withTree) Rectangle(gap, gap, treeWidth, paneHeight) else null
        val left = if (withTree) treeWidth + 2 * gap else gap
        val right = if (stacked) width - gap else width - controlWidth - 2 * gap
        editor = Rectangle(left, gap, right - left, paneHeight)
        controls =
            if (stacked) {
                Rectangle(gap, height - gap - trayHeight, inside, trayHeight)
            } else {
                Rectangle(right + gap, gap, controlWidth, paneHeight)
            }
        tabHeight = JBUI.scale(if (stacked) COMPACT_TABS else AyuIslandsPreviewPanel.TAB_HEIGHT)
        lineHeight = (paneHeight - tabHeight) / CODE_LINES
        codeX = left + gutter
        fullCode = codeX + code.stringWidth("val tone: Color = theme.color(4)") + markInsets + padding <= right
    }

    fun codeToken(
        full: String,
        compact: String,
    ): String = if (fullCode) full else compact

    companion object {
        private const val GAP = 6
        private const val TREE_SHARE = 0.22
        private const val CONTROL_SHARE = 0.245
        private const val MIN_EDITOR = 272
        private const val COMPACT_TABS = 24
        private const val TRAY_HEIGHT = 36
        private const val TREE_PADDING_COUNT = 3
        private const val OUTLINED_TOKENS = 3
        const val CODE_LINES = 4
        const val CHECKBOX_SIZE = 14
    }
}
