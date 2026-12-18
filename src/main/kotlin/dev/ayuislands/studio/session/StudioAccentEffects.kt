package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.editor.markup.TextAttributes
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.elements.accentBraceAttributes
import dev.ayuislands.accent.elements.accentCaretRowColors
import dev.ayuislands.accent.elements.accentInlayHintAttributes
import dev.ayuislands.accent.elements.accentLinkAttributes
import dev.ayuislands.accent.elements.accentMatchingTagAttributes
import dev.ayuislands.accent.elements.accentScrollbarColors
import dev.ayuislands.accent.elements.accentSearchResultColors
import dev.ayuislands.accent.elements.inlayHintAttributesKey
import dev.ayuislands.accent.elements.linkEditorAttributeKeys
import dev.ayuislands.accent.elements.linkEditorColorKeys
import dev.ayuislands.accent.elements.linkUiKeys
import dev.ayuislands.accent.elements.matchedBraceKey
import dev.ayuislands.accent.elements.matchingTagAttributesKey
import dev.ayuislands.accent.elements.progressBarEditorKey
import dev.ayuislands.accent.elements.progressBarUiKeys
import dev.ayuislands.theme.AyuEditorSchemeBinder
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color

internal enum class StudioAccentElement(
    val id: AccentElementId,
) {
    BRACKET_MATCH(AccentElementId.BRACKET_MATCH),
    INLAY_HINTS(AccentElementId.INLAY_HINTS),
    CARET_ROW(AccentElementId.CARET_ROW),
    MATCHING_TAG(AccentElementId.MATCHING_TAG),
    PROGRESS_BAR(AccentElementId.PROGRESS_BAR),
    SCROLLBAR(AccentElementId.SCROLLBAR),
    LINKS(AccentElementId.LINKS),
    SEARCH_RESULTS(AccentElementId.SEARCH_RESULTS),
}

internal enum class StudioAccentSelection { APPLY, RESTORE, REARM }

internal data class StudioAccentEffects(
    val variant: AyuVariant,
    val selections: Map<StudioAccentElement, StudioAccentSelection>,
    val bracketScopeEnabled: Boolean,
) {
    fun applies(element: StudioAccentElement): Boolean = selections.getValue(element) == StudioAccentSelection.APPLY
}

internal fun accentElementUiColors(
    effects: StudioAccentEffects,
    accent: Color,
    searchBackgrounds: Map<String, Color?>,
): Map<String, Color> =
    buildMap {
        if (effects.applies(StudioAccentElement.PROGRESS_BAR)) progressBarUiKeys.forEach { put(it, accent) }
        if (effects.applies(StudioAccentElement.SCROLLBAR)) putAll(accentScrollbarColors(accent))
        if (effects.applies(StudioAccentElement.LINKS)) linkUiKeys.forEach { put(it, accent) }
        if (effects.applies(
                StudioAccentElement.SEARCH_RESULTS,
            )
        ) {
            putAll(accentSearchResultColors(accent, searchBackgrounds))
        }
    }

internal fun prepareEditorAccentElements(
    scheme: AbstractColorsScheme,
    effects: StudioAccentEffects?,
    accent: Color?,
    active: Boolean,
    manualApply: Boolean,
): List<EditorSchemeOverrides.PreparedOverride> =
    buildList {
        val activeAccent =
            accent?.takeIf {
                effects != null && AyuEditorSchemeBinder.matchesVariant(scheme.name, effects.variant)
            }
        for (element in StudioAccentElement.entries) {
            if (element == StudioAccentElement.SEARCH_RESULTS) continue
            val selection = effects?.selections?.getValue(element)
            val owner = EditorSchemeOwner.Element(element.id)
            if (selection == StudioAccentSelection.APPLY) {
                if (activeAccent != null) {
                    addAll(prepareElementWrites(scheme, owner, element, activeAccent))
                } else if (active) {
                    addAll(EditorSchemeOverrides.Recovery.prepareRestore(scheme, owner))
                }
            } else {
                val rearm = selection == StudioAccentSelection.REARM && manualApply
                addAll(EditorSchemeOverrides.Recovery.prepareRestore(scheme, owner, rearm))
            }
        }
    }

private fun prepareElementWrites(
    scheme: AbstractColorsScheme,
    owner: EditorSchemeOwner.Element,
    element: StudioAccentElement,
    accent: Color,
): List<EditorSchemeOverrides.PreparedOverride> =
    when (element) {
        StudioAccentElement.BRACKET_MATCH ->
            prepareAttribute(scheme, owner, matchedBraceKey) { accentBraceAttributes(it, accent) }
        StudioAccentElement.INLAY_HINTS ->
            prepareAttribute(scheme, owner, inlayHintAttributesKey) { accentInlayHintAttributes(it, accent) }
        StudioAccentElement.CARET_ROW ->
            accentCaretRowColors(accent).map { (key, color) ->
                EditorSchemeOverrides.prepareColorOverride(scheme, owner, key, color)
            }
        StudioAccentElement.MATCHING_TAG ->
            prepareAttribute(scheme, owner, matchingTagAttributesKey) {
                accentMatchingTagAttributes(it, accent, scheme.name, scheme.defaultBackground)
            }
        StudioAccentElement.PROGRESS_BAR ->
            listOf(
                EditorSchemeOverrides.prepareColorOverride(scheme, owner, progressBarEditorKey, accent),
            )
        StudioAccentElement.SCROLLBAR ->
            accentScrollbarColors(accent).map { (key, color) ->
                EditorSchemeOverrides.prepareColorOverride(scheme, owner, ColorKey.find(key), color)
            }
        StudioAccentElement.LINKS ->
            buildList {
                for (key in linkEditorColorKeys) {
                    add(
                        EditorSchemeOverrides.prepareColorOverride(scheme, owner, key, accent),
                    )
                }
                for (key in linkEditorAttributeKeys) {
                    val value = accentLinkAttributes(scheme.getAttributes(key), accent)
                    add(EditorSchemeOverrides.prepareAttributeOverride(scheme, owner, key, value))
                }
            }
        StudioAccentElement.SEARCH_RESULTS -> emptyList()
    }

private fun prepareAttribute(
    scheme: AbstractColorsScheme,
    owner: EditorSchemeOwner.Element,
    key: TextAttributesKey,
    transform: (TextAttributes?) -> TextAttributes,
): List<EditorSchemeOverrides.PreparedOverride> =
    listOf(EditorSchemeOverrides.prepareAttributeOverride(scheme, owner, key, transform(scheme.getAttributes(key))))
