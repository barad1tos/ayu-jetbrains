@file:Suppress("MatchingDeclarationName")

package dev.ayuislands.onboarding

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel

// Shared visual primitives for onboarding wizard panels (free and premium).

/** Scales the labels and spacing in What's New without retaining cards from the welcome tab. */
internal class ContentScaler {
    private data class LabelEntry(
        val label: JBLabel,
        val baseFontPx: Int,
        val fontStyle: Int,
    )

    private data class GapEntry(
        val strut: Component,
        val basePx: Int,
        val horizontal: Boolean,
    )

    private val labels = mutableListOf<LabelEntry>()
    private val gaps = mutableListOf<GapEntry>()

    fun registerLabel(
        label: JBLabel,
        baseFontPx: Int,
        fontStyle: Int,
    ) {
        labels += LabelEntry(label, baseFontPx, fontStyle)
    }

    fun registerGap(
        strut: Component,
        basePx: Int,
        horizontal: Boolean = false,
    ) {
        gaps += GapEntry(strut, basePx, horizontal)
    }

    fun apply(scale: Float) {
        labels.forEach { it.resize(scale) }
        gaps.forEach { it.resize(scale) }
    }

    private fun LabelEntry.resize(scale: Float) {
        val pixels = (baseFontPx * scale).toInt().coerceAtLeast(MIN_FONT_PX)
        label.font = label.font.deriveFont(fontStyle, JBUI.scale(pixels).toFloat())
    }

    private fun GapEntry.resize(scale: Float) {
        val pixels = JBUI.scale((basePx * scale).toInt())
        val size = if (horizontal) Dimension(pixels, 0) else Dimension(0, pixels)
        strut.preferredSize = size
        strut.minimumSize = size
        val limit = Short.MAX_VALUE.toInt()
        strut.maximumSize = if (horizontal) Dimension(pixels, limit) else Dimension(limit, pixels)
    }

    fun clear() {
        labels.clear()
        gaps.clear()
    }

    companion object {
        private const val MIN_FONT_PX = 6
    }
}

@Suppress("MagicNumber")
internal object OnboardingCardChrome {
    const val CARD_PADDING = 8
    const val CARD_ARC = 14
    const val SHADOW_LAYERS = 4
    const val SHADOW_OFFSET_Y = 2
    const val SHADOW_BASE_ALPHA = 12
    const val HIGHLIGHT_HEIGHT = 3
    const val CARD_HOVER_TOP_ALPHA = 40
    const val CARD_HOVER_BOTTOM_ALPHA = 10
    const val CARD_BORDER_HOVER_ALPHA = 192
    val HOVER_SHADOW: Color = JBColor(0x000000, 0x000000)
    val CARD_BG_COLOR: Color = JBColor(0x171B24, 0x171B24)
    val CARD_BORDER_COLOR: Color = JBColor(0x2A2F3A, 0x2A2F3A)
    val HIGHLIGHT_TOP_COLOR: Color = ColorUtil.toAlpha(JBColor.WHITE, 8)
    val HIGHLIGHT_BOTTOM_COLOR: Color = ColorUtil.toAlpha(JBColor.WHITE, 0)
}

private const val DOT_SIZE = 8
private const val DOT_GAP = 4

internal val choiceTitleInset: Int get() = JBUI.scale(DOT_SIZE + DOT_GAP)

internal fun JComponent.paintChoiceCard(
    graphics: Graphics2D,
    hovered: Boolean,
    tintColor: Color,
    dotColor: Color = tintColor,
    baseFill: Color = OnboardingCardChrome.CARD_BG_COLOR,
) {
    graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    graphics.paintCardChrome(width, height, hovered, tintColor, baseFill)
    graphics.color = dotColor
    val diameter = JBUI.scale(DOT_SIZE)
    val margin = JBUI.scale(OnboardingCardChrome.CARD_PADDING)
    graphics.fillOval(width - margin - diameter, margin, diameter, diameter)
}

/**
 * Shared card chrome — drop shadow, fill (hovered gradient or base color),
 * glass highlight clip, and border for the welcome and What's New cards.
 */
