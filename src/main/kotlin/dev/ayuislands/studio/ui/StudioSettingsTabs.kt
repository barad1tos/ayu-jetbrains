package dev.ayuislands.studio.ui

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import dev.ayuislands.settings.BadgedTab
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Graphics
import java.awt.LayoutManager
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.ActionMap
import javax.swing.JComponent
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.plaf.ActionMapUIResource
import javax.swing.plaf.InputMapUIResource
import javax.swing.plaf.basic.BasicTabbedPaneUI

/** Keep Swing selection, keyboard actions, and tab accessibility with a consistent Studio strip. */
internal class StudioSettingsTabs(
    private val accent: () -> Color?,
) : JBTabbedPane(TOP, WRAP_TAB_LAYOUT) {
    private val idleText = JBColor.namedColor("TabbedPane.inactiveForeground", INACTIVE_LABEL_COLOR)

    init {
        minimumSize = Dimension()
    }

    fun addSection(
        title: String,
        page: JComponent,
    ): Component? {
        val index = tabCount
        addTab(title, page)
        val label = getTabComponentAt(index)
        // The same native label can move into a badge wrapper without losing its selection color.
        label?.foreground = JBColor.lazy { if (selectedIndex == index) foreground else idleText }
        return label
    }

    override fun updateUI() {
        super.updateUI()
        setUI(StudioTabUi { accent() ?: JBUI.CurrentTheme.Link.Foreground.ENABLED })
    }

    private companion object {
        val INACTIVE_LABEL_COLOR = JBColor(0x596373, 0x9BA4B5)
    }
}

