package dev.ayuislands.onboarding

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.ColorUtil
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.util.IconUtil
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AyuVariant
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

/** The landscape fades into this editor's surface, independent of the IDE theme. */
internal class WelcomeHeader(
    initialVariant: AyuVariant,
    val colors: WelcomePalette = WelcomePalette(),
) : JPanel(BorderLayout()) {
    private val landscapes = AyuVariant.entries.associateWith(::loadLandscape)
    private val labels = JPanel(BorderLayout(0, JBUI.scale(TITLE_GAP)))

    private val eyebrow = label("WELCOME TO", EYEBROW_SIZE)
    private val tagline = label("Unified aesthetic engine for every JetBrains IDE", TAGLINE_SIZE)
    private val wordmark = SimpleColoredComponent()
    private var currentSize = WelcomeSize.COMPACT

    var variant: AyuVariant = initialVariant
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    private val horizon =
        object : JComponent() {
            override fun paintComponent(graphics: Graphics) {
                paintHorizon(graphics as Graphics2D, width, height)
            }
        }

    init {
        isOpaque = false
        alignmentX = CENTER_ALIGNMENT
        labels.isOpaque = false
        labels.border = JBUI.Borders.empty(TITLE_PADDING, 0)
        labels.add(eyebrow, BorderLayout.NORTH)
        wordmark.apply {
            isOpaque = false
            font = JBUI.Fonts.label().deriveFont(Font.BOLD, JBUI.scale(TITLE_SIZE).toFloat())
            append("Ayu", SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, colors.emphasis))
            append(" Islands", SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, colors.text))
            accessibleContext.accessibleName = "Ayu Islands"
        }
        val title = JPanel(FlowLayout(FlowLayout.CENTER, 0, 0))
        title.isOpaque = false
        title.add(wordmark)
        labels.add(title, BorderLayout.CENTER)
        labels.add(tagline, BorderLayout.SOUTH)
        add(labels, BorderLayout.SOUTH)
        add(horizon, BorderLayout.CENTER)
    }

    /** Crop only the illustration in short editors. Keep enough of the landscape to show the islands. */
    fun fit(
        availableWidth: Int,
        availableHeight: Int,
        size: WelcomeSize,
    ) {
        val spacious = size == WelcomeSize.SPACIOUS
        if (currentSize != size) {
            currentSize = size
            eyebrow.font = eyebrow.font.deriveFont(JBUI.scale(if (spacious) LARGE_EYEBROW else EYEBROW_SIZE).toFloat())
            wordmark.font = wordmark.font.deriveFont(JBUI.scale(if (spacious) LARGE_TITLE else TITLE_SIZE).toFloat())
            tagline.font = tagline.font.deriveFont(JBUI.scale(if (spacious) LARGE_TAGLINE else TAGLINE_SIZE).toFloat())
        }
        val natural = (availableWidth * HORIZON_RATIO).toInt()
        val compact = (availableWidth * MIN_HORIZON_RATIO).toInt()
        val padding = JBUI.scale(if (spacious) size.sectionGap else TITLE_PADDING)
        val insets = labels.insets
        val labelHeight = labels.preferredSize.height - insets.top - insets.bottom
        val room = availableHeight - labelHeight - 2 * padding
        val extra = if (spacious) ((room - natural) / SPARE_DIVISOR).coerceIn(0, JBUI.scale(MAX_EXTRA)) else 0
        if (insets.top != padding + extra || insets.bottom != padding) {
            labels.border = BorderFactory.createEmptyBorder(padding + extra, 0, padding, 0)
        }
        val height = room.coerceIn(compact, natural).coerceAtLeast(JBUI.scale(MIN_HORIZON_HEIGHT))
        if (height != horizon.preferredSize.height) {
            horizon.preferredSize = Dimension(0, height)
            horizon.revalidate()
        }
    }

    private fun label(
        text: String,
        size: Int,
    ): JBLabel =
        JBLabel(text).apply {
            horizontalAlignment = SwingConstants.CENTER
            font = font.deriveFont(JBUI.scale(size).toFloat())
            foreground = colors.muted
        }

    private fun loadLandscape(theme: AyuVariant): Icon =
        IconLoader.getIcon("/onboarding/welcome_board_${theme.name.lowercase()}.svg", javaClass)

    private fun paintHorizon(
        canvas: Graphics2D,
        areaWidth: Int,
        areaHeight: Int,
    ) {
        if (areaWidth <= 0 || areaHeight <= 0) return
        with(computeCoverDimensions(areaWidth, areaHeight, BOARD_WIDTH.toDouble(), LANDSCAPE_HEIGHT)) {
            val landscape = landscapes.getValue(variant)
            val icon = IconUtil.scale(landscape, this@WelcomeHeader, first.toFloat() / JBUI.scale(BOARD_WIDTH))
            icon.paintIcon(this@WelcomeHeader, canvas, (areaWidth - first) / 2, (areaHeight - second) / 2)
        }
        val fade = (areaHeight * FADE_START).toFloat()
        val surface = colors.surface
        canvas.paint = GradientPaint(0f, fade, ColorUtil.toAlpha(surface, 0), 0f, areaHeight.toFloat(), surface)
        canvas.fillRect(0, fade.toInt(), areaWidth, areaHeight - fade.toInt())
    }

    private companion object {
        // The top 40 units of the 160 × 100 board contain the islands and their reflection.
        const val BOARD_WIDTH = 160
        const val LANDSCAPE_HEIGHT = 40.0
        const val HORIZON_RATIO = 0.27
        const val MIN_HORIZON_RATIO = 0.17
        const val MIN_HORIZON_HEIGHT = 120
        const val FADE_START = 0.75
        const val TITLE_PADDING = 18
        const val TITLE_GAP = 5
        const val EYEBROW_SIZE = 11
        const val TITLE_SIZE = 42
        const val TAGLINE_SIZE = 14
        const val LARGE_EYEBROW = 13
        const val LARGE_TITLE = 50
        const val LARGE_TAGLINE = 16
        const val SPARE_DIVISOR = 3
        const val MAX_EXTRA = 56
    }
}

