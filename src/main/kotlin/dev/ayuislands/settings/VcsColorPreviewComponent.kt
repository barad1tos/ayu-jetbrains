package dev.ayuislands.settings

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.vcs.VcsColorBlender
import dev.ayuislands.vcs.VcsColorCategory
import dev.ayuislands.vcs.VcsColorPalette
import dev.ayuislands.vcs.VcsColorPreset
import dev.ayuislands.vcs.VcsIntensity
import dev.ayuislands.vcs.VcsWriteMode
import org.jetbrains.annotations.TestOnly
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import javax.swing.JComponent
import javax.swing.plaf.basic.BasicGraphicsUtils

internal data class VcsPreviewIntensities(
    val diffViewer: Int = VcsColorPreset.AMBIENT_SLIDER,
    val projectView: Int = VcsColorPreset.AMBIENT_SLIDER,
    val editorGutter: Int = VcsColorPreset.AMBIENT_SLIDER,
    val conflictMarkers: Int = VcsColorPreset.AMBIENT_SLIDER,
    val blameGutter: Int = VcsColorPreset.AMBIENT_SLIDER,
) {
    fun valueFor(category: VcsColorCategory): Int =
        when (category) {
            VcsColorCategory.DIFF_VIEWER -> diffViewer
            VcsColorCategory.PROJECT_VIEW_FILE_STATUS -> projectView
            VcsColorCategory.EDITOR_GUTTER -> editorGutter
            VcsColorCategory.CONFLICT_MARKERS -> conflictMarkers
            VcsColorCategory.BLAME_GUTTER -> blameGutter
            else -> VcsColorPreset.AMBIENT_SLIDER
        }.coerceIn(VcsIntensity.MIN, VcsIntensity.MAX)
}

