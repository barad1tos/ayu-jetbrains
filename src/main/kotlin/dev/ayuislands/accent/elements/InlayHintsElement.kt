package dev.ayuislands.accent.elements

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.theme.AyuEditorSchemeScope
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color

private const val MUTED_ALPHA = 140

internal val inlayHintAttributesKey: TextAttributesKey
    get() = TextAttributesKey.find("INLAY_TEXT_WITHOUT_BACKGROUND")

internal fun accentInlayHintAttributes(
    existing: TextAttributes?,
    color: Color,
): TextAttributes {
    val muted = ColorUtil.toAlpha(color, MUTED_ALPHA)
    return (existing?.clone() ?: TextAttributes()).apply { foregroundColor = JBColor(muted, muted) }
}

class InlayHintsElement : AccentElement {
    override val id = AccentElementId.INLAY_HINTS
    override val displayName = "Inlay Hints"
    private val schemeOwner = EditorSchemeOwner.Element(id)

    override fun apply(color: Color) {
        val scheme = AyuEditorSchemeScope.activeScheme() ?: return
        val key = inlayHintAttributesKey
        val updated = accentInlayHintAttributes(scheme.getAttributes(key), color)
        AyuEditorSchemeScope.writeAttributes(scheme, schemeOwner, key, updated)
    }

    override fun applyNeutral(variant: AyuVariant) {
        AyuEditorSchemeScope.restore(schemeOwner)
    }

    override fun revert() {
        AyuEditorSchemeScope.restore(schemeOwner)
    }
}
