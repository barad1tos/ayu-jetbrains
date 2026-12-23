package dev.ayuislands.studio.ui

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AyuVariant
import java.awt.BorderLayout
import java.awt.Component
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
) : JPanel(BorderLayout(JBUI.scale(IDENTITY_GAP), 0)) {
    init {
        isOpaque = false
        val wordmark =
            SimpleColoredComponent().apply {
                font = JBUI.Fonts.label().deriveFont(Font.PLAIN, JBUIScale.scale(TITLE_SIZE))
                append("Ayu", SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, WORDMARK_COLOR))
                append(" Islands", SimpleTextAttributes.REGULAR_ATTRIBUTES)
                accessibleContext.accessibleName = "Ayu Islands"
            }
        val labels =
            JPanel(BorderLayout()).apply {
                isOpaque = false
                add(wordmark, BorderLayout.NORTH)
                add(
                    JLabel("v$version").apply {
                        font = JBUI.Fonts.smallFont()
                        foreground = JBColor.namedColor("Label.infoForeground", VERSION_COLOR)
                    },
                    BorderLayout.SOUTH,
                )
            }
        add(JLabel("").apply { icon = landscape(variant) }, BorderLayout.WEST)
        add(labels, BorderLayout.CENTER)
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

        // The 160 × 100 SVG uses the same crop as the Settings mockup.
        const val BOARD_X = 48
        const val BOARD_Y = 10
        val WORDMARK_COLOR = JBColor(0xA65B20, 0xFFB454)
        val VERSION_COLOR = JBColor(0x596373, 0xA9B1C4)
    }
}
