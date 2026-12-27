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
    graphics.fillOval(width - insets.right - diameter, insets.top, diameter, diameter)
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
private const val LARGE_BTN_FONT_SIZE = 15
private const val LARGE_BTN_PADDING_V = 13
private const val LARGE_BTN_PADDING_H = 14
private const val LARGE_BTN_HEIGHT = 46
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
        object : JPanel(), WelcomeItem {
            private val label = JBLabel(text)
            private var minHeight = 0
            private val palette = if (isAccent) ACCENT_PALETTE else SECONDARY_PALETTE
            private var hovered = false
            private var pressed = false

            init {
                layout = BorderLayout()
                isOpaque = false
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                label.horizontalAlignment = JBLabel.CENTER
                label.foreground = palette.textColor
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

            override fun applySize(size: WelcomeSize) {
                val spacious = size == WelcomeSize.SPACIOUS
                val points = if (spacious) LARGE_BTN_FONT_SIZE else BTN_FONT_SIZE
                label.font = label.font.deriveFont(palette.textWeight, JBUI.scale(points).toFloat())
                minHeight = if (spacious) JBUI.scale(LARGE_BTN_HEIGHT) else 0
                border =
                    if (spacious) {
                        JBUI.Borders.empty(LARGE_BTN_PADDING_V, LARGE_BTN_PADDING_H)
                    } else {
                        JBUI.Borders.empty(BTN_PADDING_V, BTN_PADDING_H)
                    }
            }

            override fun getPreferredSize(): Dimension =
                super.getPreferredSize().apply {
                    height = maxOf(height, minHeight)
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

/** Keep the installed font family and status colors independent of the editor dimensions. */
internal data class CardLabelContent(
    val title: String,
    val subtitle: String,
    val footnote: String? = null,
    val subtitleColor: Color = OnboardingColors.MUTED,
    val titleColor: Color = OnboardingColors.TEXT,
    val fontFamily: String? = null,
)

private const val CHOICE_TITLE_SIZE = 14
private const val LARGE_CHOICE_TITLE_SIZE = 17
private const val FONT_TITLE_SIZE = 11
private const val LARGE_FONT_TITLE_SIZE = 15
private const val FOOTER_TITLE_SIZE = 12
private const val LARGE_FOOTER_TITLE_SIZE = 14
private const val CARD_PADDING_V = 14
private const val FOOTER_PADDING_V = 12
private const val CARD_TITLE_GAP = 8
private const val FOOTER_TITLE_GAP = 2

internal enum class WelcomeCardStyle(
    val compactTitle: Int,
    val spaciousTitle: Int,
    val spaciousPadding: Int,
    val titleGap: Int,
) {
    CHOICE(CHOICE_TITLE_SIZE, LARGE_CHOICE_TITLE_SIZE, CARD_PADDING_V, CARD_TITLE_GAP),
    FONT(FONT_TITLE_SIZE, LARGE_FONT_TITLE_SIZE, CARD_PADDING_V, CARD_TITLE_GAP),
    FOOTER(FOOTER_TITLE_SIZE, LARGE_FOOTER_TITLE_SIZE, FOOTER_PADDING_V, FOOTER_TITLE_GAP),
}

/** Measure the real labels, including installed fonts, before the grid chooses its column count. */
internal open class WelcomeCard(
    content: CardLabelContent,
    private val style: WelcomeCardStyle,
    titleInset: Int = 0,
) : JPanel(),
    WelcomeItem {
    private val title = JBLabel(content.title)
    private val description = JBLabel(content.subtitle)
    private val note = content.footnote?.let { JBLabel(it) }

    init {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        isOpaque = false
        val family = content.fontFamily
        title.font = if (family == null) title.font.deriveFont(Font.BOLD) else Font(family, Font.PLAIN, title.font.size)
        title.foreground = content.titleColor
        title.border = BorderFactory.createEmptyBorder(0, 0, 0, titleInset)
        title.alignmentX = LEFT_ALIGNMENT
        add(title)
        add(Box.createVerticalStrut(JBUI.scale(style.titleGap)))
        description.foreground = content.subtitleColor
        description.alignmentX = LEFT_ALIGNMENT
        add(description)
        if (note != null) {
            add(Box.createVerticalStrut(JBUI.scale(NOTE_GAP)))
            note.foreground = OnboardingColors.MUTED
            note.alignmentX = LEFT_ALIGNMENT
            add(note)
        }
        add(Box.createVerticalGlue())
    }

    override fun applySize(size: WelcomeSize) {
        val spacious = size == WelcomeSize.SPACIOUS
        val titleSize = if (spacious) style.spaciousTitle else style.compactTitle
        val textSize = JBUI.scale(if (spacious) LARGE_DESCRIPTION else COMPACT_DESCRIPTION).toFloat()
        title.font = title.font.deriveFont(JBUI.scale(titleSize).toFloat())
        description.font = description.font.deriveFont(Font.PLAIN, textSize)
        note?.let { it.font = it.font.deriveFont(Font.ITALIC, textSize) }
        border =
            if (spacious) {
                JBUI.Borders.empty(style.spaciousPadding, LARGE_HORIZONTAL_PADDING)
            } else {
                JBUI.Borders.empty(OnboardingCardChrome.CARD_PADDING)
            }
    }

    private companion object {
        const val NOTE_GAP = 2
        const val COMPACT_DESCRIPTION = 11
        const val LARGE_DESCRIPTION = 13
        const val LARGE_HORIZONTAL_PADDING = 14
    }
}
