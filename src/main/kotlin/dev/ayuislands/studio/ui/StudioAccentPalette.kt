package dev.ayuislands.studio.ui

import com.intellij.ui.ColorPicker
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.WcagForeground
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.RenderingHints
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Path2D
import javax.swing.AbstractAction
import javax.swing.Box
import javax.swing.ButtonGroup
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

/** Native buttons keep palette selection visible to keyboard and assistive technology. */
internal class StudioAccentPalette(
    onSelect: (AccentHex) -> Unit,
    onCustom: () -> Unit,
    heading: JComponent? = null,
) : JPanel() {
    private val profilePalette = heading != null
    private val selection = ButtonGroup()
    private val swatches =
        AYU_ACCENT_PRESETS.associate { (hex, name) ->
            val accent = AccentHex.unsafeOf(hex)
            accent to
                StudioSwatch(accent.toColor(), name.takeIf { profilePalette }).apply {
                    val description = "$name ($hex)"
                    toolTipText = description
                    accessibleContext.accessibleName = description
                    addActionListener { onSelect(accent) }
                    selection.add(this)
                }
        }
    private val custom =
        object : JButton() {
            override fun paintComponent(graphics: Graphics) {
                if (profilePalette) paintTile(graphics)
                super.paintComponent(graphics)
            }

            private fun paintTile(graphics: Graphics) {
                val canvas = graphics.create() as Graphics2D
                try {
                    canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    val arc = JBUI.scale(ARC)
                    canvas.color = background
                    canvas.fillRoundRect(0, 0, width, height, arc, arc)
                    canvas.color = if (model.isRollover || hasFocus()) foreground else JBColor.border()
                    if (hasFocus() || model.isPressed) canvas.stroke = BasicStroke(JBUIScale.scale(2f))
                    canvas.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
                } finally {
                    canvas.dispose()
                }
            }

            override fun getPreferredSize(): Dimension {
                val size = super.getPreferredSize()
                if (!profilePalette) return size
                return Dimension(maxOf(size.width, JBUI.scale(TILE_WIDTH)), maxOf(size.height, JBUI.scale(TILE_HEIGHT)))
            }
        }.apply {
            if (profilePalette) {
                accessibleContext.accessibleName = "Choose custom accent color"
                isFocusable = true
                isContentAreaFilled = false
                isBorderPainted = false
                isRolloverEnabled = true
                border = JBUI.Borders.empty(0, LABEL_GAP)
                background = JBColor.namedColor("TextField.background", JBColor.background())
                foreground =
                    JBColor.lazy {
                        WcagForeground.pickForeground(background, WcagForeground.TextTarget.PRIMARY_TEXT)
                    }
                iconTextGap = JBUI.scale(LABEL_GAP)
                minimumSize = JBUI.size(TILE_WIDTH, TILE_HEIGHT)
            } else {
                text = "Custom…"
            }
            addActionListener { onCustom() }
        }
    private val customLabel = if (profilePalette) customLabel(custom) else null

    init {
        val (fieldGap, paletteGap) = StudioUiTokens.spacing()
        isOpaque = false
        layout = BorderLayout(0, if (profilePalette) JBUI.scale(ROW_GAP) else fieldGap)
        if (heading != null) add(heading, BorderLayout.NORTH)
        val grid =
            if (profilePalette) {
                NamedSwatches(swatches.values.toList())
            } else {
                JPanel(GridLayout(0, COLUMNS, paletteGap, paletteGap)).apply {
                    swatches.values.forEach { add(it) }
                }
            }
        grid.isOpaque = false
        add(grid, BorderLayout.CENTER)
        add(
            JPanel(FlowLayout(FlowLayout.LEADING, if (profilePalette) 0 else fieldGap, 0)).apply {
                isOpaque = false
                customLabel?.let {
                    add(it)
                    add(Box.createHorizontalStrut(JBUI.scale(LABEL_GAP)))
                }
                add(custom)
            },
            BorderLayout.SOUTH,
        )
        render(null, editable = false)
    }

    fun render(
        selected: AccentHex?,
        editable: Boolean,
        sample: AccentHex? = selected,
    ) {
        val button = swatches.entries.firstOrNull { it.key.value.equals(selected?.value, ignoreCase = true) }?.value
        if (button == null) selection.clearSelection() else button.isSelected = true
        swatches.values.forEach { it.isEnabled = editable }
        custom.isEnabled = editable
        customLabel?.isEnabled = editable
        custom.isSelected = profilePalette && selected != null && button == null
        val size = JBUI.scale(CUSTOM_CHIP_SIZE)
        custom.icon =
            sample?.toColor()?.let { fill ->
                if (profilePalette) {
                    val edge = WcagForeground.pickForeground(fill, WcagForeground.TextTarget.ICON)
                    ColorIcon(size, size, size, size, fill, edge, JBUI.scale(ARC))
                } else {
                    ColorIcon(size, fill)
                }
            }
        if (profilePalette) {
            custom.text = sample?.value?.uppercase()
            custom.toolTipText = custom.text
        }
    }

    private companion object {
        const val COLUMNS = 6
        const val CUSTOM_CHIP_SIZE = 18
        const val TILE_WIDTH = 110
        const val TILE_HEIGHT = 28
        const val LABEL_GAP = 8
        const val ROW_GAP = 10
        const val ARC = 6
    }
}

