package dev.ayuislands.studio.ui

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.geom.RoundRectangle2D
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel

/** Reuses the onboarding landscape while the wordmark and version remain native text. */
internal class StudioSettingsIdentity(
    version: String,
    variant: AyuVariant,
    preview: () -> Color?,
) : JPanel(BorderLayout()) {
    private val wordmark: SimpleColoredComponent

    init {
        val ink = JBColor.lazy { preview()?.let { headerInk(it, background) } ?: foreground }
        wordmark =
            SimpleColoredComponent().apply {
                isOpaque = false
                font = JBUI.Fonts.label().deriveFont(Font.BOLD, JBUIScale.scale(TITLE_SIZE))
                append("Ayu", SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, ink))
                append(" Islands", SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                accessibleContext.accessibleName = "Ayu Islands"
            }
        val caption =
            JLabel(version).apply {
                foreground = JBColor.namedColor("Label.infoForeground", VERSION_COLOR)
            }
        val gap = JBUI.scale(IDENTITY_GAP)
        val flow = FlowLayout(FlowLayout.LEADING, gap, 0).apply { alignOnBaseline = true }
        val labels =
            object : JPanel(flow) {
                override fun getMinimumSize(): Dimension {
                    val title = wordmark.preferredSize
                    val subtitle = caption.preferredSize
                    return Dimension(maxOf(title.width, subtitle.width) + 2 * gap, title.height + subtitle.height)
                }
            }
        labels.isOpaque = false
        labels.add(wordmark)
        labels.add(caption)
        add(JLabel("").apply { icon = landscape(variant) }, BorderLayout.WEST)
        add(labels, BorderLayout.CENTER)
    }

    override fun getBaseline(
        width: Int,
        height: Int,
    ): Int {
        val title = wordmark.preferredSize
        return wordmark.getBaseline(title.width, title.height)
    }

    private fun landscape(variant: AyuVariant): Icon {
        val path = "/onboarding/welcome_board_${variant.name.lowercase()}.svg"
        return HorizonIcon(IconLoader.getIcon(path, StudioSettingsIdentity::class.java))
    }

    private class HorizonIcon(
        private val board: Icon,
    ) : Icon {
        override fun getIconWidth(): Int = JBUI.scale(THUMBNAIL_WIDTH)

        override fun getIconHeight(): Int = JBUI.scale(THUMBNAIL_HEIGHT)

        override fun paintIcon(
            component: Component,
            graphics: Graphics,
            x: Int,
            y: Int,
        ) {
            val canvas = graphics.create() as Graphics2D
            try {
                val arc = JBUI.scale(THUMBNAIL_ARC).toFloat()
                canvas.translate(x, y)
                canvas.clip(RoundRectangle2D.Float(0f, 0f, iconWidth.toFloat(), iconHeight.toFloat(), arc, arc))
                board.paintIcon(component, canvas, -JBUI.scale(BOARD_X), -JBUI.scale(BOARD_Y))
            } finally {
                canvas.dispose()
            }
        }
    }

    private companion object {
        const val IDENTITY_GAP = 9
        const val TITLE_SIZE = 21f
        const val THUMBNAIL_WIDTH = 44
        const val THUMBNAIL_HEIGHT = 29
        const val THUMBNAIL_ARC = 10

        // Crop the 160 × 100 landscape to keep the sun and island in view.
        const val BOARD_X = 48
        const val BOARD_Y = 10
        val VERSION_COLOR = JBColor(0x596373, 0xA9B1C4)
    }
}

private const val CONTRAST_BLEND = 0.5

/** Keep the accent literal where it already contrasts with the header surface. */
internal fun headerInk(
    accent: Color,
    surface: Color,
    target: WcagForeground.TextTarget = WcagForeground.TextTarget.SECONDARY_TEXT,
): Color {
    val minimum = target.minRatio
    if (WcagForeground.contrastRatio(accent, surface) >= minimum) return accent
    val ink = WcagForeground.pickForeground(surface, WcagForeground.TextTarget.PRIMARY_TEXT)
    val tinted = ColorUtil.mix(accent, ink, CONTRAST_BLEND)
    return if (WcagForeground.contrastRatio(tinted, surface) >= minimum) tinted else ink
}
