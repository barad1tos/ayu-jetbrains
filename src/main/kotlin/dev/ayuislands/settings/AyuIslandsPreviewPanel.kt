package dev.ayuislands.settings

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.dsl.builder.Panel
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.glow.GlowRenderer
import dev.ayuislands.glow.GlowStyle
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.UIManager

/** Visual preview mockup of all 8 accent elements, reacts to color/toggle/glow/highlight changes. */
class AyuIslandsPreviewPanel {
    var previewAccentHex: String = "#FFCC66"
    var previewToggles: Map<AccentElementId, Boolean> = emptyMap()
    var previewGlowEnabled: Boolean = true
    var previewConflicts: Set<AccentElementId> = emptySet()
    var highlightedElement: AccentElementId? = null

    // Glow style properties for contextual preview
    var previewGlowStyle: GlowStyle = GlowStyle.SOFT
    var previewGlowIntensity: Int = PREVIEW_GLOW_DEFAULT_INTENSITY
    var previewGlowWidth: Int = GlowRenderer.DEFAULT_GLOW_WIDTH

    private var mockupComponent: AccentPreviewComponent? = null

    fun buildPanel(
        panel: Panel,
        variant: AyuVariant,
    ) {
        previewAccentHex = variant.defaultAccent

        val mockup = AccentPreviewComponent()
        mockupComponent = mockup

        val wrapper = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0))
        wrapper.isOpaque = false
        wrapper.add(mockup)

        panel.row { cell(wrapper) }
    }

    fun createComponent(): JComponent = createComponent(JBUI.scale(HEADER_INDENT))

    internal fun createComponent(leadingInset: Int): JComponent {
        val mockup = AccentPreviewComponent()
        mockupComponent = mockup

        val wrapper = JPanel()
        wrapper.layout = BoxLayout(wrapper, BoxLayout.X_AXIS)
        wrapper.isOpaque = false
        wrapper.add(Box.createHorizontalStrut(leadingInset))
        wrapper.add(mockup)
        return wrapper
    }

    fun updatePreview() {
        mockupComponent?.repaint()
    }

    private data class EditorLayout(
        val width: Int,
        val height: Int,
        val editorTop: Int,
        val editorBottom: Int,
        val line1Y: Int,
        val line2Y: Int,
        val scrollbarWidth: Int,
    )

    private inner class AccentPreviewComponent : JComponent() {
        private val glowRenderer = GlowRenderer()

        init {
            preferredSize = Dimension(JBUI.scale(PANEL_WIDTH), JBUI.scale(PANEL_HEIGHT))
        }

        override fun paintComponent(graphics: Graphics) {
            val g2 = graphics.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

                val panel =
                    UIManager.getColor("Panel.background")
                        ?: darculaAwareColor(FALLBACK_BG_RED, FALLBACK_BG_GREEN, FALLBACK_BG_BLUE)
                val text =
                    UIManager.getColor("Label.foreground")
                        ?: darculaAwareColor(MUTED_FG_CHANNEL, MUTED_FG_CHANNEL, MUTED_FG_CHANNEL)
                val background = if (ColorUtil.isDark(panel)) darken(panel) else ColorUtil.mix(panel, text, LIGHT_TINT)
                val muted = readableInk(ColorUtil.mix(text, background, MUTED_TINT), background, text)
                val line = ColorUtil.mix(background, text, LINE_TINT)
                val accent = parseColor(previewAccentHex)
                val dimmed = ColorUtil.mix(background, accent, DIMMED_ALPHA / MAX_COLOR_VALUE)
                val ink = readableInk(accent, background, text)
                val editorTop = JBUI.scale(TAB_HEIGHT)
                val editorBottom = height - JBUI.scale(STATUS_HEIGHT)
                val scrollbarWidth = JBUI.scale(SCROLLBAR_WIDTH)
                val padding = JBUI.scale(CODE_INDENT)
                val lineHeight = JBUI.scale(LINE_HEIGHT)
                val line1Y = editorTop + JBUI.scale(LINE_START_OFFSET)
                val line2Y = line1Y + lineHeight
                val codeFont = JBUI.Fonts.smallFont()
                val arc = JBUI.scale(EDITOR_ARC)

                g2.color = background
                g2.fillRoundRect(0, 0, width, height, arc, arc)
                g2.color = line
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
                g2.drawLine(0, editorTop, width, editorTop)
                g2.drawLine(0, editorBottom, width, editorBottom)

                g2.font = codeFont
                val tabY = editorTop - JBUI.scale(TAB_BOTTOM_MARGIN)
                val title = "Studio.kt"
                val tabStart = JBUI.scale(TAB_PADDING)
                val tabEnd = tabStart + g2.fontMetrics.stringWidth(title)
                g2.color = ink
                g2.drawString(title, tabStart, tabY)
                g2.color = accent
                val mark = JBUI.scale(TAB_MARK)
                g2.fillRect(tabStart, editorTop - mark, tabEnd - tabStart, mark)
                g2.color = muted
                val nextTab = maxOf(JBUI.scale(TAB_WIDTH), tabEnd + JBUI.scale(TAB_GAP))
                g2.drawString("theme.json", nextTab, tabY)
                val statusY = height - JBUI.scale(STATUS_BOTTOM)
                g2.drawString("Global $previewAccentHex", padding, statusY)
                g2.drawString("Kotlin", width - padding - g2.fontMetrics.stringWidth("Kotlin"), statusY)

                val filesEnd = JBUI.scale(FILE_COLUMN_WIDTH)
                val indent = filesEnd + padding
                val baseline = line1Y + JBUI.scale(TEXT_OFFSET_Y)
                g2.color = line
                g2.drawLine(filesEnd, line1Y, filesEnd, line2Y + lineHeight)
                drawWithAlpha(g2, AccentElementId.SEARCH_RESULTS) {
                    val color = elementColor(AccentElementId.SEARCH_RESULTS, accent, dimmed, muted)
                    g2.color = ColorUtil.toAlpha(color, SEARCH_HIGHLIGHT_ALPHA)
                    g2.fillRect(padding, line1Y, filesEnd - 2 * padding, lineHeight - JBUI.scale(LINE_GAP))
                }
                g2.color = text
                g2.drawString("Palette.kt", padding + JBUI.scale(SEARCH_PADDING), baseline)
                g2.color = muted
                g2.drawString("Preview.kt", padding + JBUI.scale(SEARCH_PADDING), baseline + lineHeight)

                drawWithAlpha(g2, AccentElementId.CARET_ROW) {
                    val color = elementColor(AccentElementId.CARET_ROW, accent, dimmed, muted)
                    g2.color = ColorUtil.toAlpha(color, CARET_ROW_ALPHA)
                    g2.fillRect(indent, line1Y, width - indent - padding, lineHeight)
                }
                g2.font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(CODE_SIZE))
                val codeX = indent + JBUI.scale(BRACKET_PADDING)
                val hint = "3 uses"
                val hintWidth = g2.getFontMetrics(codeFont).stringWidth(hint) + JBUI.scale(INLAY_HINT_GAP)
                val codeWidth = width - codeX - padding - hintWidth
                val fullCode = "val tone = accent"
                val code = if (g2.fontMetrics.stringWidth("$fullCode()") <= codeWidth) fullCode else "val c = hue"
                val bracketsX = codeX + g2.fontMetrics.stringWidth(code)
                g2.color = text
                g2.drawString(code, codeX, baseline)
                drawWithAlpha(g2, AccentElementId.BRACKET_MATCH) {
                    val color = elementColor(AccentElementId.BRACKET_MATCH, accent, dimmed, muted)
                    g2.color = ColorUtil.toAlpha(color, BRACKET_ALPHA)
                    g2.fillRect(bracketsX, line1Y, g2.fontMetrics.stringWidth("()"), lineHeight)
                    g2.color = text
                    g2.drawString("()", bracketsX, baseline)
                }
                val hintX = bracketsX + g2.fontMetrics.stringWidth("()") + JBUI.scale(INLAY_HINT_GAP)
                val link = "Open declaration"
                val linkY = baseline + lineHeight
                drawWithAlpha(g2, AccentElementId.LINKS) {
                    g2.color = elementColor(AccentElementId.LINKS, ink, dimmed, muted)
                    g2.drawString(link, codeX, linkY)
                    if (highlightedElement == AccentElementId.LINKS) {
                        val y = linkY + JBUI.scale(LINK_UNDERLINE_OFFSET)
                        g2.fillRect(codeX, y, g2.fontMetrics.stringWidth(link), JBUI.scale(LINK_UNDERLINE_HEIGHT))
                    }
                }
                val tag = "</>"
                val tagX = codeX + g2.fontMetrics.stringWidth(link) + JBUI.scale(INLAY_HINT_GAP)
                val tagBounds = Rectangle(tagX, line2Y, g2.fontMetrics.stringWidth(tag), lineHeight)
                paintTagHighlight(g2, tagBounds, elementColor(AccentElementId.MATCHING_TAG, accent, dimmed, muted))
                g2.color = text
                g2.drawString(tag, tagX, linkY)
                g2.font = codeFont
                drawWithAlpha(g2, AccentElementId.INLAY_HINTS) {
                    val hintInk = ColorUtil.mix(text, ink, INLAY_HINT_ALPHA / MAX_COLOR_VALUE)
                    g2.color = elementColor(AccentElementId.INLAY_HINTS, hintInk, dimmed, muted)
                    g2.drawString(hint, hintX, baseline)
                }

                // Scrollbar thumb
                drawWithAlpha(g2, AccentElementId.SCROLLBAR) {
                    val scrollColor = elementColor(AccentElementId.SCROLLBAR, accent, dimmed, muted)
                    g2.color = ColorUtil.toAlpha(scrollColor, SCROLLBAR_ALPHA)
                    val scrollThumbY = editorTop + JBUI.scale(SCROLL_THUMB_OFFSET)
                    val scrollThumbHeight = JBUI.scale(SCROLL_THUMB_HEIGHT)
                    g2.fillRoundRect(
                        width - scrollbarWidth + JBUI.scale(SCROLLBAR_PADDING),
                        scrollThumbY,
                        scrollbarWidth - JBUI.scale(SCROLLBAR_INSET),
                        scrollThumbHeight,
                        SCROLLBAR_ARC,
                        SCROLLBAR_ARC,
                    )
                }

                // Progress bar
                drawWithAlpha(g2, AccentElementId.PROGRESS_BAR) {
                    val progressColor =
                        elementColor(AccentElementId.PROGRESS_BAR, accent, dimmed, muted)
                    val track = JBUI.scale(PROGRESS_WIDTH)
                    val progressHeight = JBUI.scale(PROGRESS_HEIGHT)
                    val x = (width - track) / 2
                    val y = (editorBottom + height - progressHeight) / 2
                    g2.color = ColorUtil.toAlpha(progressColor, PROGRESS_TRACK_ALPHA)
                    g2.fillRect(x, y, track, progressHeight)
                    g2.color = progressColor
                    g2.fillRect(x, y, (track * PROGRESS_WIDTH_FRACTION).toInt(), progressHeight)
                }

                // Annotation label when an element is highlighted
                val target = highlightedElement
                if (target != null) {
                    val layout =
                        EditorLayout(
                            width,
                            height,
                            editorTop,
                            editorBottom,
                            line1Y,
                            line2Y,
                            scrollbarWidth,
                        )
                    paintAnnotationLabel(g2, target, codeFont, accent, layout)
                }

                // Glow effect around editor area
                if (previewGlowEnabled) {
                    val editorBounds = Rectangle(0, editorTop, width, editorBottom - editorTop)
                    glowRenderer.ensureCache(accent, previewGlowStyle, previewGlowIntensity, previewGlowWidth)
                    glowRenderer.paintGlow(g2, editorBounds, previewGlowWidth, GLOW_ARC_RADIUS * 2)
                }
            } finally {
                g2.dispose()
            }
        }

        private fun readableInk(
            accent: Color,
            background: Color,
            text: Color,
        ): Color {
            val target = WcagForeground.TextTarget.PRIMARY_TEXT
            if (WcagForeground.contrastRatio(accent, background) >= target.minRatio) return accent
            val tinted = ColorUtil.mix(accent, text, READABLE_TINT)
            return if (WcagForeground.contrastRatio(tinted, background) >= target.minRatio) tinted else text
        }

        private fun paintAnnotationLabel(
            g2: Graphics2D,
            target: AccentElementId,
            codeFont: Font,
            accent: Color,
            layout: EditorLayout,
        ) {
            val labelText = target.displayName
            val labelFont = codeFont.deriveFont(Font.BOLD)
            g2.font = labelFont
            val labelFm = g2.getFontMetrics(labelFont)
            val labelWidth = labelFm.stringWidth(labelText) + JBUI.scale(LABEL_PADDING_H)
            val labelHeight = labelFm.height + JBUI.scale(LABEL_PADDING_V)
            val label = annotationPosition(target, layout)
            val clampMargin = JBUI.scale(LABEL_CLAMP_MARGIN)
            val clampedX =
                label.x.coerceIn(clampMargin, maxOf(clampMargin, layout.width - labelWidth - clampMargin))
            val clampedY =
                label.y.coerceIn(clampMargin, maxOf(clampMargin, layout.height - labelHeight - clampMargin))
            g2.color = ColorUtil.toAlpha(accent, LABEL_ALPHA)
            g2.fillRoundRect(clampedX, clampedY, labelWidth, labelHeight, LABEL_ARC, LABEL_ARC)
            g2.color = contrastTextColor(accent)
            g2.drawString(
                labelText,
                clampedX + JBUI.scale(LABEL_TEXT_OFFSET_X),
                clampedY + labelFm.ascent + JBUI.scale(LABEL_TEXT_OFFSET_Y),
            )
        }

        private fun paintTagHighlight(
            g2: Graphics2D,
            bounds: Rectangle,
            tagColor: Color,
        ) {
            drawWithAlpha(g2, AccentElementId.MATCHING_TAG) {
                g2.color = ColorUtil.toAlpha(tagColor, TAG_HIGHLIGHT_ALPHA)
                g2.fillRect(bounds.x, bounds.y, bounds.width + JBUI.scale(TAG_PADDING), bounds.height)
            }
        }

        private inline fun drawWithAlpha(
            g2: Graphics2D,
            id: AccentElementId,
            block: () -> Unit,
        ) {
            val alpha = elementAlpha(id)
            if (alpha >= 1.0f) {
                block()
            } else {
                val saved = g2.composite
                g2.composite = AlphaComposite.SrcOver.derive(alpha)
                block()
                g2.composite = saved
            }
        }

        private fun elementAlpha(id: AccentElementId): Float {
            val target = highlightedElement ?: return 1.0f
            return if (id == target) 1.0f else DIMMED_ELEMENT_ALPHA
        }

        private fun elementColor(
            id: AccentElementId,
            accent: Color,
            dimmed: Color,
            muted: Color,
        ): Color {
            if (id in previewConflicts) return dimmed
            return if (isEnabled(id)) accent else muted
        }

        private fun isEnabled(id: AccentElementId): Boolean = previewToggles[id] ?: true

        private fun annotationPosition(
            id: AccentElementId,
            layout: EditorLayout,
        ): Point =
            when (id) {
                AccentElementId.INLAY_HINTS ->
                    Point(JBUI.scale(LABEL_INLAY_X), layout.line1Y - JBUI.scale(LABEL_LINE_Y_OFFSET))
                AccentElementId.CARET_ROW ->
                    Point(JBUI.scale(LABEL_CARET_X), layout.line1Y - JBUI.scale(LABEL_CLAMP_MARGIN))
                AccentElementId.SEARCH_RESULTS ->
                    Point(JBUI.scale(LABEL_SEARCH_X), layout.line2Y - JBUI.scale(LABEL_LINE_Y_OFFSET))
                AccentElementId.BRACKET_MATCH ->
                    Point(JBUI.scale(LABEL_BRACKET_X), layout.line2Y - JBUI.scale(LABEL_LINE_Y_OFFSET))
                AccentElementId.LINKS ->
                    Point(JBUI.scale(LABEL_LINKS_X), layout.line2Y - JBUI.scale(LABEL_LINE_Y_OFFSET))
                AccentElementId.MATCHING_TAG ->
                    Point(JBUI.scale(LABEL_MATCHING_TAG_X), layout.line2Y - JBUI.scale(LABEL_LINE_Y_OFFSET))
                AccentElementId.SCROLLBAR ->
                    Point(
                        layout.width - layout.scrollbarWidth - JBUI.scale(LABEL_SCROLLBAR_X_OFFSET),
                        layout.editorTop + JBUI.scale(LABEL_SCROLLBAR_Y_OFFSET),
                    )
                AccentElementId.PROGRESS_BAR ->
                    Point(
                        JBUI.scale(LABEL_PROGRESS_X),
                        layout.editorBottom - JBUI.scale(LABEL_PROGRESS_Y_OFFSET),
                    )
                // CHROME-group elements (phase 40) are not rendered in the editor preview.
                // Callers must filter by group before invoking — treat as a programming
                // error rather than silently drawing off-screen.
                AccentElementId.STATUS_BAR,
                AccentElementId.MAIN_TOOLBAR,
                AccentElementId.TOOL_WINDOW_STRIPE,
                AccentElementId.NAV_BAR,
                AccentElementId.PANEL_BORDER,
                ->
                    error(
                        "CHROME-group AccentElementId $id has no preview annotation — " +
                            "the preview panel shows VISUAL/INTERACTIVE elements only",
                    )
            }

        private fun contrastTextColor(background: Color): Color {
            val luminance =
                (
                    RED_LUMINANCE_WEIGHT * background.red +
                        GREEN_LUMINANCE_WEIGHT * background.green +
                        BLUE_LUMINANCE_WEIGHT * background.blue
                ) / MAX_COLOR_VALUE
            return if (luminance > LUMINANCE_THRESHOLD) {
                darculaAwareColor(DARK_TEXT_RGB, DARK_TEXT_RGB, DARK_TEXT_RGB)
            } else {
                darculaAwareColor(LIGHT_TEXT_RGB, LIGHT_TEXT_RGB, LIGHT_TEXT_RGB)
            }
        }

        private fun parseColor(hex: String): Color =
            try {
                Color.decode(hex)
            } catch (_: NumberFormatException) {
                darculaAwareColor(FALLBACK_RED, FALLBACK_GREEN, FALLBACK_BLUE)
            }

        private fun darken(color: Color): Color {
            val red = (color.red * (1 - DARKEN_FACTOR)).toInt().coerceIn(0, MAX_COLOR_CHANNEL)
            val green = (color.green * (1 - DARKEN_FACTOR)).toInt().coerceIn(0, MAX_COLOR_CHANNEL)
            val blue = (color.blue * (1 - DARKEN_FACTOR)).toInt().coerceIn(0, MAX_COLOR_CHANNEL)
            return darculaAwareColor(red, green, blue)
        }

        private fun darculaAwareColor(
            red: Int,
            green: Int,
            blue: Int,
        ): Color {
            val rgb = (red shl RED_SHIFT) or (green shl GREEN_SHIFT) or blue
            return JBColor(rgb, rgb)
        }
    }

    companion object {
        const val HEADER_INDENT = 32
        const val PREVIEW_GLOW_DEFAULT_INTENSITY = 40

        // Panel dimensions
        const val PANEL_WIDTH = 300
        const val PANEL_HEIGHT = 132
        private const val EDITOR_ARC = 14
        private const val FILE_COLUMN_WIDTH = 100
        private const val CODE_SIZE = 12
        private const val STATUS_HEIGHT = 28
        private const val STATUS_BOTTOM = 9
        private const val LIGHT_TINT = 0.025
        private const val LINE_TINT = 0.12
        private const val MUTED_TINT = 0.24
        private const val READABLE_TINT = 0.62

        // Tab dimensions
        const val TAB_HEIGHT = 32
        private const val TAB_MARK = 2
        const val TAB_PADDING = 12
        const val TAB_GAP = 20
        const val TAB_BOTTOM_MARGIN = 11
        const val TAB_WIDTH = 80

        // Scrollbar
        const val SCROLLBAR_WIDTH = 5

        // Progress
        const val PROGRESS_HEIGHT = 2
        private const val PROGRESS_WIDTH = 44

        // Line layout
        const val LINE_HEIGHT = 26
        const val TEXT_OFFSET_Y = 17
        const val CODE_INDENT = 12
        const val LINE_GAP = 4
        const val LINE_START_OFFSET = 10

        // Alpha values
        const val DIMMED_ALPHA = 77
        const val CARET_ROW_ALPHA = 30
        const val SEARCH_HIGHLIGHT_ALPHA = 60
        const val BRACKET_ALPHA = 30
        const val SCROLLBAR_ALPHA = 160
        const val PROGRESS_TRACK_ALPHA = 40

        // Scrollbar geometry
        const val SCROLLBAR_PADDING = 1
        const val SCROLLBAR_INSET = 2
        const val SCROLLBAR_ARC = 4
        const val SCROLL_THUMB_HEIGHT = 36
        const val SCROLL_THUMB_OFFSET = 6

        // Matching tag highlight
        const val TAG_HIGHLIGHT_ALPHA = 48
        const val TAG_PADDING = 2

        // Annotation label
        const val LABEL_PADDING_H = 10
        const val LABEL_PADDING_V = 6
        const val LABEL_TEXT_OFFSET_X = 5
        const val LABEL_TEXT_OFFSET_Y = 3
        const val LABEL_ARC = 8
        const val LABEL_ALPHA = 220
        const val LABEL_CLAMP_MARGIN = 2

        // Inlay hints preview
        const val INLAY_HINT_ALPHA = 140
        const val INLAY_HINT_GAP = 12

        // Annotation label positions
        const val LABEL_INLAY_X = 170
        const val LABEL_CARET_X = 170
        const val LABEL_SEARCH_X = 10
        const val LABEL_LINE_Y_OFFSET = 16
        const val LABEL_BRACKET_X = 130
        const val LABEL_LINKS_X = 100
        const val LABEL_MATCHING_TAG_X = 180
        const val LABEL_SCROLLBAR_X_OFFSET = 80
        const val LABEL_SCROLLBAR_Y_OFFSET = 4
        const val LABEL_PROGRESS_X = 10
        const val LABEL_PROGRESS_Y_OFFSET = 20

        // Glow arc
        const val GLOW_ARC_RADIUS = 8

        // Luminance weights
        const val RED_LUMINANCE_WEIGHT = 0.299
        const val GREEN_LUMINANCE_WEIGHT = 0.587
        const val BLUE_LUMINANCE_WEIGHT = 0.114
        const val LUMINANCE_THRESHOLD = 0.5
        const val MAX_COLOR_VALUE = 255.0

        // Dark/light text RGB values
        const val DARK_TEXT_RGB = 0x1A
        const val LIGHT_TEXT_RGB = 0xFF
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8

        // Fallback colors
        const val FALLBACK_RED = 0xFF
        const val FALLBACK_GREEN = 0xCC
        const val FALLBACK_BLUE = 0x66

        // Editor background factor
        const val DARKEN_FACTOR = 0.15f

        // Fallback panel background
        const val FALLBACK_BG_RED = 0x1F
        const val FALLBACK_BG_GREEN = 0x24
        const val FALLBACK_BG_BLUE = 0x30

        // Muted foreground
        const val MUTED_FG_CHANNEL = 0x60

        // Element alpha
        const val DIMMED_ELEMENT_ALPHA = 0.25f

        // Stroke
        const val LINK_UNDERLINE_OFFSET = 1
        const val LINK_UNDERLINE_HEIGHT = 1
        const val SEARCH_PADDING = 4
        const val BRACKET_PADDING = 2

        // Progress width
        const val PROGRESS_WIDTH_FRACTION = 0.6

        // Max color channel for darkening
        const val MAX_COLOR_CHANNEL = 255
    }
}