/** Move both actions below the title together when the current font leaves too little room. */
internal class GlobalAccentHeading(
    shuffle: ActionLink,
    reset: ActionLink,
) : JPanel(null) {
    private var wasStacked = false
    private val title = JLabel("Global accent").apply { font = font.deriveFont(Font.BOLD) }
    private val gap = StudioUiTokens.spacing().groupGap
    private val actions =
        JPanel(BorderLayout(gap, 0)).apply {
            add(shuffle, BorderLayout.LINE_START)
            add(reset, BorderLayout.CENTER)
        }

    init {
        add(title)
        add(actions)
    }

    override fun getPreferredSize(): Dimension {
        val label = title.preferredSize
        val links = actions.preferredSize
        val inlineWidth = label.width + gap + links.width
        val stacked = width in 1 until inlineWidth
        val height = if (stacked) label.height + links.height else maxOf(label.height, links.height)
        return Dimension(inlineWidth, height)
    }

    override fun doLayout() {
        val label = title.preferredSize
        val links = actions.preferredSize
        val stacked = width < preferredSize.width
        val rowHeight = if (stacked) label.height else maxOf(label.height, links.height)
        title.setBounds(0, (rowHeight - label.height) / 2, label.width, label.height)
        val x = if (stacked) 0 else width - links.width
        val y = if (stacked) rowHeight else (rowHeight - links.height) / 2
        actions.setBounds(x, y, links.width, links.height)
        if (stacked != wasStacked) {
            wasStacked = stacked
            revalidate()
        }
    }
}

/** Resize the existing buttons in place, keeping keyboard navigation on the same grid. */
private class NamedSwatches(
    private val buttons: List<JToggleButton>,
) : JPanel(GridLayout(0, buttons.size, 0, StudioUiTokens.spacing().fieldGap)) {
    private val grid = layout as GridLayout

    init {
        for (index in buttons.indices) {
            add(buttons[index])
            bindArrows(index)
        }
    }

    override fun doLayout() {
        val pitch = buttons.maxOf { it.preferredSize.width }
        val columns = columnCounts.firstOrNull { it * pitch <= width } ?: 1
        if (columns != grid.columns) {
            grid.columns = columns
            revalidate()
        }
        super.doLayout()
        for (index in 0 until componentCount) {
            val slot = index % columns
            val column = if (componentOrientation.isLeftToRight) slot else columns - slot - 1
            val start = column * width / columns
            val end = (column + 1) * width / columns
            with(getComponent(index)) { setBounds(start, y, end - start, height) }
        }
    }

    private fun bindArrows(position: Int) {
        val button = buttons[position]

        fun bind(
            key: Int,
            step: () -> Int,
        ) {
            val stroke = KeyStroke.getKeyStroke(key, 0)
            button.inputMap.put(stroke, stroke)
            button.actionMap.put(
                stroke,
                object : AbstractAction() {
                    override fun actionPerformed(event: ActionEvent) {
                        val target = buttons[Math.floorMod(position + step(), buttons.size)]
                        if (!button.isEnabled || !target.isEnabled || target === button) return
                        target.requestFocusInWindow()
                        target.doClick(0)
                    }
                },
            )
        }
        bind(KeyEvent.VK_LEFT) { if (componentOrientation.isLeftToRight) -1 else 1 }
        bind(KeyEvent.VK_RIGHT) { if (componentOrientation.isLeftToRight) 1 else -1 }
        bind(KeyEvent.VK_UP) { -grid.columns }
        bind(KeyEvent.VK_DOWN) { grid.columns }
    }

    private companion object {
        val columnCounts = intArrayOf(12, 6, 4, 3, 2)
    }
}

private const val LIGHT_LINK = 0x086B8B
private const val DARK_LINK = 0x73D0FF
private val linkColor = JBColor(LIGHT_LINK, DARK_LINK)

/** Native hover, focus and disabled states with legible text even on a custom IDE surface. */
internal fun accentAction(
    label: String,
    action: () -> Unit,
): ActionLink =
    ActionLink(label) { action() }.apply {
        autoHideOnDisable = false
        foreground =
            JBColor.lazy {
                val surface = background ?: JBColor.background()
                val target = WcagForeground.TextTarget.PRIMARY_TEXT
                if (WcagForeground.contrastRatio(linkColor, surface) >= target.minRatio) {
                    linkColor
                } else {
                    WcagForeground.pickForeground(surface, target)
                }
            }
    }

private fun customLabel(tile: JButton): JLabel =
    JLabel("Custom").apply {
        labelFor = tile
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(event: MouseEvent) {
                    if (event.clickCount == 1 && tile.isEnabled && SwingUtilities.isLeftMouseButton(event)) {
                        tile.doClick()
                    }
                }
            },
        )
    }