/**
 * Compute the pixel dimensions needed for a "cover"-scaled SVG given the panel
 * size and SVG viewBox. Returns (scaledWidth, scaledHeight).
 */
internal fun computeCoverDimensions(
    panelWidth: Int,
    panelHeight: Int,
    viewBoxWidth: Double,
    viewBoxHeight: Double,
): Pair<Int, Int> {
    val scale = maxOf(panelWidth / viewBoxWidth, panelHeight / viewBoxHeight)
    return Pair((viewBoxWidth * scale).toInt(), (viewBoxHeight * scale).toInt())
}

/**
 * Text and behavior spec for a footer rail card. Both wizard panels use the same
 * visual structure -- the [onClick] callback captures panel-specific context.
 */
internal data class RailCardSpec(
    val title: String,
    val subtitle: String,
    val tooltip: String,
    val hoverColor: Color,
    val cornerIcon: Icon?,
    val subtitleColor: Color? = null,
    val onClick: () -> Unit,
)

private const val ICON_GAP = 4

internal fun createRailCard(
    spec: RailCardSpec,
    colors: WelcomePalette,
): JPanel {
    val subtitleColor = spec.subtitleColor ?: colors.muted
    val content = CardLabelContent(spec.title, spec.subtitle, subtitleColor = subtitleColor, titleColor = colors.text)
    val titleInset = spec.cornerIcon?.let { it.iconWidth + JBUI.scale(ICON_GAP) } ?: 0
    val surface = CardSurface(colors)
    val cardPanel =
        object : WelcomeCard(content, WelcomeCardStyle.FOOTER, titleInset) {
            private var hovered = false

            init {
                toolTipText = spec.tooltip

                addMouseListener(
                    object : MouseAdapter() {
                        override fun mouseEntered(event: MouseEvent) {
                            hovered = true
                            repaint()
                        }

                        override fun mouseExited(event: MouseEvent) {
                            hovered = false
                            repaint()
                        }

                        override fun mouseClicked(event: MouseEvent) {
                            spec.onClick()
                        }
                    },
                )
            }

            override fun paintComponent(graphics: Graphics) {
                val g2 = graphics as Graphics2D
                g2.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON,
                )
                g2.paintCardChrome(width, height, hovered, spec.hoverColor, surface)
                spec.cornerIcon?.let { icon ->
                    icon.paintIcon(this, g2, width - insets.right - icon.iconWidth, insets.top)
                }

                super.paintComponent(graphics)
            }
        }
    return cardPanel
}
