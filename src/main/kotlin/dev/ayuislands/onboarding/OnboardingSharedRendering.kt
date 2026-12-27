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
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

/** The landscape can change on hover without changing the IDE theme or the labels below it. */
internal class WelcomeHeader(
    initialVariant: AyuVariant,
) : JPanel(BorderLayout()) {
    private var landscape = loadLandscape(initialVariant)

    var variant: AyuVariant = initialVariant
        set(value) {
            if (field == value) return
            landscape = loadLandscape(value)
            field = value
            repaint()
        }

    init {
        isOpaque = false
        alignmentX = CENTER_ALIGNMENT
        val labels = JPanel(BorderLayout(0, JBUI.scale(TITLE_GAP)))
        labels.isOpaque = false
        labels.border = JBUI.Borders.empty(TITLE_PADDING, 0)
        labels.add(label("WELCOME TO", EYEBROW_SIZE), BorderLayout.NORTH)
        val wordmark =
            SimpleColoredComponent().apply {
                isOpaque = false
                font = JBUI.Fonts.label().deriveFont(Font.BOLD, JBUI.scale(TITLE_SIZE).toFloat())
                append("Ayu", SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, OnboardingColors.ACCENT))
                append(" Islands", SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, OnboardingColors.TEXT))
                accessibleContext.accessibleName = "Ayu Islands"
            }
        val title = JPanel(FlowLayout(FlowLayout.CENTER, 0, 0))
        title.isOpaque = false
        title.add(wordmark)
        labels.add(title, BorderLayout.CENTER)
        labels.add(label("Unified aesthetic engine for every JetBrains IDE", TAGLINE_SIZE), BorderLayout.SOUTH)
        add(labels, BorderLayout.SOUTH)
        add(
            object : JComponent() {
                override fun paintComponent(graphics: Graphics) {
                    paintHorizon(graphics as Graphics2D, width, height)
                }
            },
            BorderLayout.CENTER,
        )
    }

    private fun label(
        text: String,
        size: Int,
    ): JBLabel =
        JBLabel(text).apply {
            horizontalAlignment = SwingConstants.CENTER
            font = font.deriveFont(JBUI.scale(size).toFloat())
            foreground = OnboardingColors.MUTED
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
            val icon = IconUtil.scale(landscape, this@WelcomeHeader, first.toFloat() / JBUI.scale(BOARD_WIDTH))
            icon.paintIcon(this@WelcomeHeader, canvas, (areaWidth - first) / 2, (areaHeight - second) / 2)
        }
        val fade = (areaHeight * FADE_START).toFloat()
        val surface = OnboardingColors.SURFACE
        canvas.paint = GradientPaint(0f, fade, ColorUtil.toAlpha(surface, 0), 0f, areaHeight.toFloat(), surface)
        canvas.fillRect(0, fade.toInt(), areaWidth, areaHeight - fade.toInt())
    }

    private companion object {
        // The top 40 units of the 160 × 100 board contain the islands and their reflection.
        const val BOARD_WIDTH = 160
        const val LANDSCAPE_HEIGHT = 40.0
        const val FADE_START = 0.75
        const val TITLE_PADDING = 18
        const val TITLE_GAP = 5
        const val EYEBROW_SIZE = 11
        const val TITLE_SIZE = 42
        const val TAGLINE_SIZE = 14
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
 * Create the thin vertical divider used between rail card groups in both wizards.
 */
internal fun createRailDivider(
    dividerHeightPx: Int,
    cardHeightPx: Int,
    borderColor: Color = OnboardingCardChrome.CARD_BORDER_COLOR,
): JComponent {
    val divider =
        object : JPanel() {
            override fun paintComponent(graphics: Graphics) {
                val g2 = graphics as Graphics2D
                g2.color = borderColor
                val margin = (height - JBUI.scale(dividerHeightPx)) / 2
                g2.fillRect(0, margin, 1, JBUI.scale(dividerHeightPx))
            }
        }
    divider.isOpaque = false
    val size = Dimension(1, JBUI.scale(cardHeightPx))
    divider.preferredSize = size
    divider.minimumSize = size
    divider.maximumSize = size
    return divider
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

/** Pixel dimensions and styling parameters for a rail card. */
internal data class RailCardLayout(
    val paddingPx: Int,
    val widthPx: Int,
    val heightPx: Int,
    val dotMarginPx: Int,
    val labelStyle: CardLabelStyle,
)

/**
 * Create a footer rail card from a [RailCardSpec]. Used by both wizard panels
 * for feature teaser and community link cards in the bottom rail.
 */
@Suppress("LongMethod")
internal fun createRailCard(
    spec: RailCardSpec,
    layout: RailCardLayout,
    scaler: ContentScaler,
): JPanel {
    val cardPanel =
        object : JPanel() {
            private var hovered = false

            init {
                configureCardPanel(this, layout.paddingPx, layout.widthPx, layout.heightPx, scaler)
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
                paintCardChrome(
                    g2,
                    width,
                    height,
                    hovered,
                    spec.hoverColor,
                    contentScale = scaler.currentScale,
                )

                spec.cornerIcon?.let { icon ->
                    val iconMargin = JBUI.scale(layout.dotMarginPx)
                    icon.paintIcon(this, g2, width - iconMargin - icon.iconWidth, iconMargin)
                }

                super.paintComponent(graphics)
            }
        }
    cardPanel.isOpaque = false

    attachCardLabels(
        card = cardPanel,
        content =
            CardLabelContent(
                title = spec.title,
                subtitle = spec.subtitle,
                subtitleColor = spec.subtitleColor,
            ),
        style = layout.labelStyle,
        scaler = scaler,
    )

    return cardPanel
}

/**
 * Build the standard bottom button row for both wizards: centered pair of
 * "Keep defaults" (secondary) and "Open Settings" (accent) buttons with a gap.
 */
internal fun buildWizardBottomButtons(
    gapPx: Int,
    onKeepDefaults: () -> Unit,
    onOpenSettings: () -> Unit,
    scaler: ContentScaler? = null,
): JPanel {
    val row = JPanel()
    row.layout = BoxLayout(row, BoxLayout.X_AXIS)
    row.isOpaque = false
    row.alignmentX = java.awt.Component.CENTER_ALIGNMENT

    row.add(Box.createHorizontalGlue())
    row.add(createStyledButton("Keep defaults", isAccent = false, onClick = onKeepDefaults, scaler = scaler))
    val gap = Box.createHorizontalStrut(JBUI.scale(gapPx))
    scaler?.registerGap(gap, gapPx, horizontal = true)
    row.add(gap)
    row.add(createStyledButton("Open Settings", isAccent = true, onClick = onOpenSettings, scaler = scaler))
    row.add(Box.createHorizontalGlue())
    return row
}