/** Uses the native toggle model, keyboard bindings and accessible selection for a full-color swatch. */
private class StudioSwatch(
    private val fill: Color,
    name: String?,
) : JToggleButton(name) {
    private val marker = WcagForeground.pickForeground(fill, WcagForeground.TextTarget.PRIMARY_TEXT)

    init {
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        isRolloverEnabled = true
        isOpaque = false
        if (name != null) font = JBUI.Fonts.smallFont()
        minimumSize = Dimension(0, preferredSize.height)
    }

    override fun getPreferredSize(): Dimension {
        if (text.isNullOrEmpty()) return JBUI.size(WIDTH, HEIGHT)
        val metrics = getFontMetrics(font.deriveFont(Font.BOLD))
        val pitch = maxOf(JBUI.scale(MIN_PITCH), metrics.stringWidth(text) + JBUI.scale(RING_INSET))
        return Dimension(pitch, JBUI.scale(CHIP_AREA) + metrics.height)
    }

    override fun paintComponent(graphics: Graphics) {
        val canvas = graphics.create() as Graphics2D
        try {
            val arc = JBUI.scale(ARC)
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            if (!isEnabled) canvas.composite = AlphaComposite.SrcOver.derive(DISABLED_ALPHA)
            val named = !text.isNullOrEmpty()
            val padding = if (named) JBUI.scale(RING_INSET) else 0
            val chipArea = if (named) JBUI.scale(CHIP_AREA) else height
            canvas.color = fill
            canvas.fillRoundRect(padding, padding, width - 2 * padding, chipArea - 2 * padding, arc, arc)
            if (named) paintLabel(canvas, chipArea)

            paintInteraction(canvas, padding, chipArea, arc)
            if (isSelected) {
                val edge = if (named) JBUI.scale(1) else 0
                canvas.color = foreground
                if (named) canvas.stroke = BasicStroke(JBUIScale.scale(2f))
                canvas.drawRoundRect(edge, edge, width - 2 * edge - 1, chipArea - 2 * edge - 1, arc, arc)
                paintCheck(canvas, chipArea)
            }
            if (hasFocus()) {
                val inset = padding + JBUI.scale(1)
                canvas.color = if (named) marker else JBColor.namedColor("Component.focusColor", foreground)
                canvas.stroke = BasicStroke(JBUIScale.scale(2f))
                canvas.drawRoundRect(inset, inset, width - 2 * inset - 1, chipArea - 2 * inset - 1, arc, arc)
            }
        } finally {
            canvas.dispose()
        }
    }

    private fun paintInteraction(
        canvas: Graphics2D,
        padding: Int,
        chipArea: Int,
        arc: Int,
    ) {
        val isPressed = model.isArmed && model.isPressed
        val compactSelection = padding == 0 && isSelected
        if (compactSelection || model.isRollover || isPressed) {
            val stroke = JBUI.scale(if (isPressed) 2 else 1)
            val inset = padding + stroke
            canvas.color = marker
            canvas.stroke = BasicStroke(stroke.toFloat())
            canvas.drawRoundRect(inset, inset, width - 2 * inset - 1, chipArea - 2 * inset - 1, arc, arc)
        }
    }

    private fun paintLabel(
        canvas: Graphics2D,
        top: Int,
    ) {
        canvas.font = if (isSelected) font.deriveFont(Font.BOLD) else font
        canvas.color = if (isSelected) foreground else captionColor
        val metrics = canvas.fontMetrics
        canvas.drawString(text, (width - metrics.stringWidth(text)) / 2, top + metrics.ascent)
    }

    private fun paintCheck(
        canvas: Graphics2D,
        chipArea: Int,
    ) {
        val centerX = width / 2f
        val centerY = chipArea / 2f
        val unit = JBUIScale.scale(1f)
        val checkSpan = CHECK_HALF_SPAN * unit
        val check =
            Path2D.Float().apply {
                moveTo(centerX - checkSpan, centerY)
                lineTo(centerX - unit, centerY + CHECK_TURN_DROP * unit)
                lineTo(centerX + checkSpan, centerY - checkSpan)
            }
        canvas.color = marker
        canvas.stroke = BasicStroke(CHECK_STROKE * unit, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        canvas.draw(check)
    }

    private companion object {
        const val MIN_PITCH = 64
        const val RING_INSET = 4
        const val CHIP_AREA = 42
        const val WIDTH = 34
        const val HEIGHT = 25
        const val ARC = 8
        const val DISABLED_ALPHA = 0.48f
        const val CHECK_HALF_SPAN = 4f
        const val CHECK_TURN_DROP = 3f
        const val CHECK_STROKE = 1.5f
    }
}

internal fun chooseStudioAccent(
    panel: JComponent,
    title: String,
    current: AccentHex?,
): AccentHex? {
    val chosen =
        ColorPicker.showDialog(
            panel.topLevelAncestor ?: panel,
            title,
            current?.toColor(),
            false,
            emptyList(),
            false,
        )
    return chosen?.let { AccentHex.of("#${ColorUtil.toHex(it)}") }
}
