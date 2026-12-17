package dev.ayuislands.accent.elements

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.theme.AyuEditorSchemeScope
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color
import java.awt.Font

internal val matchedBraceKey: TextAttributesKey
    get() = TextAttributesKey.find("MATCHED_BRACE_ATTRIBUTES")

internal fun accentBraceAttributes(
    existing: TextAttributes?,
    color: Color,
): TextAttributes =
    (existing?.clone() ?: TextAttributes()).apply {
        foregroundColor = color
        fontType = Font.BOLD
    }

class BracketMatchElement : AccentElement {
    override val id = AccentElementId.BRACKET_MATCH
    override val displayName = "Bracket Match"
    private val schemeOwner = EditorSchemeOwner.Element(id)

    override fun apply(color: Color) {
        val scheme = AyuEditorSchemeScope.activeScheme() ?: return
        val key = matchedBraceKey
        val updated = accentBraceAttributes(scheme.getAttributes(key), color)
        AyuEditorSchemeScope.writeAttributes(scheme, schemeOwner, key, updated)
        BracketFadeManager.activate(color)
    }

    override fun applyNeutral(variant: AyuVariant) {
        AyuEditorSchemeScope.restore(schemeOwner)
        BracketFadeManager.deactivate()
    }

    override fun revert() {
        AyuEditorSchemeScope.restore(schemeOwner)
        BracketFadeManager.deactivate()
    }
}
