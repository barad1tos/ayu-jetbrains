package dev.ayuislands.settings

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.dsl.builder.Panel
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AccentGroup
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.glow.GlowRenderer
import dev.ayuislands.glow.GlowStyle
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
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

                Miniature(g2).paint()
            } finally {
                g2.dispose()
            }
        }

        private inner class Miniature(
            private val canvas: Graphics2D,
        ) {
            private val label = JBUI.Fonts.smallFont()
            private val code = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(CODE_SIZE))
            private val metrics = canvas.getFontMetrics(label)
            private val layout = AccentPreviewLayout(width, height, metrics, canvas.getFontMetrics(code))
            private val gap = layout.gap
            private val inset = layout.padding
            private val panel = UIManager.getColor("Panel.background") ?: JBColor.background()
            private val text = UIManager.getColor("Label.foreground") ?: JBColor.foreground()
            private val surface = UIManager.getColor("TextField.background") ?: panel
            private val muted = readableInk(ColorUtil.mix(text, surface, MUTED_TINT), surface, text)
            private val line = ColorUtil.mix(surface, text, LINE_TINT)
            private val accent = parseColor(previewAccentHex)
            private val ink = readableInk(accent, surface, text)
            private val needsOutline =
                WcagForeground.contrastRatio(accent, surface) < WcagForeground.TextTarget.ICON.minRatio
            private val marker = if (needsOutline) ink else accent
            private val onAccent = WcagForeground.pickForeground(accent, WcagForeground.TextTarget.PRIMARY_TEXT)

            fun paint() {
                val frame = if (ColorUtil.isDark(surface)) darken(surface) else line
                rounded(Rectangle(width, height), frame, JBUI.scale(OUTER_ARC))
                layout.tree?.let { paintTree(it) }
                paintEditor(layout.editor)
                paintControls(layout.controls)
                if (previewGlowEnabled) {
                    glowRenderer.ensureCache(accent, previewGlowStyle, previewGlowIntensity, previewGlowWidth)
                    glowRenderer.paintGlow(canvas, layout.editor, previewGlowWidth, GLOW_ARC_RADIUS * 2)
                }
            }

            private fun rounded(
                bounds: Rectangle,
                fill: Color,
                arc: Int = JBUI.scale(EDITOR_ARC),
                outline: Boolean = false,
            ) {
                canvas.color = fill
                canvas.fillRoundRect(bounds.x, bounds.y, bounds.width, bounds.height, arc, arc)
                if (outline) {
                    canvas.color = marker
                    canvas.drawRoundRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1, arc, arc)
                }
            }

            private fun active(id: AccentElementId): Boolean = id !in previewConflicts && previewToggles[id] != false

            private fun effect(
                id: AccentElementId,
                enabled: Color,
                neutral: Color = muted,
            ): Color =
                when {
                    id in previewConflicts -> ColorUtil.mix(surface, accent, DIMMED_ALPHA / MAX_COLOR_VALUE)
                    previewToggles[id] == false -> neutral
                    else -> enabled
                }

            // Dim only background tints on hover. Text and strokes must retain their contrast.
            private fun highlight(
                id: AccentElementId,
                alpha: Int,
            ): Color {
                val dimmed = highlightedElement != null && highlightedElement != id
                val strength = if (dimmed) DIMMED_ELEMENT_ALPHA.toDouble() else 1.0
                return ColorUtil.mix(surface, effect(id, marker, surface), alpha / MAX_COLOR_VALUE * strength)
            }

            private fun indicator(
                id: AccentElementId,
                track: Color,
                alpha: Int = MAX_COLOR_CHANNEL,
            ): Color {
                val fill = ColorUtil.alphaBlending(ColorUtil.toAlpha(accent, alpha), track)
                val visible = WcagForeground.contrastRatio(fill, track) >= WcagForeground.TextTarget.ICON.minRatio
                val thumb = if (visible) fill else readableInk(accent, track, text)
                return effect(id, thumb, ColorUtil.mix(track, text, LINE_TINT))
            }

            private fun paintTree(bounds: Rectangle) {
                rounded(bounds, surface)
                canvas.font = label.deriveFont(Font.BOLD)
                canvas.color = text
                val x = bounds.x + inset
                val row = bounds.height / FILE_ROWS
                val first = bounds.y + (row - metrics.height) / 2 + metrics.ascent
                canvas.drawString("Project", x, first)
                canvas.font = label
                val selected = ColorUtil.mix(surface, marker, SEARCH_HIGHLIGHT_ALPHA / MAX_COLOR_VALUE)
                rounded(Rectangle(bounds.x + gap, bounds.y + 2 * row, bounds.width - inset, row), selected, gap)
                FILE_NAMES.forEachIndexed { index, name ->
                    canvas.color = if (name == ACTIVE_TAB) readableInk(text, selected, text) else text
                    canvas.drawString(name, if (index == 0) x else x + inset, first + (index + 1) * row)
                }
            }

            private fun paintEditor(bounds: Rectangle) {
                rounded(bounds, surface)
                val top = bounds.y + layout.tabHeight
                val tabX = bounds.x + inset
                val tabY = top - (layout.tabHeight - metrics.height) / 2 - metrics.descent
                canvas.color = line
                canvas.drawLine(bounds.x, top, bounds.x + bounds.width - 1, top)
                val hexX = bounds.x + bounds.width - inset - metrics.stringWidth(previewAccentHex)
                canvas.font = label
                canvas.color = muted
                canvas.drawString(previewAccentHex, hexX, tabY)
                val tabWidth = metrics.stringWidth(ACTIVE_TAB)
                val next = tabX + tabWidth + inset
                val target = highlightedElement
                if (target == null || paintAnnotation(target, next, hexX, bounds)) {
                    canvas.font = label
                    canvas.color = text
                    canvas.drawString(ACTIVE_TAB, tabX, tabY)
                    canvas.color = marker
                    val mark = JBUI.scale(TAB_MARK)
                    canvas.fillRect(tabX, top - mark, tabWidth, mark)
                }
                if (target == null && next + metrics.stringWidth(OTHER_TAB) + gap <= hexX) {
                    canvas.color = muted
                    canvas.drawString(OTHER_TAB, next, tabY)
                }
                paintCode(bounds, top)
                val thumb = JBUI.scale(SCROLLBAR_WIDTH)
                canvas.color = indicator(AccentElementId.SCROLLBAR, surface, SCROLLBAR_ALPHA)
                val right = bounds.x + bounds.width - thumb - JBUI.scale(SCROLLBAR_PADDING)
                canvas.fillRoundRect(right, top + inset, thumb, JBUI.scale(SCROLL_THUMB_HEIGHT), thumb, thumb)
            }

            /** Use the spare tab space for the hover label, never the code it identifies. */
            private fun paintAnnotation(
                target: AccentElementId,
                next: Int,
                hexX: Int,
                bounds: Rectangle,
            ): Boolean {
                check(target.group != AccentGroup.CHROME) { "No editor preview for $target" }
                canvas.font = label.deriveFont(Font.BOLD)
                val font = canvas.fontMetrics
                val labelWidth = font.stringWidth(target.displayName) + JBUI.scale(LABEL_PADDING_H)
                val labelHeight = font.height + JBUI.scale(LABEL_PADDING_V)
                val keepTab = next + labelWidth + gap <= hexX
                val left = if (keepTab) next else bounds.x + inset
                val top = bounds.y + maxOf(JBUI.scale(LABEL_CLAMP_MARGIN), (layout.tabHeight - labelHeight) / 2)
                val badge = ColorUtil.mix(surface, accent, LABEL_ALPHA / MAX_COLOR_VALUE)
                rounded(Rectangle(left, top, labelWidth, labelHeight), badge, JBUI.scale(LABEL_ARC))
                canvas.color = WcagForeground.pickForeground(badge, WcagForeground.TextTarget.PRIMARY_TEXT)
                canvas.drawString(
                    target.displayName,
                    left + JBUI.scale(LABEL_TEXT_OFFSET_X),
                    top + font.ascent + JBUI.scale(LABEL_TEXT_OFFSET_Y),
                )
                return keepTab
            }

            private fun paintTokenBackground(
                bounds: Rectangle,
                id: AccentElementId,
                fill: Color,
                outlined: Boolean,
            ) {
                val arc = if (id == AccentElementId.INLAY_HINTS) gap else 0
                val enabled = active(id)
                rounded(bounds, fill, arc, outline = enabled && outlined)
                if (enabled && !outlined) {
                    val thickness = JBUI.scale(1)
                    canvas.color = marker
                    canvas.fillRect(bounds.x, bounds.y + bounds.height - thickness, bounds.width, thickness)
                }
            }

            private fun paintCode(
                bounds: Rectangle,
                top: Int,
            ) {
                canvas.font = code
                val font = canvas.fontMetrics
                val row = layout.lineHeight
                val base = top + (row - font.height) / 2 + font.ascent
                val gutter = bounds.x + inset
                val start = layout.codeX
                val caretId = AccentElementId.CARET_ROW
                val caret = highlight(caretId, CARET_ROW_ALPHA)
                canvas.color = caret
                val trackWidth = JBUI.scale(SCROLLBAR_WIDTH + SCROLLBAR_PADDING) + gap
                canvas.fillRect(bounds.x, top + row, bounds.width - trackWidth, row)
                val number = effect(caretId, ink)
                repeat(AccentPreviewLayout.CODE_LINES) { index ->
                    canvas.color = if (index == 1) readableInk(number, caret, text) else muted
                    canvas.drawString((FIRST_LINE + index).toString(), gutter, base + row * index)
                }
                var x = start
                var y = base

                fun token(
                    value: String,
                    color: Color = text,
                    background: Color = if (y == base + row) caret else surface,
                ) {
                    canvas.color = readableInk(color, background, text)
                    canvas.drawString(value, x, y)
                    x += font.stringWidth(value)
                }

                fun marked(
                    value: String,
                    id: AccentElementId,
                    tint: Int,
                    color: Color,
                ) {
                    val bracket = id == AccentElementId.BRACKET_MATCH
                    val outlined = bracket || id == AccentElementId.INLAY_HINTS
                    val pad = if (outlined) layout.markPadding else 0
                    val length = font.stringWidth(value) + 2 * pad
                    val box = Rectangle(x, y - font.ascent, length, font.height)
                    val fill = highlight(id, tint)
                    paintTokenBackground(box, id, fill, outlined)
                    if (bracket && active(id)) canvas.font = code.deriveFont(Font.BOLD)
                    x += pad
                    token(value, effect(id, color), fill)
                    x += pad
                    canvas.font = code
                }

                token("val ", KEYWORD)
                token(layout.codeToken("tone", "c"))
                x += layout.markPadding
                val hintInk = ColorUtil.mix(text, ink, INLAY_HINT_ALPHA / MAX_COLOR_VALUE)
                marked(": Color", AccentElementId.INLAY_HINTS, CARET_ROW_ALPHA, hintInk)
                token(" = ")
                token(layout.codeToken("theme.color", "hue"), METHOD)
                marked("(", AccentElementId.BRACKET_MATCH, BRACKET_ALPHA, ink)
                token("4", NUMBER)
                marked(")", AccentElementId.BRACKET_MATCH, BRACKET_ALPHA, ink)

                x = start
                y += row
                token("val ", KEYWORD)
                token(layout.codeToken("label = ", "s = "))
                token("\"Accent\"", STRING)
                if (active(caretId)) {
                    canvas.color = marker
                    canvas.fillRect(x, y - font.ascent, JBUI.scale(2), font.height)
                }

                x = start
                y += row
                token("val ", KEYWORD)
                token(layout.codeToken("html = ", "t = "))
                token("\"", STRING)
                marked("<b>", AccentElementId.MATCHING_TAG, TAG_HIGHLIGHT_ALPHA, STRING)
                token(layout.codeToken($$"$label", $$"$s"), TYPE)
                marked("</b>", AccentElementId.MATCHING_TAG, TAG_HIGHLIGHT_ALPHA, STRING)
                token("\"", STRING)

                x = start
                y += row
                marked("preview", AccentElementId.SEARCH_RESULTS, SEARCH_HIGHLIGHT_ALPHA, METHOD)
                token(layout.codeToken("(tone, html)", "(c, t)"))
            }

            private fun paintControls(bounds: Rectangle) {
                rounded(bounds, surface)
                canvas.font = label
                val side = JBUI.scale(AccentPreviewLayout.CHECKBOX_SIZE)
                val start = bounds.x + inset
                val end = bounds.x + bounds.width - inset
                val pitch = if (layout.stacked) 0 else bounds.height / CONTROL_ROWS
                val middle = if (layout.stacked) bounds.y + bounds.height / 2 else bounds.y + pitch / 2
                val baseline = middle + (metrics.ascent - metrics.descent) / 2
                val boxY = middle - side / 2
                rounded(Rectangle(start, boxY, side, side), accent, gap, outline = needsOutline)
                val arm = side / CHECK_DIVISOR
                canvas.color = onAccent
                canvas.drawLine(start + arm, middle, start + 2 * arm, middle + arm)
                canvas.drawLine(start + 2 * arm, middle + arm, start + side - arm, middle - arm)
                val buttonWidth = metrics.stringWidth("Button") + 2 * inset
                val buttonX = if (layout.stacked) end - buttonWidth else start
                val linkWidth = metrics.stringWidth("Link")
                val checkLabel = start + side + gap
                val checkEnd = checkLabel + metrics.stringWidth("Checkbox")
                val showLabel = !layout.stacked || checkEnd + linkWidth + TRAY_SPACES * inset < buttonX
                canvas.color = text
                if (showLabel) canvas.drawString("Checkbox", checkLabel, baseline)
                val afterCheck = if (showLabel) checkEnd else checkLabel
                val linkX = if (layout.stacked) afterCheck + inset else start
                val linkY = baseline + pitch
                canvas.color = readableInk(effect(AccentElementId.LINKS, ink), surface, text)
                canvas.drawString("Link", linkX, linkY)
                if (active(AccentElementId.LINKS)) {
                    val underline = linkY + JBUI.scale(LINK_UNDERLINE_OFFSET)
                    canvas.fillRect(linkX, underline, linkWidth, JBUI.scale(LINK_UNDERLINE_HEIGHT))
                }
                val trackX = if (layout.stacked) linkX + linkWidth + inset else start
                val track = if (layout.stacked) buttonX - trackX - inset else end - start
                val bar = JBUI.scale(PROGRESS_HEIGHT)
                val trackY = middle + 2 * pitch - bar / 2
                canvas.color = line
                canvas.fillRoundRect(trackX, trackY, track, bar, bar, bar)
                canvas.color = indicator(AccentElementId.PROGRESS_BAR, line)
                canvas.fillRoundRect(trackX, trackY, (track * PROGRESS_WIDTH_FRACTION).toInt(), bar, bar, bar)
                val buttonY = middle + (CONTROL_ROWS - 1) * pitch
                val buttonHeight = metrics.height + 2 * gap
                val button = Rectangle(buttonX, buttonY - buttonHeight / 2, buttonWidth, buttonHeight)
                rounded(button, accent, gap, outline = needsOutline)
                canvas.color = onAccent
                canvas.drawString("Button", buttonX + inset, baseline + (CONTROL_ROWS - 1) * pitch)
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
            if (WcagForeground.contrastRatio(tinted, background) >= target.minRatio) return tinted
            if (WcagForeground.contrastRatio(text, background) >= target.minRatio) return text
            return WcagForeground.pickForeground(background, target)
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
        const val PANEL_HEIGHT = 146
        private const val EDITOR_ARC = 14
        private const val CODE_SIZE = 12
        private const val OUTER_ARC = 20
        private const val FILE_ROWS = 5
        private const val FIRST_LINE = 12
        private const val CONTROL_ROWS = 4
        private const val CHECK_DIVISOR = 4
        private const val TRAY_SPACES = 4
        private val KEYWORD = JBColor(0xA44300, 0xFFA659)
        private val METHOD = JBColor(0x895000, 0xFFD580)
        private val TYPE = JBColor(0x006099, 0x73D0FF)
        private val STRING = JBColor(0x416000, 0xD5FF80)
        private val NUMBER = JBColor(0x763E96, 0xDFBFFF)
        private const val ACTIVE_TAB = "Palette.kt"
        private const val OTHER_TAB = "theme.json"
        private val FILE_NAMES = listOf("theme", ACTIVE_TAB, "Accent.kt", OTHER_TAB)
        private const val LINE_TINT = 0.12
        private const val MUTED_TINT = 0.24
        private const val READABLE_TINT = 0.62

        // Tab dimensions
        const val TAB_HEIGHT = 32
        private const val TAB_MARK = 2

        // Scrollbar
        const val SCROLLBAR_WIDTH = 5

        // Progress
        const val PROGRESS_HEIGHT = 4

        // Line layout
        const val CODE_INDENT = 12

        // Alpha values
        const val DIMMED_ALPHA = 77
        const val CARET_ROW_ALPHA = 30
        const val SEARCH_HIGHLIGHT_ALPHA = 60
        const val BRACKET_ALPHA = 30
        const val SCROLLBAR_ALPHA = 160

        // Scrollbar geometry
        const val SCROLLBAR_PADDING = 1
        const val SCROLL_THUMB_HEIGHT = 36

        // Matching tag highlight
        const val TAG_HIGHLIGHT_ALPHA = 48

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

        // Glow arc
        const val GLOW_ARC_RADIUS = 8

        // Color conversion
        const val MAX_COLOR_VALUE = 255.0

        // RGB channel shifts
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8

        // Fallback colors
        const val FALLBACK_RED = 0xFF
        const val FALLBACK_GREEN = 0xCC
        const val FALLBACK_BLUE = 0x66

        // Editor background factor
        const val DARKEN_FACTOR = 0.15f

        // Element alpha
        const val DIMMED_ELEMENT_ALPHA = 0.25f

        // Stroke
        const val LINK_UNDERLINE_OFFSET = 1
        const val LINK_UNDERLINE_HEIGHT = 1

        // Progress width
        const val PROGRESS_WIDTH_FRACTION = 0.6

        // Max color channel for darkening
        const val MAX_COLOR_CHANNEL = 255
    }
}
