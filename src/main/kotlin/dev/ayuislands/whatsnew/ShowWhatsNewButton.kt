package dev.ayuislands.whatsnew

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.WcagForeground
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.JButton
import javax.swing.KeyStroke

/**
 * Plain editor-tab footer button for the What's New panel.
 *
 * Distinct from `OnboardingComponents.createStyledButton`, which is sized for
 * the wizard's hero overlay and depends on a `ContentScaler`. Here we want a
 * smaller, IDE-native-feeling button suitable for an editor tab footer.
 */
internal class ShowWhatsNewButton(
    text: String,
    private val accent: Color? = null,
    onClick: () -> Unit,
) : JButton(text) {
    init {
        isOpaque = false
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        isFocusable = true
        isRolloverEnabled = true
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        border = JBUI.Borders.empty(PADDING_Y, PADDING_X)
        font = font.deriveFont(if (accent != null) Font.BOLD else Font.PLAIN, JBUI.scale(FONT_SIZE).toFloat())
        foreground =
            if (accent != null) {
                WcagForeground.pickForeground(accent, WcagForeground.TextTarget.PRIMARY_TEXT)
            } else {
                JBColor.foreground()
            }

        val metrics = getFontMetrics(font)
        val width = computeButtonWidth(metrics.stringWidth(text), JBUI.scale(MIN_WIDTH), JBUI.scale(PADDING_X) * 2)
        preferredSize = Dimension(width, maxOf(JBUI.scale(HEIGHT), metrics.height + insets.top + insets.bottom))
        minimumSize = preferredSize

        addActionListener { onClick() }
        // Reuse the button model so focus loss and key repeat behave like Space.
        inputMap.put(KeyStroke.getKeyStroke("ENTER"), inputMap.get(KeyStroke.getKeyStroke("SPACE")))
        inputMap.put(KeyStroke.getKeyStroke("released ENTER"), inputMap.get(KeyStroke.getKeyStroke("released SPACE")))
    }

    override fun paintComponent(graphics: Graphics) {
        val g2 = graphics.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(ARC)
            g2.color = accent ?: SECONDARY_FILL
            g2.fillRoundRect(0, 0, width, height, arc, arc)
            g2.color =
                when {
                    hasFocus() || model.isPressed -> foreground
                    model.isRollover -> ColorUtil.toAlpha(foreground, HOVER_ALPHA)
                    else -> SECONDARY_BORDER
                }
            val inset = if (hasFocus() || model.isPressed) JBUI.scale(FOCUS_INSET) else 0
            g2.drawRoundRect(inset, inset, width - 1 - inset * 2, height - 1 - inset * 2, arc, arc)
        } finally {
            g2.dispose()
        }
        super.paintComponent(graphics)
    }

    companion object {
        /**
         * Pure width math: max of [scaledMinWidth] and (label content + padding).
         * Extracted for unit testing without instantiating the Swing button.
         * Defends against a future label longer than [MIN_WIDTH] truncating.
         */
        @JvmStatic
        internal fun computeButtonWidth(
            labelWidth: Int,
            scaledMinWidth: Int,
            scaledHorizontalPadding: Int,
        ): Int = maxOf(scaledMinWidth, labelWidth + scaledHorizontalPadding)

        private const val MIN_WIDTH = 84
        private const val HEIGHT = 32
        private const val PADDING_Y = 6
        private const val PADDING_X = 14
        private const val FONT_SIZE = 13
        private const val ARC = 6
        private const val HOVER_ALPHA = 130
        private const val FOCUS_INSET = 2

        // Secondary (close) button fill + border — translucent tint that adapts
        // to light/dark mode ink. Named constants rather than inline numbers so
        // detekt's MagicNumber check passes without an @Suppress.
        private const val SECONDARY_FILL_ALPHA = 16
        private const val SECONDARY_BORDER_ALPHA = 48

        private val SECONDARY_FILL: JBColor =
            JBColor(
                ColorUtil.toAlpha(JBColor.BLACK, SECONDARY_FILL_ALPHA),
                ColorUtil.toAlpha(JBColor.WHITE, SECONDARY_FILL_ALPHA),
            )
        private val SECONDARY_BORDER: JBColor =
            JBColor(
                ColorUtil.toAlpha(JBColor.BLACK, SECONDARY_BORDER_ALPHA),
                ColorUtil.toAlpha(JBColor.WHITE, SECONDARY_BORDER_ALPHA),
            )
    }
}
