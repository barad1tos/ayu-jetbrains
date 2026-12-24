package dev.ayuislands.settings

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.vcs.VcsColorBlender
import dev.ayuislands.vcs.VcsColorCategory
import dev.ayuislands.vcs.VcsColorPalette
import dev.ayuislands.vcs.VcsColorPreset
import dev.ayuislands.vcs.VcsIntensity
import dev.ayuislands.vcs.VcsWriteMode
import java.awt.Color
import java.awt.Dimension
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class VcsColorPreviewComponentTest {
    @Test
    fun `preview exposes compact minimum width and still paints core regions when narrowed`() {
        val component = VcsColorPreviewComponent(AyuVariant.DARK)
        val minimumSize = component.minimumSize

        assertTrue(
            minimumSize.width < component.preferredSize.width,
            "Preview minimum width must be below its natural width so Settings can shrink the tab content",
        )
        assertTrue(
            minimumSize.width <= component.preferredSize.width * MAX_MINIMUM_WIDTH_RATIO_NUMERATOR /
                MAX_MINIMUM_WIDTH_RATIO_DENOMINATOR,
            "Preview minimum width must stay compact enough to relieve horizontal pressure in narrow Settings windows",
        )

        val image = render(component, minimumSize)
        assertColorEquals(
            component.colorForTest(VcsColorCategory.CONFLICT_MARKERS, "DIFF_CONFLICT", VcsWriteMode.COLOR_KEY),
            image.colorAt(NARROW_DIFF_STRIPE_X, NARROW_CONFLICT_Y),
            "narrow conflict marker stripe",
        )
        assertColorEquals(
            component.colorForTest(VcsColorCategory.BLAME_GUTTER, "VCS_ANNOTATIONS_COLOR_5", VcsWriteMode.COLOR_KEY),
            image.colorAt(NARROW_BLAME_BACKGROUND_X, NARROW_CONFLICT_Y),
            "narrow blame gutter stays separated from code text",
        )
    }

    @Test
    fun `narrow and medium previews retain full diff rows blame colors and ordered status markers`() {
        val component = VcsColorPreviewComponent(AyuVariant.DARK)
        val original = render(component)
        val originalBlame = original.width - PANEL_PADDING - BLAME_WIDTH
        // The last pixel belongs to the rounded frame, outside the annotation clip.
        val annotationWidth = BLAME_WIDTH - 1
        for (width in listOf(472, 355, 320, 471, 472, original.width)) {
            val image = render(component, Dimension(width, original.height))
            val stacked = width < 472
            val editorX = if (stacked) PANEL_PADDING else PreviewChromePainter.layout(width, original.height).editorX
            val stripeX = editorX + GUTTER_WIDTH
            val blameX = width - PANEL_PADDING - BLAME_WIDTH
            val codeWidth = minOf(blameX - stripeX, originalBlame - CODE_X)
            assertTrue(codeWidth >= 160, "Insufficient diff width at $width px")
            if (stacked) {
                assertStatusHeader(original, image)
            } else {
                assertContentEquals(original.band(21, 7), image.band(21, 7), "File status markers at $width px")
            }
            for (row in 0..5) {
                val height = if (stacked) 18 else 20
                val sourceY = CODE_TOP + row * 20 + (20 - height) / 2
                val targetY = if (stacked) 34 + row * height else sourceY
                assertContentEquals(
                    original.band(originalBlame, annotationWidth, sourceY, height),
                    image.band(blameX, annotationWidth, targetY, height),
                    "Blame row $row at $width px",
                )
                assertContentEquals(
                    original.band(CODE_X, codeWidth, sourceY, height),
                    image.band(stripeX, codeWidth, targetY, height),
                    "Diff row $row at $width px",
                )
            }
            // Only trailing background pixels may disappear when the code column shrinks.
            for (y in CODE_TOP until CODE_TOP + CODE_HEIGHT) {
                val background = original.getRGB(originalBlame - 1, y)
                assertTrue((CODE_X + codeWidth until originalBlame).all { original.getRGB(it, y) == background })
            }
        }
    }

    @Test
    fun `a conflict highlights just the Git marker while a deletion fills the row`() {
        val component = VcsColorPreviewComponent(AyuVariant.DARK)
        val image = render(component)
        val surface = image.colorAt(DIFF_BODY_X, UNCHANGED_ROW_Y)
        val conflict =
            component.colorForTest(VcsColorCategory.CONFLICT_MARKERS, "DIFF_CONFLICT", VcsWriteMode.TEXT_ATTR_BG)
        val fill = compositeOverSurface(conflict, surface)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            graphics.font = JBUI.Fonts.smallFont()
            val metrics = graphics.fontMetrics
            val marker = "<".repeat(7) + " HEAD"
            val x = CODE_X + 12
            val y = CODE_TOP + 4 * 20
            val width = metrics.stringWidth(marker)
            val actual = image.band(x, width, y, 20)
            assertColorEquals(fill, image.colorAt(x - 1, CONFLICT_ROW_Y), "conflict backdrop")
            assertColorEquals(surface, image.colorAt(x + width + 9, CONFLICT_ROW_Y), "end of conflict highlight")
            assertNotEquals(surface, image.colorAt(DIFF_BODY_X, DELETED_ROW_Y))
            graphics.color = fill
            graphics.fillRect(x, y, width, 20)
            graphics.color = UIUtil.getLabelForeground()
            graphics.drawString(marker, x, y + (20 - metrics.height) / 2 + metrics.ascent)
            assertContentEquals(image.band(x, width, y, 20), actual, "Git conflict marker")
        } finally {
            graphics.dispose()
        }
    }

    @Test
    fun `paintComponent renders every preview region and clamps blame gutter`() {
        val component = VcsColorPreviewComponent(AyuVariant.DARK)
        val image = render(component)
        val editorSurface = image.colorAt(DIFF_BODY_X, UNCHANGED_ROW_Y)

        assertColorEquals(
            component.colorForTest(
                VcsColorCategory.PROJECT_VIEW_FILE_STATUS,
                "FILESTATUS_MODIFIED",
                VcsWriteMode.COLOR_KEY,
            ),
            image.colorAt(PROJECT_DOT_X, PROJECT_DOT_Y),
            "project status dot",
        )
        assertColorEquals(
            component.colorForTest(VcsColorCategory.DIFF_VIEWER, "DIFF_MODIFIED", VcsWriteMode.COLOR_KEY),
            image.colorAt(DIFF_STRIPE_X, FIRST_CODE_ROW_Y),
            "diff stripe",
        )
        assertColorEquals(
            component.colorForTest(VcsColorCategory.EDITOR_GUTTER, "MODIFIED_LINES_COLOR", VcsWriteMode.COLOR_KEY),
            image.colorAt(GUTTER_MARKER_X, FIRST_CODE_ROW_Y),
            "editor gutter marker",
        )
        assertColorEquals(
            component.colorForTest(VcsColorCategory.CONFLICT_MARKERS, "DIFF_CONFLICT", VcsWriteMode.COLOR_KEY),
            image.colorAt(DIFF_STRIPE_X, CONFLICT_ROW_Y),
            "conflict marker stripe",
        )
        for (row in ROW_BODY_CASES) {
            with(row) {
                assertColorEquals(
                    compositeOverSurface(
                        component.colorForTest(category, keyName, VcsWriteMode.TEXT_ATTR_BG),
                        editorSurface,
                    ),
                    image.colorAt(DIFF_BODY_X, y),
                    "$keyName row body",
                )
            }
        }
        assertColorEquals(
            component.colorForTest(VcsColorCategory.BLAME_GUTTER, "VCS_ANNOTATIONS_COLOR_1", VcsWriteMode.COLOR_KEY),
            image.colorAt(BLAME_BACKGROUND_X, FIRST_BLAME_ROW_Y),
            "blame age-ramp background",
        )

        assertNotEquals(
            component.colorForTest(VcsColorCategory.BLAME_GUTTER, "ANNOTATIONS_COLOR", VcsWriteMode.COLOR_KEY).rgb,
            image.colorAt(BLAME_BACKGROUND_X, LAST_BLAME_ROW_Y).rgb,
            "ANNOTATIONS_COLOR is text color, not a blame background band",
        )
        assertColorEquals(
            image.colorAt(OUTER_SURFACE_X, BOTTOM_PADDING_Y),
            image.colorAt(BLAME_BACKGROUND_X, BOTTOM_PADDING_Y),
            "blame gutter bottom padding",
        )
    }

    @Test
    fun `paintComponent follows updatePreview intensity changes`() {
        val component =
            VcsColorPreviewComponent(
                AyuVariant.DARK,
                VcsPreviewIntensities(diffViewer = VcsColorPreset.WHISPER_SLIDER),
            )
        val before = render(component).colorAt(DIFF_STRIPE_X, FIRST_CODE_ROW_Y)

        component.updatePreview(
            AyuVariant.DARK,
            VcsPreviewIntensities(diffViewer = VcsColorPreset.CYBERPUNK_SLIDER),
        )

        val after = render(component).colorAt(DIFF_STRIPE_X, FIRST_CODE_ROW_Y)
        assertNotEquals(before.rgb, after.rgb, "Painted Diff stripe must follow preview intensity changes")
        assertColorEquals(
            component.colorForTest(VcsColorCategory.DIFF_VIEWER, "DIFF_MODIFIED", VcsWriteMode.COLOR_KEY),
            after,
            "updated Diff stripe",
        )
    }

    @Test
    fun `blame preview keeps age ramp backgrounds separate from annotation text colors`() {
        val component = VcsColorPreviewComponent(AyuVariant.DARK)

        assertEquals(
            listOf(
                "VCS_ANNOTATIONS_COLOR_1" to "ANNOTATIONS_LAST_COMMIT_COLOR",
                "VCS_ANNOTATIONS_COLOR_2" to "ANNOTATIONS_COLOR",
                "VCS_ANNOTATIONS_COLOR_3" to "ANNOTATIONS_COLOR",
                "VCS_ANNOTATIONS_COLOR_4" to "ANNOTATIONS_COLOR",
                "VCS_ANNOTATIONS_COLOR_5" to "ANNOTATIONS_COLOR",
                null to "ANNOTATIONS_COLOR",
            ),
            component.blameRowKeysForTest(),
        )
    }

    @Test
    fun `preview uses blended palette colors for every visible VCS category`() {
        val intensities =
            VcsPreviewIntensities(
                diffViewer = VcsColorPreset.CYBERPUNK_SLIDER,
                projectView = VcsColorPreset.WHISPER_SLIDER,
                editorGutter = VcsColorPreset.NEON_SLIDER,
                conflictMarkers = 42,
                blameGutter = VcsColorPreset.AMBIENT_SLIDER,
            )
        val component = VcsColorPreviewComponent(AyuVariant.DARK, intensities)

        for (previewCase in PREVIEW_CASES) {
            assertColorEquals(
                blendedColor(previewCase, intensities.valueFor(previewCase.category)),
                component.colorForTest(previewCase.category, previewCase.keyName, previewCase.mode),
                previewCase.keyName,
            )
        }
    }

    @Test
    fun `row backgrounds use text attribute entries instead of color key swatches`() {
        val component =
            VcsColorPreviewComponent(
                AyuVariant.DARK,
                VcsPreviewIntensities(diffViewer = VcsColorPreset.CYBERPUNK_SLIDER),
            )

        for (keyName in DIFF_KEYS) {
            val actual = component.colorForTest(VcsColorCategory.DIFF_VIEWER, keyName, VcsWriteMode.TEXT_ATTR_BG)
            val expectedBackground =
                blendedColor(
                    PreviewCase(VcsColorCategory.DIFF_VIEWER, keyName, VcsWriteMode.TEXT_ATTR_BG),
                    VcsColorPreset.CYBERPUNK_SLIDER,
                )
            val colorKeySwatch =
                blendedColor(
                    PreviewCase(VcsColorCategory.DIFF_VIEWER, keyName, VcsWriteMode.COLOR_KEY),
                    VcsColorPreset.CYBERPUNK_SLIDER,
                )

            assertColorEquals(expectedBackground, actual, "$keyName preview row background")
            assertNotEquals(
                colorKeySwatch.rgb,
                actual.rgb,
                "$keyName preview row background must not reuse the ColorKey swatch color",
            )
        }
    }

    @Test
    fun `updatePreview refreshes non Diff category intensities`() {
        val component =
            VcsColorPreviewComponent(
                AyuVariant.DARK,
                VcsPreviewIntensities(conflictMarkers = VcsColorPreset.WHISPER_SLIDER),
            )
        val before = component.colorForTest(VcsColorCategory.CONFLICT_MARKERS, "DIFF_CONFLICT", VcsWriteMode.COLOR_KEY)

        component.updatePreview(
            AyuVariant.DARK,
            VcsPreviewIntensities(conflictMarkers = VcsColorPreset.CYBERPUNK_SLIDER),
        )

        val after = component.colorForTest(VcsColorCategory.CONFLICT_MARKERS, "DIFF_CONFLICT", VcsWriteMode.COLOR_KEY)
        assertEquals(VcsColorPreset.CYBERPUNK_SLIDER, component.intensityForTest(VcsColorCategory.CONFLICT_MARKERS))
        assertNotEquals(before.rgb, after.rgb, "Conflict preview color should follow Merge preset changes")
    }

    private fun blendedColor(
        previewCase: PreviewCase,
        intensity: Int,
    ): Color {
        val entry =
            VcsColorPalette.entriesFor(previewCase.category).first {
                it.keyName == previewCase.keyName && it.mode == previewCase.mode
            }
        return with(VcsColorPalette.endpoints(entry, AyuVariant.DARK)) {
            VcsColorBlender.blend(first, second, VcsIntensity.of(intensity))
        }
    }

    private fun compositeOverSurface(
        color: Color,
        surface: Color,
    ): Color {
        val alpha = color.alpha / CHANNEL_MAX.toDouble()
        val inverseAlpha = 1.0 - alpha
        val red = blendChannel(color.red, surface.red, alpha, inverseAlpha)
        val green = blendChannel(color.green, surface.green, alpha, inverseAlpha)
        val blue = blendChannel(color.blue, surface.blue, alpha, inverseAlpha)
        return Color(red, green, blue, CHANNEL_MAX)
    }

    private fun blendChannel(
        foreground: Int,
        background: Int,
        alpha: Double,
        inverseAlpha: Double,
    ): Int = (foreground * alpha + background * inverseAlpha).roundToInt().coerceIn(0, CHANNEL_MAX)

    private fun assertColorEquals(
        expected: Color,
        actual: Color,
        context: String,
    ) {
        assertEquals(expected.red, actual.red, "$context red")
        assertEquals(expected.green, actual.green, "$context green")
        assertEquals(expected.blue, actual.blue, "$context blue")
        assertEquals(expected.alpha, actual.alpha, "$context alpha")
    }

    private fun render(
        component: VcsColorPreviewComponent,
        size: Dimension = component.preferredSize,
    ): BufferedImage {
        component.size = size
        val image = BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            component.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image
    }

    private fun assertStatusHeader(
        original: BufferedImage,
        image: BufferedImage,
    ) {
        val files = listOf("Preview.kt", "Colors.xml", "old.icls", "build/")
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            graphics.font = JBUI.Fonts.smallFont()
            val metrics = graphics.fontMetrics
            var nextMarker = PANEL_PADDING
            for (index in files.indices) {
                val marker = original.colorAt(PROJECT_DOT_X, PROJECT_DOT_Y + 22 * index)
                val left = (nextMarker until image.width - PANEL_PADDING).first { image.getRGB(it, 16) == marker.rgb }
                assertColorEquals(marker, image.colorAt(left + 3, 16), files[index])
                val x = left + 12
                val span = metrics.stringWidth(files[index])
                assertTrue(x + span <= image.width - PANEL_PADDING, files[index])
                nextMarker = x + span + 1
                val actual = image.band(x, span, PANEL_PADDING, 20)
                graphics.color = image.colorAt(3, PANEL_PADDING)
                graphics.fillRect(x, PANEL_PADDING, span, 20)
                graphics.color = marker
                graphics.drawString(files[index], x, PANEL_PADDING + metrics.ascent)
                val expected = image.band(x, span, PANEL_PADDING, 20)
                assertContentEquals(expected, actual, "Single-line file name at ${image.width} px")
            }
        } finally {
            graphics.dispose()
        }
    }

    private fun BufferedImage.band(
        x: Int,
        span: Int,
        top: Int = CODE_TOP,
        height: Int = CODE_HEIGHT,
    ): IntArray = getRGB(x, top, span, height, null, 0, span)

    private fun BufferedImage.colorAt(
        x: Int,
        y: Int,
    ): Color = Color(getRGB(x, y), true)

    private data class PreviewCase(
        val category: VcsColorCategory,
        val keyName: String,
        val mode: VcsWriteMode,
    )

    private data class RowBodyCase(
        val category: VcsColorCategory,
        val keyName: String,
        val y: Int,
    )

    private companion object {
        private const val CHANNEL_MAX = 255
        private const val PROJECT_DOT_X = 24
        private const val MAX_MINIMUM_WIDTH_RATIO_NUMERATOR = 2
        private const val MAX_MINIMUM_WIDTH_RATIO_DENOMINATOR = 3
        private const val PROJECT_DOT_Y = 33
        private const val PANEL_PADDING = 10
        private const val BLAME_WIDTH = 94
        private const val GUTTER_WIDTH = 34
        private const val CODE_X = 208
        private const val CODE_TOP = 22
        private const val CODE_HEIGHT = 120
        private const val DIFF_STRIPE_X = CODE_X + 2
        private const val DIFF_BODY_X = 430
        private const val GUTTER_MARKER_X = 202
        private const val FIRST_CODE_ROW_Y = 30
        private const val DELETED_ROW_Y = 50
        private const val INSERTED_ROW_Y = 70
        private const val UNCHANGED_ROW_Y = 90
        private const val CONFLICT_ROW_Y = 110
        private const val NARROW_DIFF_STRIPE_X = 46
        private const val NARROW_BLAME_BACKGROUND_X = 218
        private const val NARROW_CONFLICT_Y = 115
        private const val BLAME_BACKGROUND_X = 458
        private const val FIRST_BLAME_ROW_Y = 30
        private const val LAST_BLAME_ROW_Y = 128
        private const val OUTER_SURFACE_X = 20
        private const val BOTTOM_PADDING_Y = 150
        private val DIFF_KEYS = listOf("DIFF_MODIFIED", "DIFF_INSERTED", "DIFF_DELETED")
        private val ROW_BODY_CASES =
            listOf(
                RowBodyCase(VcsColorCategory.DIFF_VIEWER, "DIFF_MODIFIED", FIRST_CODE_ROW_Y),
                RowBodyCase(VcsColorCategory.DIFF_VIEWER, "DIFF_INSERTED", INSERTED_ROW_Y),
                RowBodyCase(VcsColorCategory.DIFF_VIEWER, "DIFF_DELETED", DELETED_ROW_Y),
            )
        private val PREVIEW_CASES =
            listOf(
                PreviewCase(VcsColorCategory.DIFF_VIEWER, "DIFF_MODIFIED", VcsWriteMode.TEXT_ATTR_BG),
                PreviewCase(VcsColorCategory.PROJECT_VIEW_FILE_STATUS, "FILESTATUS_ADDED", VcsWriteMode.COLOR_KEY),
                PreviewCase(VcsColorCategory.EDITOR_GUTTER, "MODIFIED_LINES_COLOR", VcsWriteMode.COLOR_KEY),
                PreviewCase(VcsColorCategory.CONFLICT_MARKERS, "DIFF_CONFLICT", VcsWriteMode.TEXT_ATTR_BG),
                PreviewCase(VcsColorCategory.BLAME_GUTTER, "ANNOTATIONS_LAST_COMMIT_COLOR", VcsWriteMode.COLOR_KEY),
            )
    }
}