private class StudioTabUi(
    private val accent: () -> Color,
) : BasicTabbedPaneUI() {
    override fun installKeyboardActions() {
        super.installKeyboardActions()
        val actions = ActionMapUIResource().apply { parent = SwingUtilities.getUIActionMap(tabPane) }
        val keys =
            InputMapUIResource().apply {
                parent = SwingUtilities.getUIInputMap(tabPane, JComponent.WHEN_FOCUSED)
            }
        // Aqua's shared actions require its own delegate. Bind arrows on this pane only.
        for ((key, value) in ARROWS) {
            val stroke = KeyStroke.getKeyStroke(key, 0)
            val binding = keys.get(stroke) ?: stroke.also { keys.put(it, it) }
            actions.put(binding, tabAction { navigateSelectedTab(value) })
        }
        for ((key, value) in PAGE_KEYS) {
            bindControlAction(actions, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, key) {
                navigateSelectedTab(value)
            }
        }
        for (key in listOf(KeyEvent.VK_UP, KeyEvent.VK_KP_UP)) {
            bindControlAction(actions, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, key) {
                tabPane.requestFocusInWindow()
            }
        }
        for (key in listOf(KeyEvent.VK_DOWN, KeyEvent.VK_KP_DOWN)) {
            bindControlAction(actions, JComponent.WHEN_FOCUSED, key, tabPane::transferFocus)
        }
        SwingUtilities.replaceUIInputMap(tabPane, JComponent.WHEN_FOCUSED, keys)
        SwingUtilities.replaceUIActionMap(tabPane, actions)
    }

    private fun bindControlAction(
        actions: ActionMap,
        condition: Int,
        key: Int,
        handle: () -> Unit,
    ) {
        val stroke = KeyStroke.getKeyStroke(key, InputEvent.CTRL_DOWN_MASK)
        val binding = SwingUtilities.getUIInputMap(tabPane, condition)?.get(stroke) ?: return
        actions.put(binding, tabAction(handle))
    }

    private fun tabAction(handle: () -> Unit): AbstractAction =
        object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) = handle()
        }

    override fun createLayoutManager(): LayoutManager =
        object : TabbedPaneLayout() {
            override fun normalizeTabRuns(
                tabPlacement: Int,
                tabCount: Int,
                start: Int,
                max: Int,
            ) = Unit

            override fun calculateTabRects(
                tabPlacement: Int,
                tabCount: Int,
            ) {
                super.calculateTabRects(tabPlacement, tabCount)
                if (runCount < 2) return

                // Swing places the first run next to the page. Studio reads from the top down.
                val firstRunY = rects[tabCount - 1].y
                val lastRunY = rects[0].y
                for (index in 0 until tabCount) {
                    rects[index].y = firstRunY + lastRunY - rects[index].y
                }
            }
        }

    override fun shouldRotateTabRuns(tabPlacement: Int): Boolean = false

    override fun shouldPadTabRun(
        tabPlacement: Int,
        run: Int,
    ): Boolean = false

    override fun getTabRunOverlay(tabPlacement: Int): Int = 0

    override fun getTabRunOffset(
        tabPlacement: Int,
        tabCount: Int,
        tabIndex: Int,
        forward: Boolean,
    ): Int = -super.getTabRunOffset(tabPlacement, tabCount, tabIndex, !forward)

    override fun getTabAreaInsets(tabPlacement: Int) = JBUI.emptyInsets()

    override fun getSelectedTabPadInsets(tabPlacement: Int) = JBUI.emptyInsets()

    override fun getTabLabelShiftX(
        tabPlacement: Int,
        tabIndex: Int,
        isSelected: Boolean,
    ): Int = if (rects[tabIndex].x == tabPane.insets.left) -getTabInsets(tabPlacement, tabIndex).left else 0

    override fun getTabLabelShiftY(
        tabPlacement: Int,
        tabIndex: Int,
        isSelected: Boolean,
    ): Int = 0

    override fun getTabInsets(
        tabPlacement: Int,
        tabIndex: Int,
    ) = JBUI.insets(
        VERTICAL_PADDING,
        if (tabIndex == 0) 0 else HORIZONTAL_PADDING,
        VERTICAL_PADDING,
        HORIZONTAL_PADDING,
    )

    override fun getContentBorderInsets(tabPlacement: Int) = JBUI.insetsTop(CONTENT_GAP)

    override fun calculateTabHeight(
        tabPlacement: Int,
        tabIndex: Int,
        fontHeight: Int,
    ): Int = maxOf(JBUI.scale(TAB_HEIGHT), super.calculateTabHeight(tabPlacement, tabIndex, fontHeight))

    override fun setRolloverTab(index: Int) {
        val previous = rolloverTab
        if (previous == index) return
        super.setRolloverTab(index)
        // BasicTabbedPaneUI tracks the pointer but leaves repainting to the delegate.
        rects.getOrNull(previous)?.let(tabPane::repaint)
        rects.getOrNull(index)?.let(tabPane::repaint)
    }

    override fun paintTabBackground(
        g: Graphics,
        tabPlacement: Int,
        tabIndex: Int,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        isSelected: Boolean,
    ) {
        if (tabIndex != rolloverTab) return
        g.color = ColorUtil.withAlpha(accent(), HOVER_TINT)
        g.fillRect(x, y, width, height)
    }

    override fun paintTabBorder(
        g: Graphics,
        tabPlacement: Int,
        tabIndex: Int,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        isSelected: Boolean,
    ) {
        if (!isSelected) return
        val underline = JBUI.scale(UNDERLINE_HEIGHT)
        val tab = tabPane.getTabComponentAt(tabIndex)
        val label = (tab as? BadgedTab)?.label ?: tab
        val start = label?.let { SwingUtilities.convertPoint(it, 0, 0, tabPane).x } ?: x
        g.color = headerInk(accent(), tabPane.background)
        g.fillRect(start, y + height - underline, label?.width ?: width, underline)
    }

    override fun paintContentBorder(
        g: Graphics,
        tabPlacement: Int,
        selectedIndex: Int,
    ) {
        val inset = tabPane.insets
        val y = inset.top + calculateTabAreaHeight(tabPlacement, runCount, maxTabHeight)
        g.color = JBColor.namedColor("Separator.separatorColor", JBColor.border())
        g.fillRect(inset.left, y, tabPane.width - inset.left - inset.right, JBUI.scale(1))
    }

    override fun paintFocusIndicator(
        g: Graphics,
        tabPlacement: Int,
        rects: Array<Rectangle>,
        tabIndex: Int,
        iconRect: Rectangle,
        textRect: Rectangle,
        isSelected: Boolean,
    ) {
        if (!tabPane.hasFocus() || tabIndex != focusIndex) return
        val bounds = rects[tabIndex]
        val inset = JBUI.scale(FOCUS_INSET)
        val left = if (bounds.x == tabPane.insets.left) 0 else inset
        g.color = JBColor.namedColor("Component.focusColor", tabPane.foreground)
        g.drawRect(bounds.x + left, bounds.y + inset, bounds.width - left - inset, bounds.height - inset * 2)
    }

    private companion object {
        val ARROWS =
            mapOf(
                KeyEvent.VK_LEFT to WEST,
                KeyEvent.VK_RIGHT to EAST,
                KeyEvent.VK_UP to NORTH,
                KeyEvent.VK_DOWN to SOUTH,
                KeyEvent.VK_KP_LEFT to WEST,
                KeyEvent.VK_KP_RIGHT to EAST,
                KeyEvent.VK_KP_UP to NORTH,
                KeyEvent.VK_KP_DOWN to SOUTH,
            )
        val PAGE_KEYS = mapOf(KeyEvent.VK_PAGE_UP to WEST, KeyEvent.VK_PAGE_DOWN to EAST)
        const val TAB_HEIGHT = 35
        const val HORIZONTAL_PADDING = 11
        const val VERTICAL_PADDING = 7
        const val CONTENT_GAP = 6
        const val FOCUS_INSET = 3
        const val UNDERLINE_HEIGHT = 2
        const val HOVER_TINT = 0.09
    }
}
