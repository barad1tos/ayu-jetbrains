package dev.ayuislands.vcs

import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.EffectType
import com.intellij.openapi.editor.markup.TextAttributes
import dev.ayuislands.accent.AyuVariant
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Font

class VcsColorApplierTest {
    private val mockScheme = mockk<EditorColorsScheme>(relaxed = true)

    @Test
    fun `prepare computes a palette without modifying the scheme`() {
        val variant = AyuVariant.DARK
        val intensities = VcsColorCategory.entries.associateWith { 25 + it.ordinal * 5 }
        val snapshot = VcsColorSnapshot(enabled = true, perCategoryIntensities = intensities)
        val entries = VcsColorPalette.allCategoriesAndEntries().values.flatten()
        val underlined =
            TextAttributes(Color.BLUE, Color.BLACK, Color.GREEN, EffectType.LINE_UNDERSCORE, Font.BOLD).apply {
                errorStripeColor = Color.YELLOW
            }
        val boxed = TextAttributes(null, null, Color.MAGENTA, EffectType.BOXED, Font.PLAIN)
        val original = TextAttributes.merge(underlined, boxed)
        every { mockScheme.getAttributes(any<TextAttributesKey>()) } returns original

        val prepared = VcsColorApplier.prepare(mockScheme, snapshot, variant, isLicensed = true)

        val preparedColors = prepared.filterIsInstance<VcsPaletteChange.ColorValue>().associate { it.key to it.value }
        val preparedAttributes =
            prepared.filterIsInstance<VcsPaletteChange.AttributeValue>().associate { it.key to it.value }
        val colorKeys = entries.filter { it.mode == VcsWriteMode.COLOR_KEY }
        val attributeKeys = entries.filterNot { it.mode == VcsWriteMode.COLOR_KEY }
        assertEquals(colorKeys.map { ColorKey.find(it.keyName) }.toSet(), preparedColors.keys)
        assertEquals(attributeKeys.map { TextAttributesKey.find(it.keyName) }.toSet(), preparedAttributes.keys)
        val category = VcsColorCategory.EDITOR_GUTTER
        val gutter = VcsColorPalette.entriesFor(category).first { it.mode == VcsWriteMode.COLOR_KEY }
        val expectedColor =
            with(VcsColorPalette.endpoints(gutter, variant)) {
                VcsColorBlender.blend(first, second, VcsIntensity.of(intensities.getValue(category)))
            }
        assertEquals(expectedColor, preparedColors[ColorKey.find(gutter.keyName)])
        preparedAttributes.values.forEach { preparedStyle ->
            assertEquals(original, preparedStyle.clone().apply { backgroundColor = original.backgroundColor })
        }
        verify(exactly = 0) { mockScheme.setColor(any<ColorKey>(), any()) }
        verify(exactly = 0) { mockScheme.setAttributes(any<TextAttributesKey>(), any()) }
    }

    @Test
    fun `prepare leaves the scheme alone for disabled or unavailable customization`() {
        val enabled = VcsColorSnapshot(enabled = true, perCategoryIntensities = emptyMap())

        assertTrue(VcsColorApplier.prepare(mockScheme, enabled, AyuVariant.MIRAGE, isLicensed = false).isEmpty())
        val disabled = enabled.copy(enabled = false)
        assertTrue(VcsColorApplier.prepare(mockScheme, disabled, AyuVariant.MIRAGE, isLicensed = true).isEmpty())

        verify(exactly = 0) { mockScheme.getAttributes(any<TextAttributesKey>()) }
        verify(exactly = 0) { mockScheme.setColor(any<ColorKey>(), any()) }
        verify(exactly = 0) { mockScheme.setAttributes(any<TextAttributesKey>(), any()) }
    }
}
