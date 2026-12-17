package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.editor.markup.TextAttributes
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.elements.accentBraceAttributes
import dev.ayuislands.accent.elements.accentCaretRowColors
import dev.ayuislands.accent.elements.accentInlayHintAttributes
import dev.ayuislands.accent.elements.accentMatchingTagAttributes
import dev.ayuislands.accent.elements.inlayHintAttributesKey
import dev.ayuislands.accent.elements.matchedBraceKey
import dev.ayuislands.accent.elements.matchingTagAttributesKey
import dev.ayuislands.theme.AyuEditorSchemeBinder
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color

internal enum class StudioEditorAccentElement(
    val id: AccentElementId,
) {
    BRACKET_MATCH(AccentElementId.BRACKET_MATCH),
    INLAY_HINTS(AccentElementId.INLAY_HINTS),
    CARET_ROW(AccentElementId.CARET_ROW),
    MATCHING_TAG(AccentElementId.MATCHING_TAG),
}

internal enum class StudioEditorAccentSelection { APPLY, RESTORE, REARM }

internal data class StudioEditorAccentEffects(
    val variant: AyuVariant,
    val selections: Map<StudioEditorAccentElement, StudioEditorAccentSelection>,
    val bracketScopeEnabled: Boolean,
)

internal fun prepareEditorAccentElements(
    scheme: AbstractColorsScheme,
    effects: StudioEditorAccentEffects?,
    accent: Color?,
    active: Boolean,
    manualApply: Boolean,
): List<EditorSchemeOverrides.PreparedOverride> =
    buildList {
        val activeAccent =
            accent?.takeIf {
                effects != null && AyuEditorSchemeBinder.matchesVariant(scheme.name, effects.variant)
            }
        for (element in StudioEditorAccentElement.entries) {
            val selection = effects?.selections?.getValue(element)
            val owner = EditorSchemeOwner.Element(element.id)
            if (selection == StudioEditorAccentSelection.APPLY) {
                if (activeAccent != null) {
                    addAll(prepareElementWrites(scheme, owner, element, activeAccent))
                } else if (active) {
                    addAll(EditorSchemeOverrides.Recovery.prepareRestore(scheme, owner))
                }
            } else {
                val rearm = selection == StudioEditorAccentSelection.REARM && manualApply
                addAll(EditorSchemeOverrides.Recovery.prepareRestore(scheme, owner, rearm))
            }
        }
    }

private fun prepareElementWrites(
    scheme: AbstractColorsScheme,
    owner: EditorSchemeOwner.Element,
    element: StudioEditorAccentElement,
    accent: Color,
): List<EditorSchemeOverrides.PreparedOverride> =
    when (element) {
        StudioEditorAccentElement.BRACKET_MATCH ->
            prepareAttribute(scheme, owner, matchedBraceKey) { accentBraceAttributes(it, accent) }
        StudioEditorAccentElement.INLAY_HINTS ->
            prepareAttribute(scheme, owner, inlayHintAttributesKey) { accentInlayHintAttributes(it, accent) }
        StudioEditorAccentElement.CARET_ROW ->
            accentCaretRowColors(accent).map { (key, color) ->
                EditorSchemeOverrides.prepareColorOverride(scheme, owner, key, color)
            }
        StudioEditorAccentElement.MATCHING_TAG ->
            prepareAttribute(scheme, owner, matchingTagAttributesKey) {
                accentMatchingTagAttributes(it, accent, scheme.name, scheme.defaultBackground)
            }
    }

private fun prepareAttribute(
    scheme: AbstractColorsScheme,
    owner: EditorSchemeOwner.Element,
    key: TextAttributesKey,
    transform: (TextAttributes?) -> TextAttributes,
): List<EditorSchemeOverrides.PreparedOverride> =
    listOf(EditorSchemeOverrides.prepareAttributeOverride(scheme, owner, key, transform(scheme.getAttributes(key))))
