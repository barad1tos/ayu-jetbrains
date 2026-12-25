package dev.ayuislands.vcs

import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import dev.ayuislands.accent.AyuVariant
import java.awt.Color
import java.awt.Font

internal sealed interface VcsPaletteChange {
    data class ColorValue(
        val key: ColorKey,
        val value: Color,
    ) : VcsPaletteChange

    data class AttributeValue(
        val key: TextAttributesKey,
        val value: TextAttributes,
    ) : VcsPaletteChange
}

/** Computes native VCS palette changes for the Studio editor-scheme owner. */
internal object VcsColorApplier {
    /** Computes the palette for an explicitly selected scheme before claiming or writing its entries. */
    fun prepare(
        scheme: EditorColorsScheme,
        snapshot: VcsColorSnapshot,
        variant: AyuVariant,
        isLicensed: Boolean,
    ): List<VcsPaletteChange> {
        if (!snapshot.enabled || !isLicensed) return emptyList()
        val changes =
            buildList {
                for ((category, entries) in VcsColorPalette.allCategoriesAndEntries()) {
                    val intensity = snapshot.intensityFor(category)
                    for (entry in entries) {
                        add(prepareEntry(scheme, entry, blendFor(entry, variant, intensity)))
                    }
                }
            }
        // Apply dependent colors first so a base write cannot invalidate their prepared observations.
        return changes.sortedByDescending { change ->
            when (change) {
                is VcsPaletteChange.ColorValue ->
                    generateSequence(change.key.fallbackColorKey) { it.fallbackColorKey }.count()
                is VcsPaletteChange.AttributeValue -> 0
            }
        }
    }

    private fun blendFor(
        entry: VcsPaletteEntry,
        variant: AyuVariant,
        intensity: VcsIntensity,
    ): Color =
        with(VcsColorPalette.endpoints(entry, variant)) {
            VcsColorBlender.blend(first, second, intensity)
        }

    private fun prepareEntry(
        scheme: EditorColorsScheme,
        entry: VcsPaletteEntry,
        tinted: Color,
    ): VcsPaletteChange =
        when (entry.mode) {
            VcsWriteMode.COLOR_KEY -> VcsPaletteChange.ColorValue(ColorKey.find(entry.keyName), tinted)
            VcsWriteMode.TEXT_ATTR_BG -> prepareBackground(scheme, entry.keyName, tinted)
        }

    /**
     * Prepares the [background] change while preserving foreground, effects, error stripe and font style.
     */
    private fun prepareBackground(
        scheme: EditorColorsScheme,
        keyName: String,
        background: Color,
    ): VcsPaletteChange.AttributeValue {
        val key = TextAttributesKey.find(keyName)
        val updated = scheme.getAttributes(key)?.clone() ?: TextAttributes(null, null, null, null, Font.PLAIN)
        updated.backgroundColor = background
        return VcsPaletteChange.AttributeValue(key, updated)
    }
}
