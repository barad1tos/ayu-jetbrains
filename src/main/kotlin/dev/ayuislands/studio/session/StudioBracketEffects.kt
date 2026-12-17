package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.elements.accentBraceAttributes
import dev.ayuislands.accent.elements.matchedBraceKey
import dev.ayuislands.theme.AyuEditorSchemeBinder
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color

internal data class StudioBracketEffects(
    val variant: AyuVariant,
    val matchEnabled: Boolean,
    val scopeEnabled: Boolean,
    val rearmOnDisable: Boolean,
)

private val bracketOwner = EditorSchemeOwner.Element(AccentElementId.BRACKET_MATCH)

internal fun prepareBracketMatch(
    scheme: AbstractColorsScheme,
    effects: StudioBracketEffects?,
    accent: Color?,
    rearm: Boolean,
): List<EditorSchemeOverrides.PreparedOverride> {
    val matchingScheme = effects != null && AyuEditorSchemeBinder.matchesVariant(scheme.name, effects.variant)
    if (matchingScheme && effects.matchEnabled && accent != null) {
        val key = matchedBraceKey
        val attributes = accentBraceAttributes(scheme.getAttributes(key), accent)
        return listOf(EditorSchemeOverrides.prepareAttributeOverride(scheme, bracketOwner, key, attributes))
    }
    return restoreBracketMatch(scheme, rearm)
}

internal fun restoreBracketMatch(
    scheme: AbstractColorsScheme,
    rearm: Boolean,
): List<EditorSchemeOverrides.PreparedOverride> =
    EditorSchemeOverrides.Recovery.prepareRestore(scheme, bracketOwner, rearm)
