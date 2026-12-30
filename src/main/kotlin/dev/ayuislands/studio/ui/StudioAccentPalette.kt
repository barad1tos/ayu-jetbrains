package dev.ayuislands.studio.ui

import com.intellij.ui.ColorPicker
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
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
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.RenderingHints
import java.awt.geom.Path2D
import javax.swing.ButtonGroup
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JToggleButton

/** Native buttons keep palette selection visible to keyboard and assistive technology. */
internal class StudioAccentPalette(
    onSelect: (AccentHex) -> Unit,
    onCustom: () -> Unit,
    onShuffle: (() -> Unit)? = null,
    private val profilePalette: Boolean = false,
) : JPanel() {
    private val selection = ButtonGroup()
    private val swatches =
        AYU_ACCENT_PRESETS.associate { (hex, name) ->
            val accent = AccentHex.unsafeOf(hex)
            accent to
                StudioSwatch(accent.toColor()).apply {
                    val description = "$name ($hex)"
                    toolTipText = description
                    accessibleContext.accessibleName = description
                    addActionListener { onSelect(accent) }
                    selection.add(this)
                }
        }
    private val custom = JButton("Custom…").apply { addActionListener { onCustom() } }
    val customSelected: Boolean get() = custom.isSelected
    private val shuffle = onShuffle?.let { action -> JButton("Shuffle").apply { addActionListener { action() } } }

    init {
        val (fieldGap, paletteGap) = StudioUiTokens.spacing()
        isOpaque = false
        layout = BorderLayout(0, fieldGap)
        add(
            object : JPanel(GridLayout(0, COLUMNS, paletteGap, paletteGap)) {
                override fun doLayout() {
                    super.doLayout()
                    if (!profilePalette) return
                    // GridLayout centers its integer remainder. Distribute it so both outer edges line up.
                    for (index in 0 until componentCount) {
                        val slot = index % COLUMNS
                        val column = if (componentOrientation.isLeftToRight) slot else COLUMNS - slot - 1
                        val start = column * (width + paletteGap) / COLUMNS
                        val end = (column + 1) * (width + paletteGap) / COLUMNS - paletteGap
                        with(getComponent(index)) { setBounds(start, y, (end - start).coerceAtLeast(0), height) }
                    }
                }
            }.apply {
                isOpaque = false
                swatches.values.forEach { add(it) }
            },
            BorderLayout.CENTER,
        )
        add(
            JPanel(FlowLayout(FlowLayout.LEADING, fieldGap, 0)).apply {
                isOpaque = false
                add(custom)
                shuffle?.let { add(it) }
            },
            BorderLayout.SOUTH,
        )
        render(null, editable = false)
    }

    fun render(
        selected: AccentHex?,
        editable: Boolean,
    ) {
        val button = swatches.entries.firstOrNull { it.key.value.equals(selected?.value, ignoreCase = true) }?.value
        if (button == null) selection.clearSelection() else button.isSelected = true
        swatches.values.forEach { it.isEnabled = editable }
        custom.isEnabled = editable
        custom.isSelected = profilePalette && selected != null && button == null
        shuffle?.isEnabled = editable
        custom.icon = selected?.let { ColorIcon(JBUI.scale(CUSTOM_CHIP_SIZE), it.toColor()) }
    }

    private companion object {
        const val COLUMNS = 6
        const val CUSTOM_CHIP_SIZE = 18
    }
}

/** Uses the native toggle model, keyboard bindings and accessible selection for a full-color swatch. */
private class StudioSwatch(
    private val fill: Color,
) : JToggleButton() {
    private val marker = WcagForeground.pickForeground(fill, WcagForeground.TextTarget.PRIMARY_TEXT)

    init {
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        isRolloverEnabled = true
        isOpaque = false
        preferredSize = Dimension(JBUI.scale(WIDTH), JBUI.scale(HEIGHT))
        minimumSize = Dimension(0, preferredSize.height)
    }

    override fun paintComponent(graphics: Graphics) {
        val canvas = graphics.create() as Graphics2D
        try {
            val arc = JBUI.scale(ARC)
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            if (!isEnabled) canvas.composite = AlphaComposite.SrcOver.derive(DISABLED_ALPHA)
            canvas.color = fill
            canvas.fillRoundRect(0, 0, width, height, arc, arc)

            val isPressed = model.isArmed && model.isPressed
            if (isSelected || model.isRollover || isPressed) {
                val inset = JBUI.scale(if (isPressed) 2 else 1)
                canvas.color = marker
                canvas.stroke = BasicStroke(inset.toFloat())
                canvas.drawRoundRect(inset, inset, width - 2 * inset - 1, height - 2 * inset - 1, arc, arc)
            }
            if (isSelected) {
                canvas.color = foreground
                canvas.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
                paintCheck(canvas)
            }
            if (hasFocus()) {
                val inset = JBUI.scale(1)
                canvas.color = JBColor.namedColor("Component.focusColor", foreground)
                canvas.stroke = BasicStroke(JBUIScale.scale(2f))
                canvas.drawRoundRect(inset, inset, width - 2 * inset - 1, height - 2 * inset - 1, arc, arc)
            }
        } finally {
            canvas.dispose()
        }
    }

    private fun paintCheck(canvas: Graphics2D) {
        val centerX = width / 2f
        val centerY = height / 2f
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
