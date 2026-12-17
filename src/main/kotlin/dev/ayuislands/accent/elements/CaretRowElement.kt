package dev.ayuislands.accent.elements

import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.ui.ColorUtil
import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.theme.AyuEditorSchemeScope
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color

private const val CARET_ROW_ALPHA = 0x1A

internal fun accentCaretRowColors(color: Color): List<Pair<ColorKey, Color>> =
    listOf(
        ColorKey.find("CARET_ROW_COLOR") to ColorUtil.toAlpha(color, CARET_ROW_ALPHA),
        ColorKey.find("CARET_COLOR") to color,
        ColorKey.find("LINE_NUMBER_ON_CARET_ROW_COLOR") to color,
    )

class CaretRowElement : AccentElement {
    override val id = AccentElementId.CARET_ROW
    override val displayName = "Caret Row"

    private val schemeOwner = EditorSchemeOwner.Element(id)

    override fun apply(color: Color) {
        val scheme = AyuEditorSchemeScope.activeScheme() ?: return
        for ((key, value) in accentCaretRowColors(color)) {
            AyuEditorSchemeScope.writeColor(scheme, schemeOwner, key, value)
        }
    }

    override fun applyNeutral(variant: AyuVariant) {
        AyuEditorSchemeScope.restore(schemeOwner)
    }

    override fun revert() {
        AyuEditorSchemeScope.restore(schemeOwner)
    }
}