internal fun Graphics2D.paintCardChrome(
    width: Int,
    height: Int,
    hovered: Boolean,
    tintColor: Color,
    baseFill: Color = OnboardingCardChrome.CARD_BG_COLOR,
) {
    val arc = JBUI.scale(OnboardingCardChrome.CARD_ARC)

    // JBColor.BLACK follows Label.foreground, which can shine through the transparent hover tint.
    val shadow = if (hovered) OnboardingCardChrome.HOVER_SHADOW else JBColor.BLACK
    val shadowOffset = JBUI.scale(OnboardingCardChrome.SHADOW_OFFSET_Y)
    for (i in OnboardingCardChrome.SHADOW_LAYERS downTo 1) {
        color = ColorUtil.toAlpha(shadow, OnboardingCardChrome.SHADOW_BASE_ALPHA * i)
        fillRoundRect(
            i,
            i + shadowOffset,
            width - 2 * i,
            height - 2 * i,
            arc,
            arc,
        )
    }

    // Fill
    if (hovered) {
        val topColor =
            ColorUtil.toAlpha(tintColor, OnboardingCardChrome.CARD_HOVER_TOP_ALPHA)
        val bottomColor =
            ColorUtil.toAlpha(tintColor, OnboardingCardChrome.CARD_HOVER_BOTTOM_ALPHA)
        paint = GradientPaint(0f, 0f, topColor, 0f, height.toFloat(), bottomColor)
    } else {
        color = baseFill
    }
    fillRoundRect(0, 0, width, height, arc, arc)

    // Glass highlight
    val highlightHeight = JBUI.scale(OnboardingCardChrome.HIGHLIGHT_HEIGHT)
    val highlightClip =
        RoundRectangle2D.Float(
            1f,
            1f,
            (width - 2).toFloat(),
            (height - 2).toFloat(),
            arc.toFloat(),
            arc.toFloat(),
        )
    val oldClip = clip
    clip(highlightClip)
    paint =
        GradientPaint(
            0f,
            1f,
            OnboardingCardChrome.HIGHLIGHT_TOP_COLOR,
            0f,
            highlightHeight.toFloat(),
            OnboardingCardChrome.HIGHLIGHT_BOTTOM_COLOR,
        )
    fillRect(0, 0, width, highlightHeight)
    clip = oldClip

    // Border
    color =
        if (hovered) {
            ColorUtil.toAlpha(tintColor, OnboardingCardChrome.CARD_BORDER_HOVER_ALPHA)
        } else {
            OnboardingCardChrome.CARD_BORDER_COLOR
        }
    drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
}

@Suppress("MagicNumber")
internal object OnboardingColors {
    // Both wizards use the same dark surfaces even on a light IDE theme.
    val SURFACE: Color = JBColor(0x10141D, 0x10141D)
    val TEXT: Color = JBColor(0xE6E9EF, 0xE6E9EF)
    val MUTED: Color = JBColor(0xADB8CB, 0xADB8CB)

    // Accent (Ayu Mirage palette)
    val ACCENT: Color = JBColor(0xFFCC66, 0xFFCC66)
    val ACCENT_HOVER: Color = JBColor(0xFFD880, 0xFFD880)
    val ACCENT_TEXT: Color = JBColor(0x0B0E14, 0x0B0E14)

    // Accent button extras
    val ACCENT_BORDER: Color = JBColor(0xC09630, 0xC09630)
    val ACCENT_HIGHLIGHT: Color = ColorUtil.toAlpha(JBColor(0xFFE099, 0xFFE099), 60)
    val ACCENT_PRESSED: Color = JBColor(0xD9AD50, 0xD9AD50)

    // Secondary button
    val SECONDARY_BG: Color = JBColor(0x181C25, 0x181C25)
    val SECONDARY_HOVER: Color = JBColor(0x1E232E, 0x1E232E)
    val SECONDARY_PRESSED: Color = JBColor(0x141820, 0x141820)
    val SECONDARY_BORDER: Color = JBColor(0x3A404C, 0x3A404C)
    val SECONDARY_HIGHLIGHT: Color = ColorUtil.toAlpha(TEXT, 10)
    val SECONDARY_TEXT: Color = JBColor(0xB0B8C4, 0xB0B8C4)
}

private const val BTN_ARC = 10
private const val BTN_PADDING_V = 10
private const val BTN_PADDING_H = 20
private const val BTN_FONT_SIZE = 13
private const val HIGHLIGHT_INSET = 1

/** Visual palette for one styled-button variant — drives fill, border, highlight colors. */
private data class StyledButtonPalette(
    val fillDefault: Color,
    val fillHover: Color,
    val fillPressed: Color,
    val border: Color,
    val highlight: Color,
    val textColor: Color,
    val textWeight: Int,
)

private val ACCENT_PALETTE =
    StyledButtonPalette(
        fillDefault = OnboardingColors.ACCENT,
        fillHover = OnboardingColors.ACCENT_HOVER,
        fillPressed = OnboardingColors.ACCENT_PRESSED,
        border = OnboardingColors.ACCENT_BORDER,
        highlight = OnboardingColors.ACCENT_HIGHLIGHT,
        textColor = OnboardingColors.ACCENT_TEXT,
        textWeight = Font.BOLD,
    )

private val SECONDARY_PALETTE =
    StyledButtonPalette(
        fillDefault = OnboardingColors.SECONDARY_BG,
        fillHover = OnboardingColors.SECONDARY_HOVER,
        fillPressed = OnboardingColors.SECONDARY_PRESSED,
        border = OnboardingColors.SECONDARY_BORDER,
        highlight = OnboardingColors.SECONDARY_HIGHLIGHT,
        textColor = OnboardingColors.SECONDARY_TEXT,
        textWeight = Font.PLAIN,
    )

/**
 * Builds a styled wizard button with accent or secondary visual variant.
 * Used by both free and premium onboarding panels.
 */