/** Unified visual preview for every VCS color category exposed by the VCS settings tab. */
internal class VcsColorPreviewComponent(
    private var variant: AyuVariant,
    private var intensities: VcsPreviewIntensities? = VcsPreviewIntensities(),
) : JComponent() {
    init {
        isOpaque = false
        toolTipText = "VCS color preview"
    }

    /** Omit the customization intensities to render the original theme palette. */
    fun updatePreview(
        variant: AyuVariant,
        intensities: VcsPreviewIntensities?,
    ) {
        this.variant = variant
        this.intensities = intensities
        revalidate()
        repaint()
    }

    override fun getPreferredSize(): Dimension = Dimension(JBUI.scale(PREVIEW_WIDTH), JBUI.scale(PREVIEW_HEIGHT))

    override fun getMinimumSize(): Dimension = Dimension(JBUI.scale(MIN_PREVIEW_WIDTH), JBUI.scale(PREVIEW_HEIGHT))

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val g2 = graphics.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            PreviewChromePainter.paintOuterPanel(g2, width, height, editorSurface())

            with(PreviewChromePainter.layout(width, height)) {
                if (projectWidth == 0) {
                    val header = JBUI.scale(STATUS_HEADER_HEIGHT)
                    paintStatusHeader(g2, padding, editorWidth)
                    paintEditorPanel(g2, editorX, padding + header, editorWidth, contentHeight - header)
                } else {
                    paintProjectPanel(g2, padding, padding, projectWidth, contentHeight)
                    paintEditorPanel(g2, editorX, padding, editorWidth, contentHeight)
                }
            }
        } finally {
            g2.dispose()
        }
    }

    private fun paintStatusHeader(
        g2: Graphics2D,
        padding: Int,
        span: Int,
    ) {
        g2.font = JBUI.Fonts.smallFont()
        val metrics = g2.fontMetrics
        val baseline = padding + metrics.ascent
        val textInset = JBUI.scale(STATUS_TEXT_INSET)
        val markerY = padding + JBUI.scale(STATUS_MARKER_Y)
        val widths = PROJECT_ROWS.map { metrics.stringWidth(it.compactText) }
        val remaining = span - textInset * PROJECT_ROWS.size - widths.sum()
        val gap = maxOf(JBUI.scale(STATUS_GAP), remaining / PROJECT_ROWS.lastIndex)
        val fits = remaining >= gap * PROJECT_ROWS.lastIndex
        val fallbackWidth = ((span - gap * PROJECT_ROWS.lastIndex) / PROJECT_ROWS.size - textInset).coerceAtLeast(0)
        var left = padding

        fun fit(label: String): String =
            if (fits) label else BasicGraphicsUtils.getClippedString(this, metrics, label, fallbackWidth)

        for (index in PROJECT_ROWS.indices) {
            val labelX = left + textInset
            with(PROJECT_ROWS[index]) {
                g2.color = projectColor(keyName)
                PreviewChromePainter.paintMarker(g2, left, markerY, PreviewChromeMarkerShape.SQUARE)
                g2.drawString(fit(compactText), labelX, baseline)
            }
            left = labelX + (if (fits) widths[index] else fallbackWidth) + gap
        }
    }

    private fun paintProjectPanel(
        g2: Graphics2D,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) {
        PreviewChromePainter.paintProjectPanel(
            owner = this,
            g2 = g2,
            panel =
                PreviewChromeProjectPanel(
                    bounds = Rectangle(x, y, width, height),
                    surface = panelSurface(),
                    rows = projectRows(),
                    markerShape = PreviewChromeMarkerShape.SQUARE,
                ),
        )
    }

    private fun paintEditorPanel(
        g2: Graphics2D,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) {
        PreviewChromePainter.paintPanelFrame(g2, Rectangle(x, y, width, height), editorSurface())

        val gutterWidth = JBUI.scale(GUTTER_WIDTH)
        val blameWidth = JBUI.scale(BLAME_WIDTH).coerceAtMost(width / BLAME_MAX_WIDTH_DIVISOR)
        val geometry =
            EditorGeometry(
                gutterX = x,
                codeX = x + gutterWidth,
                codeWidth = (width - gutterWidth - blameWidth).coerceAtLeast(1),
                blameX = x + width - blameWidth,
            )

        g2.color = panelSurface()
        g2.fillRect(x + 1, y + 1, gutterWidth - 1, height - 2)
        g2.font = JBUI.Fonts.smallFont()
        val available = height - JBUI.scale(CODE_BOTTOM_PADDING)
        val rowHeight = (available / CODE_ROWS.size).coerceIn(1, JBUI.scale(CODE_ROW_HEIGHT))
        var rowY = y + (available - CODE_ROWS.size * rowHeight).coerceIn(1, JBUI.scale(CODE_TOP_PADDING))
        paintBlameGutter(g2, Rectangle(geometry.blameX, y + 1, blameWidth - 1, height - 2), rowY, rowHeight)
        for (row in CODE_ROWS) {
            paintCodeRow(g2, row, geometry, rowY, rowHeight)
            rowY += rowHeight
        }
    }

    private fun projectRows(): List<PreviewChromeProjectRow> =
        PROJECT_ROWS.map { with(it) { PreviewChromeProjectRow(projectColor(keyName), text, compactText) } }

    private fun projectColor(key: String): Color =
        previewColor(VcsColorCategory.PROJECT_VIEW_FILE_STATUS, key, VcsWriteMode.COLOR_KEY)

    private fun paintBlameGutter(
        g2: Graphics2D,
        bounds: Rectangle,
        firstRowY: Int,
        rowHeight: Int,
    ) {
        val previousClip = g2.clip
        g2.clip(bounds)
        try {
            var rowY = firstRowY
            for (index in BLAME_ROWS.indices) {
                g2.color =
                    BLAME_ROWS[index].backgroundKey?.let { key ->
                        previewColor(VcsColorCategory.BLAME_GUTTER, key, VcsWriteMode.COLOR_KEY)
                    } ?: panelSurface()
                g2.fillRect(bounds.x, rowY, bounds.width, rowHeight)
                val textKey = BLAME_ROWS[index].textKey
                g2.color = previewColor(VcsColorCategory.BLAME_GUTTER, textKey, VcsWriteMode.COLOR_KEY)
                val baseline = rowY + (rowHeight - g2.fontMetrics.height) / 2 + g2.fontMetrics.ascent
                g2.drawString(BLAME_ROWS[index].text, bounds.x + JBUI.scale(BLAME_TEXT_X), baseline)
                rowY += rowHeight
            }
            val bottomY = bounds.y + bounds.height
            if (rowY < bottomY) {
                g2.color = panelSurface()
                g2.fillRect(bounds.x, rowY, bounds.width, bottomY - rowY)
            }
        } finally {
            g2.clip = previousClip
        }
    }

    private fun paintCodeRow(
        g2: Graphics2D,
        row: PreviewRow,
        geometry: EditorGeometry,
        y: Int,
        height: Int,
    ) {
        val stripeWidth = JBUI.scale(STRIPE_WIDTH)
        val stripeGap = JBUI.scale(STRIPE_GAP)
        val rowBackground =
            row.keyName?.let {
                compositeOverSurface(previewColor(row.category, it, VcsWriteMode.TEXT_ATTR_BG), editorSurface())
            }
                ?: editorSurface()

        val highlightWidth =
            if (row.category == VcsColorCategory.CONFLICT_MARKERS) {
                minOf(geometry.codeWidth, stripeWidth + 2 * stripeGap + g2.fontMetrics.stringWidth(row.text))
            } else {
                geometry.codeWidth
            }
        g2.color = rowBackground
        g2.fillRect(geometry.codeX, y, highlightWidth, height)
        if (row.keyName != null) {
            g2.color = previewColor(row.category, row.keyName, VcsWriteMode.COLOR_KEY)
            g2.fillRect(geometry.codeX, y, stripeWidth, height)
        }
        if (row.hasGutterMarker) {
            g2.color = previewColor(VcsColorCategory.EDITOR_GUTTER, "MODIFIED_LINES_COLOR", VcsWriteMode.COLOR_KEY)
            g2.fillRect(
                geometry.gutterX + JBUI.scale(GUTTER_MARKER_X),
                y + JBUI.scale(GUTTER_MARKER_Y),
                JBUI.scale(GUTTER_MARKER_WIDTH),
                height - JBUI.scale(GUTTER_MARKER_INSET),
            )
        }

        g2.color = UIUtil.getContextHelpForeground()
        val baseline = y + (height - g2.fontMetrics.height) / 2 + g2.fontMetrics.ascent
        g2.drawString(row.lineNumber, geometry.gutterX + JBUI.scale(LINE_NUMBER_X), baseline)
        val previousClip = g2.clip
        g2.clipRect(geometry.codeX, y, geometry.codeWidth, height)
        try {
            g2.color = UIUtil.getLabelForeground()
            g2.drawString(row.text, geometry.codeX + stripeWidth + stripeGap, baseline)
        } finally {
            g2.clip = previousClip
        }
        g2.color = JBColor.border()
        g2.drawLine(geometry.blameX, y, geometry.blameX, y + height)
    }

    private fun previewColor(
        category: VcsColorCategory,
        keyName: String,
        mode: VcsWriteMode,
    ): Color {
        val entry =
            VcsColorPalette.entriesFor(category).first {
                it.keyName == keyName && it.mode == mode
            }
        val intensity = intensities?.valueFor(category) ?: return entry.stockFor(variant)
        return with(VcsColorPalette.endpoints(entry, variant)) {
            VcsColorBlender.blend(first, second, VcsIntensity.of(intensity))
        }
    }

    private fun editorSurface(): Color =
        when (variant) {
            AyuVariant.DARK -> DARK_SURFACE
            AyuVariant.MIRAGE -> MIRAGE_SURFACE
            AyuVariant.LIGHT -> LIGHT_SURFACE
        }

    private fun panelSurface(): Color =
        when (variant) {
            AyuVariant.DARK -> DARK_PANEL_SURFACE
            AyuVariant.MIRAGE -> MIRAGE_PANEL_SURFACE
            AyuVariant.LIGHT -> LIGHT_PANEL_SURFACE
        }

    private fun compositeOverSurface(
        foreground: Color,
        surface: Color,
    ): Color {
        val alpha = foreground.alpha / CHANNEL_MAX.toDouble()
        return ColorUtil.toAlpha(ColorUtil.mix(surface, foreground, alpha), CHANNEL_MAX)
    }

    @TestOnly
    internal fun colorForTest(
        category: VcsColorCategory,
        keyName: String,
        mode: VcsWriteMode,
    ): Color = previewColor(category, keyName, mode)

    @TestOnly
    internal fun intensityForTest(category: VcsColorCategory): Int? = intensities?.valueFor(category)

    @TestOnly
    internal fun blameRowKeysForTest(): List<Pair<String?, String>> =
        BLAME_ROWS.map { with(it) { backgroundKey to textKey } }

    private data class PreviewRow(
        val lineNumber: String,
        val category: VcsColorCategory,
        val keyName: String?,
        val text: String,
        val hasGutterMarker: Boolean = false,
    )

    private data class EditorGeometry(
        val gutterX: Int,
        val codeX: Int,
        val codeWidth: Int,
        val blameX: Int,
    )

    private data class ProjectRow(
        val keyName: String,
        val text: String,
        val compactText: String = text,
    )

    private data class BlameRow(
        val backgroundKey: String?,
        val textKey: String,
        val text: String,
    )

    private companion object {
        private const val PREVIEW_WIDTH = 560
        private const val MIN_PREVIEW_WIDTH = 320
        private const val PREVIEW_HEIGHT = 154
        private const val GUTTER_WIDTH = 34
        private const val BLAME_WIDTH = 94
        private const val BLAME_MAX_WIDTH_DIVISOR = 3
        private const val STATUS_HEADER_HEIGHT = 20
        private const val STATUS_TEXT_INSET = 12
        private const val STATUS_MARKER_Y = 3
        private const val STATUS_GAP = 3
        private const val CODE_TOP_PADDING = 12
        private const val CODE_BOTTOM_PADDING = 2
        private const val CODE_ROW_HEIGHT = 20
        private const val LINE_NUMBER_X = 9
        private const val BLAME_TEXT_X = 8
        private const val GUTTER_MARKER_X = 27
        private const val GUTTER_MARKER_Y = 3
        private const val GUTTER_MARKER_WIDTH = 3
        private const val GUTTER_MARKER_INSET = 6
        private const val STRIPE_WIDTH = 4
        private const val STRIPE_GAP = 8
        private const val GIT_MARKER_LENGTH = 7
        private const val CHANNEL_MAX = 255

        private fun fixedColor(rgb: Int): JBColor = JBColor(rgb, rgb)

        private val DARK_SURFACE = fixedColor(0x0D1017)
        private val MIRAGE_SURFACE = fixedColor(0x1F2430)
        private val LIGHT_SURFACE = fixedColor(0xFAFAFA)
        private val DARK_PANEL_SURFACE = fixedColor(0x141923)
        private val MIRAGE_PANEL_SURFACE = fixedColor(0x252B38)
        private val LIGHT_PANEL_SURFACE = fixedColor(0xEFF2F5)

        private val PROJECT_ROWS =
            listOf(
                ProjectRow("FILESTATUS_MODIFIED", "PresetPreview.kt", "Preview.kt"),
                ProjectRow("FILESTATUS_ADDED", "VcsColors.xml", "Colors.xml"),
                ProjectRow("FILESTATUS_DELETED", "old-palette.icls", "old.icls"),
                ProjectRow("FILESTATUS_IDEA_FILESTATUS_IGNORED", "build/"),
            )

        private val CONFLICT_HEADER = "<".repeat(GIT_MARKER_LENGTH) + " HEAD"
        private val CODE_ROWS =
            listOf(
                PreviewRow("12", VcsColorCategory.DIFF_VIEWER, "DIFF_MODIFIED", "fun renderPreset() {", true),
                PreviewRow("13", VcsColorCategory.DIFF_VIEWER, "DIFF_DELETED", "- val tone = previous"),
                PreviewRow("14", VcsColorCategory.DIFF_VIEWER, "DIFF_INSERTED", "+ val tone = selected"),
                PreviewRow("15", VcsColorCategory.DIFF_VIEWER, null, "  val color = tone.rgb"),
                PreviewRow("16", VcsColorCategory.CONFLICT_MARKERS, "DIFF_CONFLICT", CONFLICT_HEADER, true),
                PreviewRow("17", VcsColorCategory.DIFF_VIEWER, null, "  return color"),
            )

        private val BLAME_ROWS =
            listOf(
                BlameRow("VCS_ANNOTATIONS_COLOR_1", "ANNOTATIONS_LAST_COMMIT_COLOR", "a91f 1m"),
                BlameRow("VCS_ANNOTATIONS_COLOR_2", "ANNOTATIONS_COLOR", "8d42 2h"),
                BlameRow("VCS_ANNOTATIONS_COLOR_3", "ANNOTATIONS_COLOR", "54ca 1d"),
                BlameRow("VCS_ANNOTATIONS_COLOR_4", "ANNOTATIONS_COLOR", "21bf 4d"),
                BlameRow("VCS_ANNOTATIONS_COLOR_5", "ANNOTATIONS_COLOR", "main"),
                BlameRow(null, "ANNOTATIONS_COLOR", "HEAD"),
            )
    }
}