internal fun createStyledButton(
    text: String,
    isAccent: Boolean,
    onClick: () -> Unit,
): JPanel {
    val button =
        object : JPanel() {
            private val palette = if (isAccent) ACCENT_PALETTE else SECONDARY_PALETTE
            private var hovered = false
            private var pressed = false

            init {
                layout = BorderLayout()
                isOpaque = false
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                border = JBUI.Borders.empty(BTN_PADDING_V, BTN_PADDING_H)
                val label = JBLabel(text)
                label.horizontalAlignment = JBLabel.CENTER
                label.foreground = palette.textColor
                label.font =
                    label.font.deriveFont(
                        palette.textWeight,
                        JBUI.scale(BTN_FONT_SIZE).toFloat(),
                    )
                add(label, BorderLayout.CENTER)

                addMouseListener(
                    object : MouseAdapter() {
                        override fun mouseEntered(event: MouseEvent) {
                            hovered = true
                            repaint()
                        }

                        override fun mouseExited(event: MouseEvent) {
                            hovered = false
                            pressed = false
                            repaint()
                        }

                        override fun mousePressed(event: MouseEvent) {
                            pressed = true
                            repaint()
                        }

                        override fun mouseReleased(event: MouseEvent) {
                            pressed = false
                            repaint()
                        }

                        override fun mouseClicked(event: MouseEvent) {
                            onClick()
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
                val arc = JBUI.scale(BTN_ARC)
                val fill =
                    when {
                        pressed -> palette.fillPressed
                        hovered -> palette.fillHover
                        else -> palette.fillDefault
                    }

                g2.color = fill
                g2.fillRoundRect(0, 0, width, height, arc, arc)
                g2.color = palette.border
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)

                val oldClip = g2.clip
                g2.clipRect(1, 1, width - 2, arc)
                g2.color = palette.highlight
                g2.drawRoundRect(
                    HIGHLIGHT_INSET,
                    HIGHLIGHT_INSET,
                    width - HIGHLIGHT_INSET * 2 - 1,
                    height - HIGHLIGHT_INSET * 2 - 1,
                    arc - HIGHLIGHT_INSET,
                    arc - HIGHLIGHT_INSET,
                )
                g2.clip = oldClip
            }
        }
    return button
}

/** Let a row measure each card at its natural size before choosing the column count. */
internal fun configureCardPanel(
    panel: JComponent,
    paddingPx: Int,
) {
    panel.layout = BoxLayout(panel, BoxLayout.Y_AXIS)
    panel.border = JBUI.Borders.empty(paddingPx)
    panel.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    panel.isOpaque = false
}

/**
 * Text content for a card's label stack. [footnote] is optional — null means the
 * card has only title + subtitle. [subtitleColor] overrides the default description
 * color when non-null (used for amber trial cues on rail cards).
 */
internal data class CardLabelContent(
    val title: String,
    val subtitle: String,
    val footnote: String? = null,
    val subtitleColor: Color? = null,
)

/**
 * Typography and spacing for a card's label stack. [subtitleFootnoteGapPx] is only
 * consulted when the corresponding content has a non-null footnote.
 */
internal data class CardLabelStyle(
    val titleSizePx: Int,
    val descSizePx: Int,
    val descColor: Color,
    val titleSubtitleGapPx: Int,
    val subtitleFootnoteGapPx: Int = 0,
)

/**
 * Attach a title + subtitle (+ optional footnote) label stack to a wizard [card]:
 * bold title, normal subtitle (in `content.subtitleColor` or `style.descColor`),
 * italic footnote in description color. Trailing vertical glue lets the card's
 * tallest sibling set the row height without shifting the labels.
 */
internal fun attachCardLabels(
    card: JPanel,
    content: CardLabelContent,
    style: CardLabelStyle,
    titleInset: Int = 0,
) {
    val titleLabel = JBLabel(content.title)
    titleLabel.font = titleLabel.font.deriveFont(Font.BOLD, JBUI.scale(style.titleSizePx).toFloat())
    titleLabel.foreground = OnboardingColors.TEXT
    titleLabel.border = BorderFactory.createEmptyBorder(0, 0, 0, titleInset)
    titleLabel.alignmentX = Component.LEFT_ALIGNMENT
    card.add(titleLabel)

    val gap1 = Box.createVerticalStrut(JBUI.scale(style.titleSubtitleGapPx))
    card.add(gap1)

    val subtitleLabel = JBLabel(content.subtitle)
    subtitleLabel.font = subtitleLabel.font.deriveFont(JBUI.scale(style.descSizePx).toFloat())
    subtitleLabel.foreground = content.subtitleColor ?: style.descColor
    subtitleLabel.alignmentX = Component.LEFT_ALIGNMENT
    card.add(subtitleLabel)

    content.footnote?.let { footnote ->
        val gap2 = Box.createVerticalStrut(JBUI.scale(style.subtitleFootnoteGapPx))
        card.add(gap2)

        val footnoteLabel = JBLabel(footnote)
        footnoteLabel.font =
            footnoteLabel.font.deriveFont(Font.ITALIC, JBUI.scale(style.descSizePx).toFloat())
        footnoteLabel.foreground = style.descColor
        footnoteLabel.alignmentX = Component.LEFT_ALIGNMENT
        card.add(footnoteLabel)
    }

    card.add(Box.createVerticalGlue())
}
